package com.example.ble

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothGattServerCallback
import android.bluetooth.BluetoothGattService
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * Dual-mode BLE Peripheral (GATT Server) coordinator designed for Linux / Kobo e-readers
 * running `Momoji`.
 *
 * Reliability & security invariants:
 * - Never mutates the global Android `BluetoothAdapter.name`.
 * - Routes handwriting text and control keys strictly to a single trusted & selected target device.
 * - Uses [BleNotificationDispatcher] so queue rejections, stack errors, callback timeouts,
 *   and late callbacks cannot silently drop text or corrupt subsequent notifications.
 * - Guards all GATT callbacks with a monotonically increasing server generation to prevent
 *   duplicate service registration or stale disconnect/connect pollution across restarts.
 * - Redacts plaintext and raw HEX payloads from logs by default unless verbose diagnostics are enabled.
 */
class KoboBleGattServer(
    private val context: Context
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bluetoothManager =
        context.getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
    private val bluetoothAdapter: BluetoothAdapter?
        get() = bluetoothManager?.adapter

    private val _state = MutableStateFlow(BleServerState())
    val state: StateFlow<BleServerState> = _state.asStateFlow()

    private val _logs = MutableStateFlow<List<BleLogEntry>>(emptyList())
    val logs: StateFlow<List<BleLogEntry>> = _logs.asStateFlow()

    private val logIdGen = AtomicLong(1L)
    private val serverGeneration = AtomicLong(0L)
    private val receiversRegistered = AtomicBoolean(false)

    @Volatile
    private var gattServer: BluetoothGattServer? = null
    private var pendingAdvertiser: BluetoothLeAdvertiser? = null

    @Volatile
    private var currentConfig: BleServerConfig = BleServerConfig()

    @Volatile
    private var desiredRunning: Boolean = false

    @Volatile
    private var resumeAdvertisingOnForeground: Boolean = false

    @Volatile
    private var lastReportedBatteryPercent: Int? = null

    // Active characteristic references
    private var hidReportChar: BluetoothGattCharacteristic? = null
    private var batteryLevelChar: BluetoothGattCharacteristic? = null
    private var customTxChar: BluetoothGattCharacteristic? = null
    private var customRxUuid: UUID = UUID.fromString(BleConstants.DEFAULT_KOBO_RX_UUID)
    private var customTxUuid: UUID = UUID.fromString(BleConstants.DEFAULT_KOBO_TX_UUID)
    private var customServiceUuid: UUID = UUID.fromString(BleConstants.DEFAULT_KOBO_SERVICE_UUID)

    @Volatile
    private var protocolMode: ByteArray = BleConstants.PROTOCOL_MODE_REPORT.copyOf()

    // Sequential addService queue (Android drops overlapping addService calls)
    private val pendingServices = ArrayDeque<Pair<String, BluetoothGattService>>()
    private val serviceQueueLock = Any()

    // Connected devices & CCCD subscription states keyed by device MAC address
    private val connectedDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val clientStates = ConcurrentHashMap<String, ConnectedBleClient>()
    private val trustedAddressesLock = Any()
    private var trustedDeviceAddresses: Set<String> = emptySet()
    private var selectedTargetAddress: String? = null

    private val advertiserController = BleAdvertiserController(
        onStateChanged = { nextAdvState ->
            _state.update { it.copy(advertisingState = nextAdvState) }
        },
        onLog = { dir, src, summary -> appendLog(dir, src, summary) }
    )

    private val bleTransport = object : BleNotificationTransport {
        override fun isReady(): Boolean = gattServer != null

        override fun hasPermissions(): Boolean = hasBlePermissions()

        override fun isDeviceConnected(deviceAddress: String): Boolean =
            connectedDevices.containsKey(deviceAddress) && clientStates.containsKey(deviceAddress)

        override fun maxPayloadBytes(deviceAddress: String): Int =
            clientStates[deviceAddress]?.maxPayloadBytes ?: (BleConstants.DEFAULT_BLE_MTU - BleConstants.ATT_HEADER_OVERHEAD)

        @SuppressLint("MissingPermission")
        @Suppress("DEPRECATION")
        override fun sendNotification(
            deviceAddress: String,
            characteristicUuid: UUID,
            payload: ByteArray,
            confirm: Boolean
        ): BleStackSubmitResult {
            val server = gattServer ?: return BleStackSubmitResult.Failed("GATT Server 已關閉")
            val device = connectedDevices[deviceAddress]
                ?: return BleStackSubmitResult.Failed("目標裝置已斷線")
            val characteristic = resolveCharacteristicByUuid(characteristicUuid)
                ?: return BleStackSubmitResult.Failed("找不到 Characteristic ($characteristicUuid)")

            return try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val code = server.notifyCharacteristicChanged(device, characteristic, confirm, payload)
                    if (code == BluetoothStatusCodes.SUCCESS) {
                        BleStackSubmitResult.Submitted
                    } else {
                        BleStackSubmitResult.Failed("BluetoothStatusCode=$code")
                    }
                } else {
                    characteristic.value = payload
                    val ok = server.notifyCharacteristicChanged(device, characteristic, confirm)
                    if (ok) {
                        BleStackSubmitResult.Submitted
                    } else {
                        BleStackSubmitResult.Failed("notifyCharacteristicChanged=false")
                    }
                }
            } catch (se: SecurityException) {
                BleStackSubmitResult.PermissionDenied(se.message ?: "Missing BLUETOOTH_CONNECT")
            } catch (e: Exception) {
                BleStackSubmitResult.Failed(e.javaClass.simpleName)
            }
        }
    }

    private val notificationDispatcher = BleNotificationDispatcher(
        scope = scope,
        transport = bleTransport,
        verboseLoggingProvider = { currentConfig.verbosePayloadLogging },
        onStateChanged = { nextState ->
            _state.update { it.copy(dispatcherState = nextState) }
        },
        onPacketTransmitted = { bytes ->
            _state.update {
                it.copy(
                    totalPacketsSent = it.totalPacketsSent + 1,
                    totalBytesSent = it.totalBytesSent + bytes
                )
            }
        },
        onPacketFailed = {
            _state.update { it.copy(totalPacketsFailed = it.totalPacketsFailed + 1) }
        },
        onTransactionUpdated = ::handleTransactionUpdated,
        onDesynchronized = ::handleLinkDesynchronized,
        onLog = ::appendLog
    )

    private val systemEventReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            when (intent?.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    val btState = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
                    handleBluetoothAdapterStateChanged(btState)
                }

                BluetoothDevice.ACTION_BOND_STATE_CHANGED -> {
                    val device = extractBluetoothDevice(intent) ?: return
                    val newBond = intent.getIntExtra(BluetoothDevice.EXTRA_BOND_STATE, BluetoothDevice.BOND_NONE)
                    handleBondStateChanged(device, newBond)
                }

                Intent.ACTION_BATTERY_CHANGED -> {
                    val percent = AndroidBatteryMonitor.extractPercentFromIntent(intent)
                    if (percent != null) {
                        handleBatteryLevelChanged(percent)
                    }
                }
            }
        }
    }

    init {
        registerSystemReceivers()
        refreshHardwareState()
        updateBatterySnapshot()
    }

    fun requiredPermissions(): Array<String> {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_ADVERTISE,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            emptyArray()
        }
    }

    fun hasBlePermissions(): Boolean {
        return requiredPermissions().all { perm ->
            ContextCompat.checkSelfPermission(context, perm) == PackageManager.PERMISSION_GRANTED
        }
    }

    @SuppressLint("MissingPermission")
    fun refreshHardwareState() {
        val adapter = bluetoothAdapter
        val supported = adapter != null &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val enabled = adapter?.isEnabled == true
        val advSupported = supported && (!enabled || adapter?.bluetoothLeAdvertiser != null)
        val perms = hasBlePermissions()
        val systemName = if (perms && enabled) {
            try {
                adapter?.name?.takeIf { it.isNotBlank() }
            } catch (_: SecurityException) {
                null
            }
        } else {
            null
        }

        if (!enabled && gattServer != null) {
            stopInternal(silent = true, clearDesiredRunning = false)
        }

        _state.update {
            it.copy(
                bluetoothSupported = supported,
                bluetoothEnabled = enabled,
                advertisingSupported = advSupported,
                hasPermissions = perms,
                systemBluetoothName = systemName
            )
        }
    }

    fun updateLiveConfig(config: BleServerConfig) {
        currentConfig = config
        _state.update { it.copy(activeConfig = config) }
    }

    fun syncTrustPreferences(trustedAddresses: Set<String>, selectedTarget: String?) {
        synchronized(trustedAddressesLock) {
            trustedDeviceAddresses = trustedAddresses
            selectedTargetAddress = selectedTarget
        }
        syncConnectedClientsState()
    }

    fun setDeviceTrusted(address: String, trusted: Boolean): Set<String> {
        val updated: Set<String>
        synchronized(trustedAddressesLock) {
            updated = if (trusted) {
                trustedDeviceAddresses + address
            } else {
                trustedDeviceAddresses - address
            }
            trustedDeviceAddresses = updated
            if (!trusted && selectedTargetAddress == address) {
                selectedTargetAddress = null
            } else if (trusted && selectedTargetAddress == null) {
                selectedTargetAddress = address
            }
        }
        syncConnectedClientsState()
        val masked = BlePrivacyUtils.maskMacAddress(address)
        appendLog(
            BleLogDirection.SYS,
            "TRUST",
            if (trusted) "已授權信任裝置：$masked" else "已撤銷裝置授權：$masked"
        )
        return updated
    }

    fun selectTargetDevice(address: String): Boolean {
        val accepted: Boolean
        synchronized(trustedAddressesLock) {
            if (address in trustedDeviceAddresses) {
                selectedTargetAddress = address
                accepted = true
            } else {
                accepted = false
            }
        }
        if (accepted) {
            syncConnectedClientsState()
            appendLog(
                BleLogDirection.SYS,
                "TARGET",
                "已切換文字輸出目標為 ${BlePrivacyUtils.maskMacAddress(address)}"
            )
        }
        return accepted
    }

    @SuppressLint("MissingPermission")
    fun start(config: BleServerConfig) {
        currentConfig = config
        desiredRunning = true
        resumeAdvertisingOnForeground = false
        refreshHardwareState()
        updateBatterySnapshot()

        val leAdvertiser = validatePreconditions() ?: return
        stopInternal(silent = true, clearDesiredRunning = false)

        val generation = serverGeneration.incrementAndGet()
        customServiceUuid = BleConstants.parseUuidOrDefault(
            config.customServiceUuid,
            BleConstants.DEFAULT_KOBO_SERVICE_UUID
        )
        customTxUuid = BleConstants.parseUuidOrDefault(
            config.customTxUuid,
            BleConstants.DEFAULT_KOBO_TX_UUID
        )
        customRxUuid = BleConstants.parseUuidOrDefault(
            config.customRxUuid,
            BleConstants.DEFAULT_KOBO_RX_UUID
        )

        _state.update {
            it.copy(
                advertisingState = AdvertisingState.Starting,
                servicesRegistered = emptyList(),
                activeConfig = config,
                lastTransmissionError = null
            )
        }

        val server = openServerOrReportError(generation) ?: return
        gattServer = server
        pendingAdvertiser = leAdvertiser

        appendLog(
            BleLogDirection.SYS,
            "GATT",
            "正在註冊 4 個 GATT Services（不變更系統藍牙名稱，使用系統名稱「${_state.value.displayDeviceName}」）"
        )

        val built = BleGattServiceFactory.buildAll(
            customServiceUuid = customServiceUuid,
            customTxUuid = customTxUuid,
            customRxUuid = customRxUuid,
            requireEncryptedUtf8Link = config.requireEncryptedUtf8Link
        )
        hidReportChar = built.hidReportChar
        batteryLevelChar = built.batteryLevelChar
        customTxChar = built.customTxChar

        synchronized(serviceQueueLock) {
            pendingServices.clear()
            built.orderedServices.forEach { pendingServices.addLast(it) }
        }
        enqueueNextServiceLocked(generation)
    }

    fun restart(config: BleServerConfig) {
        appendLog(BleLogDirection.SYS, "GATT", "套用新設定並重啟 GATT Server")
        stopInternal(silent = true, clearDesiredRunning = false)
        start(config)
    }

    fun stop() {
        stopInternal(silent = false, clearDesiredRunning = true)
    }

    /**
     * Foreground-oriented lifecycle hook: pauses idle advertising when backgrounded with no
     * connected clients so Android doze/background restrictions cannot leave stale advertising state.
     */
    fun onAppBackgrounded() {
        val hasClients = connectedDevices.isNotEmpty()
        val isAdv = _state.value.advertisingState is AdvertisingState.Advertising ||
            _state.value.advertisingState is AdvertisingState.Starting
        if (!hasClients && isAdv) {
            resumeAdvertisingOnForeground = true
            advertiserController.stop(hasPermissions = hasBlePermissions())
            _state.update { it.copy(advertisingState = AdvertisingState.Idle) }
            appendLog(BleLogDirection.SYS, "LIFE", "App 切換背景且無連線裝置，暫停 BLE 廣播")
        }
    }

    fun onAppForegrounded() {
        refreshHardwareState()
        updateBatterySnapshot()
        if (!hasBlePermissions() || !_state.value.bluetoothEnabled) return

        val needsResume = (resumeAdvertisingOnForeground || desiredRunning) &&
            _state.value.advertisingState !is AdvertisingState.Advertising &&
            _state.value.advertisingState !is AdvertisingState.Starting
        if (needsResume) {
            resumeAdvertisingOnForeground = false
            if (gattServer == null) {
                appendLog(BleLogDirection.SYS, "LIFE", "App 恢復前景，重新啟動 GATT Server")
                start(currentConfig)
            } else {
                val leAdv = bluetoothAdapter?.bluetoothLeAdvertiser
                if (leAdv != null) {
                    appendLog(BleLogDirection.SYS, "LIFE", "App 恢復前景，恢復 BLE 廣播")
                    advertiserController.start(leAdv, customServiceUuid, includeCustomUuid = true)
                }
            }
        }
    }

    /**
     * Explicit recovery action when a link becomes desynchronized (e.g. after notification timeout).
     */
    @SuppressLint("MissingPermission")
    fun recoverDesynchronizedLink(deviceAddress: String? = null) {
        val targetAddr = deviceAddress
            ?: (_state.value.dispatcherState as? BleDispatcherState.Desynchronized)?.deviceAddress
            ?: _state.value.activeTargetClient?.address
        if (targetAddr != null) {
            notificationDispatcher.markRecovering(targetAddr, "手動重置 BLE 傳輸連線")
            val device = connectedDevices[targetAddr]
            if (device != null && hasBlePermissions()) {
                try {
                    gattServer?.cancelConnection(device)
                } catch (_: Exception) {
                }
            }
            notificationDispatcher.clearDesynchronized(targetAddr)
            appendLog(
                BleLogDirection.SYS,
                "RECOVER",
                "已觸發 ${BlePrivacyUtils.maskMacAddress(targetAddr)} 連線恢復"
            )
        } else {
            restart(currentConfig)
        }
    }

    /**
     * Enqueues recognized UTF-8 text strictly to the single authorized target device.
     * Returns [BleEnqueueResult] explicitly distinguishing queued vs rejected outcomes.
     */
    fun sendText(text: String): BleEnqueueResult {
        if (text.isEmpty()) {
            return BleEnqueueResult.Rejected(BleRejectReason.EMPTY_PAYLOAD, "傳送內容為空")
        }

        val target = resolveAuthorizedTargetOrLog(
            byteCount = text.toByteArray(Charsets.UTF_8).size,
            previewText = text
        ) ?: return buildTargetRejectionResult()

        val txChar = customTxChar
        val hidChar = hidReportChar

        if (target.utf8Subscribed && txChar != null) {
            val useV1 = target.protocolVersion == BleProtocolVersion.V1_FRAMED_ACK
            val msgId = if (useV1) notificationDispatcher.nextMessageId() else null
            return notificationDispatcher.enqueue(
                deviceAddress = target.address,
                characteristicUuid = txChar.uuid,
                confirm = false,
                channelLabel = if (useV1) "UTF8-v1" else "UTF8",
                payloadSource = BlePayloadSource.Utf8Text(
                    text = text,
                    protocolVersion = target.protocolVersion,
                    messageId = msgId
                )
            )
        }

        if (target.hidSubscribed && hidChar != null && currentConfig.mirrorAsciiOverHid) {
            val hidFrames = buildList {
                text.forEach { ch ->
                    val mapped = HidProtocolUtils.asciiToHidKey(ch)
                    if (mapped != null) {
                        val (mod, keyCode) = mapped
                        add(
                            BleRawFrame(
                                payload = HidProtocolUtils.buildKeyboardReport(mod, keyCode),
                                sourceLabel = "HID-DOWN",
                                metadataDescription = "HID ASCII 按下 (8B)",
                                verboseDescription = "ASCII '$ch' (key=0x%02X)".format(keyCode)
                            )
                        )
                        add(
                            BleRawFrame(
                                payload = BleConstants.EMPTY_KEYBOARD_REPORT.copyOf(),
                                sourceLabel = "HID-UP",
                                metadataDescription = "HID ASCII 釋放 (8B)",
                                verboseDescription = "ASCII '$ch' 釋放"
                            )
                        )
                    }
                }
            }
            if (hidFrames.isNotEmpty()) {
                return notificationDispatcher.enqueue(
                    deviceAddress = target.address,
                    characteristicUuid = hidChar.uuid,
                    confirm = false,
                    channelLabel = "HID-ASCII",
                    payloadSource = BlePayloadSource.RawFrames(hidFrames)
                )
            }
        }

        val msg = "已授權目標 ${target.maskedAddress} 尚未訂閱 UTF-8 或 HID Notify（CCCD 0x2902 未啟用）"
        appendLog(BleLogDirection.ERR, "TX", msg)
        _state.update { it.copy(lastTransmissionError = msg) }
        return BleEnqueueResult.Rejected(BleRejectReason.CLIENT_NOT_SUBSCRIBED, msg)
    }

    /**
     * Enqueues editing/navigation control keys strictly to the single authorized target device.
     */
    fun sendControlKey(key: ControlKey): BleEnqueueResult {
        val target = resolveAuthorizedTargetOrLog(
            byteCount = 8,
            previewText = key.label
        ) ?: return buildTargetRejectionResult()

        val hidChar = hidReportChar
        val txChar = customTxChar
        var lastResult: BleEnqueueResult? = null

        if (target.hidSubscribed && hidChar != null) {
            val frames = listOf(
                BleRawFrame(
                    payload = HidProtocolUtils.buildKeyboardReport(0x00, key.hidUsageId),
                    sourceLabel = "HID-DOWN",
                    metadataDescription = "HID 控制鍵「${key.label}」按下 (8B)",
                    verboseDescription = "${key.label} (key=0x%02X)".format(key.hidUsageId)
                ),
                BleRawFrame(
                    payload = BleConstants.EMPTY_KEYBOARD_REPORT.copyOf(),
                    sourceLabel = "HID-UP",
                    metadataDescription = "HID 控制鍵「${key.label}」釋放 (8B)",
                    verboseDescription = "${key.label} 釋放"
                )
            )
            lastResult = notificationDispatcher.enqueue(
                deviceAddress = target.address,
                characteristicUuid = hidChar.uuid,
                confirm = false,
                channelLabel = "HID-CTRL",
                payloadSource = BlePayloadSource.RawFrames(frames)
            )
        }

        if (target.utf8Subscribed && txChar != null) {
            val utf8Res = notificationDispatcher.enqueue(
                deviceAddress = target.address,
                characteristicUuid = txChar.uuid,
                confirm = false,
                channelLabel = "UTF8-CTRL",
                payloadSource = BlePayloadSource.Utf8Text(
                    text = key.utf8Sequence,
                    protocolVersion = target.protocolVersion,
                    messageId = if (target.protocolVersion == BleProtocolVersion.V1_FRAMED_ACK) {
                        notificationDispatcher.nextMessageId()
                    } else {
                        null
                    }
                )
            )
            if (lastResult == null || utf8Res is BleEnqueueResult.Rejected) {
                lastResult = utf8Res
            }
        }

        return lastResult ?: run {
            val msg = "目標裝置 ${target.maskedAddress} 尚未訂閱 HID 或 UTF-8 Notify"
            appendLog(BleLogDirection.ERR, "CTRL", msg)
            _state.update { it.copy(lastTransmissionError = msg) }
            BleEnqueueResult.Rejected(BleRejectReason.CLIENT_NOT_SUBSCRIBED, msg)
        }
    }

    fun sendTestUtf8Packet(): BleEnqueueResult {
        return sendText("測試 Momoji 繁體中文連線！")
    }

    fun sendTestHidKey(): BleEnqueueResult {
        return sendControlKey(ControlKey.ENTER)
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun release() {
        unregisterSystemReceivers()
        stopInternal(silent = true, clearDesiredRunning = true)
        notificationDispatcher.close()
        scope.cancel()
    }

    private fun resolveAuthorizedTargetOrLog(byteCount: Int, previewText: String): ConnectedBleClient? {
        val clients = clientStates.values.sortedBy { it.connectedAtMs }
        val (trusted, selected) = synchronized(trustedAddressesLock) {
            trustedDeviceAddresses to selectedTargetAddress
        }
        return when (val res = BleClientAuthorizationPolicy.resolveTarget(clients, trusted, selected)) {
            is TargetResolution.AuthorizedTarget -> res.client
            TargetResolution.NoConnectedClient -> {
                val (summary, hex) = BlePrivacyUtils.formatPayloadLog(
                    metadataSummary = "目前無連線閱讀器，未傳送 ($byteCount bytes)",
                    verboseSummary = "目前無連線閱讀器（未傳送：「$previewText」，$byteCount bytes）",
                    rawBytes = previewText.toByteArray(Charsets.UTF_8),
                    verbosePayloadLogging = currentConfig.verbosePayloadLogging
                )
                appendLog(BleLogDirection.SYS, "TX-LOCAL", summary, hex)
                null
            }

            is TargetResolution.UnauthorizedClientsOnly -> {
                val msg = "已連線 ${res.connectedCount} 個未授權裝置，已拒絕傳送文字以保護隱私（請至 GATT 日誌授權目標裝置）"
                appendLog(BleLogDirection.ERR, "AUTH", msg)
                _state.update { it.copy(lastTransmissionError = msg) }
                null
            }
        }
    }

    private fun buildTargetRejectionResult(): BleEnqueueResult.Rejected {
        return if (clientStates.isEmpty()) {
            BleEnqueueResult.Rejected(BleRejectReason.NO_CONNECTED_CLIENT, "目前無連線裝置")
        } else {
            BleEnqueueResult.Rejected(
                BleRejectReason.CLIENT_NOT_AUTHORIZED,
                "已連線裝置尚未授權，請先至 GATT 日誌將目標閱讀器設為受信任裝置"
            )
        }
    }

    private fun handleTransactionUpdated(record: BleTransmissionRecord) {
        _state.update { current ->
            val updatedRecent = (listOf(record) + current.recentDeliveries.filterNot { it.id == record.id })
                .take(MAX_RECENT_DELIVERIES)
            when (record.status) {
                BleDeliveryStatus.QUEUED -> current.copy(
                    totalTransactionsQueued = current.totalTransactionsQueued + 1,
                    recentDeliveries = updatedRecent
                )

                BleDeliveryStatus.TRANSMITTING -> current.copy(
                    recentDeliveries = updatedRecent
                )

                BleDeliveryStatus.TRANSMITTED -> current.copy(
                    totalTransactionsTransmitted = current.totalTransactionsTransmitted + 1,
                    lastTransmissionError = null,
                    recentDeliveries = updatedRecent
                )

                BleDeliveryStatus.ACKNOWLEDGED -> current.copy(
                    totalTransactionsAcknowledged = current.totalTransactionsAcknowledged + 1,
                    lastTransmissionError = null,
                    recentDeliveries = updatedRecent
                )

                BleDeliveryStatus.FAILED -> current.copy(
                    totalTransactionsFailed = current.totalTransactionsFailed + 1,
                    lastTransmissionError = record.errorReason ?: "BLE 傳輸失敗",
                    recentDeliveries = updatedRecent
                )
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun handleLinkDesynchronized(deviceAddress: String, reason: String) {
        _state.update { it.copy(lastTransmissionError = reason) }
        val device = connectedDevices[deviceAddress]
        if (device != null && hasBlePermissions()) {
            appendLog(
                BleLogDirection.SYS,
                "RECOVER",
                "因 callback 不同步，主動中斷 ${BlePrivacyUtils.maskMacAddress(deviceAddress)} 以待清潔重連"
            )
            try {
                gattServer?.cancelConnection(device)
            } catch (_: Exception) {
            }
        }
    }

    private fun resolveCharacteristicByUuid(uuid: UUID): BluetoothGattCharacteristic? = when (uuid) {
        BleConstants.CHAR_HID_REPORT -> hidReportChar
        BleConstants.CHAR_BATTERY_LEVEL -> batteryLevelChar
        customTxUuid -> customTxChar
        else -> null
    }

    private fun validatePreconditions(): BluetoothLeAdvertiser? {
        if (!hasBlePermissions()) {
            reportStartupError("PERM", "缺少藍牙廣播或連線權限，請先授權")
            return null
        }
        val adapter = bluetoothAdapter
        if (adapter == null) {
            reportStartupError("SYS", "此裝置不支援藍牙硬體")
            return null
        }
        if (!adapter.isEnabled) {
            reportStartupError("SYS", "藍牙未開啟，請先啟用系統藍牙")
            return null
        }
        val leAdvertiser = adapter.bluetoothLeAdvertiser
        if (leAdvertiser == null) {
            val msg = "此裝置不支援 BLE Peripheral 廣播模式"
            _state.update {
                it.copy(
                    advertisingSupported = false,
                    advertisingState = AdvertisingState.Error(msg)
                )
            }
            appendLog(BleLogDirection.ERR, "ADV", msg)
            return null
        }
        return leAdvertiser
    }

    private fun reportStartupError(source: String, message: String) {
        _state.update { it.copy(advertisingState = AdvertisingState.Error(message)) }
        appendLog(BleLogDirection.ERR, source, message)
    }

    @SuppressLint("MissingPermission")
    private fun openServerOrReportError(generation: Long): BluetoothGattServer? {
        val manager = bluetoothManager ?: return null
        val server = try {
            manager.openGattServer(context, createGattServerCallback(generation))
        } catch (se: SecurityException) {
            reportStartupError("GATT", "無法開啟 GATT Server：${se.message}")
            return null
        }
        if (server == null) {
            reportStartupError("GATT", "openGattServer 回傳 null，請確認藍牙服務正常")
        }
        return server
    }

    @SuppressLint("MissingPermission")
    private fun stopInternal(silent: Boolean, clearDesiredRunning: Boolean) {
        if (clearDesiredRunning) {
            desiredRunning = false
            resumeAdvertisingOnForeground = false
        }
        serverGeneration.incrementAndGet()
        val perms = hasBlePermissions()
        advertiserController.stop(hasPermissions = perms)
        notificationDispatcher.resetAllSessions("GATT Server 已停止或重啟")

        if (perms) {
            try {
                gattServer?.clearServices()
                gattServer?.close()
            } catch (_: Exception) {
            }
        }
        synchronized(serviceQueueLock) {
            pendingServices.clear()
        }
        gattServer = null
        pendingAdvertiser = null
        hidReportChar = null
        batteryLevelChar = null
        customTxChar = null
        connectedDevices.clear()
        clientStates.clear()

        _state.update {
            it.copy(
                advertisingState = AdvertisingState.Idle,
                dispatcherState = BleDispatcherState.Idle,
                servicesRegistered = emptyList(),
                connectedClients = emptyList()
            )
        }
        if (!silent) {
            appendLog(BleLogDirection.SYS, "ADV", "已停止 BLE 廣播並關閉 GATT Server")
        }
    }

    @SuppressLint("MissingPermission")
    private fun enqueueNextServiceLocked(generation: Long) {
        if (serverGeneration.get() != generation) return
        val next = synchronized(serviceQueueLock) { pendingServices.removeFirstOrNull() }
        if (next == null) {
            val leAdvertiser = pendingAdvertiser ?: return
            advertiserController.start(
                leAdvertiser = leAdvertiser,
                customServiceUuid = customServiceUuid,
                includeCustomUuid = true
            )
            return
        }
        val (label, service) = next
        val added = try {
            gattServer?.addService(service) == true
        } catch (se: SecurityException) {
            appendLog(BleLogDirection.ERR, "GATT", "註冊 $label 失敗：${se.message}")
            false
        }
        if (!added) {
            appendLog(BleLogDirection.ERR, "GATT", "addService($label) 回傳 false，嘗試繼續")
            enqueueNextServiceLocked(generation)
        }
    }

    private fun createGattServerCallback(generation: Long) = object : BluetoothGattServerCallback() {

        private fun isActiveSession(): Boolean = serverGeneration.get() == generation && gattServer != null

        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            if (!isActiveSession()) return
            val name = BleGattServiceFactory.serviceLabel(service.uuid, customServiceUuid)
            if (status == BluetoothGatt.GATT_SUCCESS) {
                _state.update { current ->
                    val nextList = if (name in current.servicesRegistered) {
                        current.servicesRegistered
                    } else {
                        current.servicesRegistered + name
                    }
                    current.copy(servicesRegistered = nextList)
                }
                appendLog(BleLogDirection.SYS, "GATT", "Service 已掛載：$name")
            } else {
                appendLog(BleLogDirection.ERR, "GATT", "Service 掛載失敗：$name (status=$status)")
            }
            enqueueNextServiceLocked(generation)
        }

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (!isActiveSession()) return
            val addr = device.address
            val masked = BlePrivacyUtils.maskMacAddress(addr)
            val devName = try {
                device.name?.takeIf { it.isNotBlank() } ?: "BLE Client"
            } catch (_: SecurityException) {
                "BLE Client"
            }
            val bond = readBondState(device)

            if (newState == BluetoothProfile.STATE_CONNECTED) {
                val epoch = notificationDispatcher.onDeviceConnected(addr)
                connectedDevices[addr] = device
                clientStates[addr] = ConnectedBleClient(
                    address = addr,
                    name = devName,
                    mtu = BleConstants.DEFAULT_BLE_MTU,
                    hidSubscribed = false,
                    utf8Subscribed = false,
                    batterySubscribed = false,
                    bondState = bond,
                    sessionEpoch = epoch,
                    protocolVersion = BleProtocolVersion.LEGACY_RAW_UTF8
                )
                syncConnectedClientsState()
                appendLog(BleLogDirection.SYS, "CONN", "裝置已連線：$devName ($masked, bond=$bond)")
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                notificationDispatcher.onDeviceDisconnected(addr)
                connectedDevices.remove(addr)
                clientStates.remove(addr)
                syncConnectedClientsState()
                appendLog(BleLogDirection.SYS, "CONN", "裝置已斷線：$devName ($masked, status=$status)")
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            if (!isActiveSession()) return
            val safeMtu = mtu.coerceAtLeast(BleConstants.DEFAULT_BLE_MTU)
            clientStates.computeIfPresent(device.address) { _, current ->
                current.copy(mtu = safeMtu)
            }
            syncConnectedClientsState()
            appendLog(
                BleLogDirection.SYS,
                "MTU",
                "${BlePrivacyUtils.maskMacAddress(device.address)} 協商 MTU=$safeMtu（單包上限 ${safeMtu - 3} bytes）"
            )
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
            if (!isActiveSession()) return
            val server = gattServer ?: return
            val fullData = resolveCharacteristicReadPayload(characteristic.uuid)
            val label = BleGattServiceFactory.characteristicLabel(
                characteristic.uuid,
                customTxUuid,
                customRxUuid
            )

            if (fullData == null) {
                server.sendResponse(
                    device,
                    requestId,
                    BluetoothGatt.GATT_READ_NOT_PERMITTED,
                    offset,
                    null
                )
                appendLog(BleLogDirection.ERR, "READ", "拒絕讀取 $label")
                return
            }

            val sliced = HidProtocolUtils.sliceForOffset(fullData, offset)
            if (sliced == null) {
                server.sendResponse(
                    device,
                    requestId,
                    BluetoothGatt.GATT_INVALID_OFFSET,
                    offset,
                    null
                )
                appendLog(
                    BleLogDirection.ERR,
                    "READ",
                    "$label offset=$offset 超出範圍 (size=${fullData.size})"
                )
                return
            }

            server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, sliced)
            val (summary, hex) = BlePrivacyUtils.formatPayloadLog(
                metadataSummary = "$label (offset=$offset, 回傳 ${sliced.size}/${fullData.size}B)",
                verboseSummary = "$label (offset=$offset, 回傳 ${sliced.size}/${fullData.size}B)",
                rawBytes = sliced,
                verbosePayloadLogging = currentConfig.verbosePayloadLogging,
                maxHexBytes = 24
            )
            appendLog(BleLogDirection.RX, "READ", summary, hex)
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            characteristic: BluetoothGattCharacteristic,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (!isActiveSession()) return
            val server = gattServer ?: return
            val bytes = value ?: ByteArray(0)
            val status = handleCharacteristicWrite(device.address, characteristic.uuid, bytes)
            if (responseNeeded) {
                server.sendResponse(
                    device,
                    requestId,
                    status,
                    offset,
                    if (status == BluetoothGatt.GATT_SUCCESS) bytes else null
                )
            }
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            descriptor: BluetoothGattDescriptor
        ) {
            if (!isActiveSession()) return
            val server = gattServer ?: return
            val fullData = resolveDescriptorReadPayload(device.address, descriptor)
            val sliced = HidProtocolUtils.sliceForOffset(fullData, offset)
            if (sliced == null) {
                server.sendResponse(device, requestId, BluetoothGatt.GATT_INVALID_OFFSET, offset, null)
                return
            }
            server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, sliced)
            val charName = BleGattServiceFactory.characteristicLabel(
                descriptor.characteristic?.uuid,
                customTxUuid,
                customRxUuid
            )
            appendLog(
                BleLogDirection.RX,
                "DESC-R",
                "$charName / ${BleGattServiceFactory.descriptorLabel(descriptor.uuid)}"
            )
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorWriteRequest(
            device: BluetoothDevice,
            requestId: Int,
            descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean,
            responseNeeded: Boolean,
            offset: Int,
            value: ByteArray?
        ) {
            if (!isActiveSession()) return
            val server = gattServer ?: return
            val bytes = value ?: ByteArray(0)

            if (descriptor.uuid == BleConstants.DESC_CCCD) {
                val enabled = bytes.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ||
                    bytes.contentEquals(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)
                val parentUuid = descriptor.characteristic?.uuid

                clientStates.compute(device.address) { addr, existing ->
                    val base = existing ?: ConnectedBleClient(
                        address = addr,
                        name = "BLE Client",
                        bondState = readBondState(device),
                        sessionEpoch = notificationDispatcher.currentEpochFor(addr).coerceAtLeast(1L)
                    )
                    when (parentUuid) {
                        BleConstants.CHAR_HID_REPORT -> base.copy(hidSubscribed = enabled)
                        BleConstants.CHAR_BATTERY_LEVEL -> base.copy(batterySubscribed = enabled)
                        customTxUuid -> base.copy(utf8Subscribed = enabled)
                        else -> base
                    }
                }
                syncConnectedClientsState()

                val charName = BleGattServiceFactory.characteristicLabel(
                    parentUuid,
                    customTxUuid,
                    customRxUuid
                )
                val statusText = if (enabled) "啟用 Notify" else "停用 Notify"
                appendLog(
                    BleLogDirection.RX,
                    "CCCD",
                    "${BlePrivacyUtils.maskMacAddress(device.address)} $charName $statusText"
                )
            }

            if (responseNeeded) {
                server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, bytes)
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            if (!isActiveSession()) return
            notificationDispatcher.onNotificationSent(device.address, status)
        }
    }

    private fun resolveCharacteristicReadPayload(uuid: UUID): ByteArray? = when (uuid) {
        BleConstants.CHAR_MANUFACTURER_NAME -> BleConstants.MANUFACTURER_NAME_BYTES
        BleConstants.CHAR_MODEL_NUMBER -> BleConstants.MODEL_NUMBER_BYTES
        BleConstants.CHAR_PNP_ID -> BleConstants.PNP_ID_BYTES
        BleConstants.CHAR_BATTERY_LEVEL -> AndroidBatteryMonitor.toBatteryCharacteristicBytes(
            AndroidBatteryMonitor.readBatteryPercent(context) ?: _state.value.batteryLevelPercent
        )
        BleConstants.CHAR_HID_INFO -> BleConstants.HID_INFO_BYTES
        BleConstants.CHAR_REPORT_MAP -> BleConstants.KEYBOARD_REPORT_MAP
        BleConstants.CHAR_PROTOCOL_MODE -> protocolMode
        BleConstants.CHAR_HID_REPORT -> BleConstants.EMPTY_KEYBOARD_REPORT
        // customTxUuid intentionally omitted: Notify-only, read prohibited
        else -> null
    }

    private fun handleCharacteristicWrite(deviceAddress: String, uuid: UUID, bytes: ByteArray): Int {
        val masked = BlePrivacyUtils.maskMacAddress(deviceAddress)
        return when (uuid) {
            BleConstants.CHAR_PROTOCOL_MODE -> {
                if (bytes.isNotEmpty()) {
                    protocolMode = bytes.copyOf(1)
                }
                appendLog(
                    BleLogDirection.RX,
                    "WRITE",
                    "$masked HID Protocol Mode 設為 0x%02X".format(protocolMode.firstOrNull() ?: 1)
                )
                BluetoothGatt.GATT_SUCCESS
            }

            BleConstants.CHAR_HID_CONTROL_POINT -> {
                val cmd = bytes.firstOrNull()?.toInt() ?: -1
                val desc = when (cmd) {
                    0 -> "Suspend"
                    1 -> "Exit Suspend"
                    else -> "0x%02X".format(cmd)
                }
                appendLog(BleLogDirection.RX, "HID-CP", "$masked HID Control Point: $desc")
                BluetoothGatt.GATT_SUCCESS
            }

            customRxUuid -> {
                val isTrusted = synchronized(trustedAddressesLock) {
                    deviceAddress in trustedDeviceAddresses
                }
                if (!isTrusted) {
                    appendLog(
                        BleLogDirection.ERR,
                        "AUTH",
                        "拒絕未授權裝置 $masked 寫入 Momoji RX (${bytes.size}B)"
                    )
                    return BluetoothGatt.GATT_WRITE_NOT_PERMITTED
                }

                when (val decoded = BleFramedProtocolCodec.decode(bytes)) {
                    is BleFramedPacket.Capability -> {
                        if ((decoded.flags.toInt() and BleFramedPacket.CAP_FLAG_ACK_V1.toInt()) != 0) {
                            clientStates.computeIfPresent(deviceAddress) { _, client ->
                                client.copy(protocolVersion = BleProtocolVersion.V1_FRAMED_ACK)
                            }
                            syncConnectedClientsState()
                            appendLog(
                                BleLogDirection.RX,
                                "PROTO",
                                "$masked 啟用 Momoji v1 應用層 ACK 協定"
                            )
                        }
                    }

                    is BleFramedPacket.Ack -> {
                        notificationDispatcher.onAppLayerAck(deviceAddress, decoded.messageId)
                    }

                    is BleFramedPacket.Nack -> {
                        notificationDispatcher.onAppLayerNack(
                            deviceAddress,
                            decoded.messageId,
                            decoded.reasonCode
                        )
                    }

                    else -> {
                        val utf8Text = String(bytes, Charsets.UTF_8)
                        val (summary, hex) = BlePrivacyUtils.formatPayloadLog(
                            metadataSummary = "收到 Momoji RX 封包 ($masked, ${bytes.size}B)",
                            verboseSummary = "收到 Momoji RX ($masked)：「$utf8Text」(${bytes.size}B)",
                            rawBytes = bytes,
                            verbosePayloadLogging = currentConfig.verbosePayloadLogging
                        )
                        appendLog(BleLogDirection.RX, "MOMOJI-RX", summary, hex)
                    }
                }
                BluetoothGatt.GATT_SUCCESS
            }

            else -> {
                val charName = BleGattServiceFactory.characteristicLabel(
                    uuid,
                    customTxUuid,
                    customRxUuid
                )
                appendLog(BleLogDirection.RX, "WRITE", "$masked $charName (${bytes.size}B)")
                BluetoothGatt.GATT_SUCCESS
            }
        }
    }

    private fun resolveDescriptorReadPayload(
        address: String,
        descriptor: BluetoothGattDescriptor
    ): ByteArray = when (descriptor.uuid) {
        BleConstants.DESC_REPORT_REFERENCE -> BleConstants.REPORT_REFERENCE_INPUT
        BleConstants.DESC_CCCD -> {
            val client = clientStates[address]
            val subscribed = when (descriptor.characteristic?.uuid) {
                BleConstants.CHAR_HID_REPORT -> client?.hidSubscribed == true
                BleConstants.CHAR_BATTERY_LEVEL -> client?.batterySubscribed == true
                customTxUuid -> client?.utf8Subscribed == true
                else -> false
            }
            if (subscribed) {
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
            } else {
                BluetoothGattDescriptor.DISABLE_NOTIFICATION_VALUE
            }
        }

        else -> ByteArray(0)
    }

    private fun handleBluetoothAdapterStateChanged(btState: Int) {
        when (btState) {
            BluetoothAdapter.STATE_TURNING_OFF, BluetoothAdapter.STATE_OFF -> {
                appendLog(BleLogDirection.SYS, "BT", "系統藍牙已關閉，清理 GATT Server 與佇列")
                stopInternal(silent = true, clearDesiredRunning = false)
                refreshHardwareState()
            }

            BluetoothAdapter.STATE_ON -> {
                appendLog(BleLogDirection.SYS, "BT", "系統藍牙已開啟")
                refreshHardwareState()
                if (desiredRunning && hasBlePermissions()) {
                    start(currentConfig)
                }
            }
        }
    }

    private fun handleBondStateChanged(device: BluetoothDevice, newBondState: Int) {
        val mapped = mapBondState(newBondState)
        clientStates.computeIfPresent(device.address) { _, current ->
            current.copy(bondState = mapped)
        }
        syncConnectedClientsState()
        appendLog(
            BleLogDirection.SYS,
            "BOND",
            "${BlePrivacyUtils.maskMacAddress(device.address)} 配對狀態變更：$mapped"
        )
    }

    private fun handleBatteryLevelChanged(percent: Int) {
        val previous = lastReportedBatteryPercent
        lastReportedBatteryPercent = percent
        _state.update { it.copy(batteryLevelPercent = percent) }

        if (previous == percent) return
        val batteryChar = batteryLevelChar ?: return
        val payload = AndroidBatteryMonitor.toBatteryCharacteristicBytes(percent)
        clientStates.values.filter { it.batterySubscribed }.forEach { client ->
            notificationDispatcher.enqueue(
                deviceAddress = client.address,
                characteristicUuid = batteryChar.uuid,
                confirm = false,
                channelLabel = "BATTERY",
                payloadSource = BlePayloadSource.RawFrames(
                    listOf(
                        BleRawFrame(
                            payload = payload,
                            sourceLabel = "BATT",
                            metadataDescription = "電量更新 $percent%",
                            verboseDescription = "電量更新 $percent%"
                        )
                    )
                )
            )
        }
    }

    private fun updateBatterySnapshot() {
        val percent = AndroidBatteryMonitor.readBatteryPercent(context)
        if (percent != null) {
            lastReportedBatteryPercent = percent
            _state.update { it.copy(batteryLevelPercent = percent) }
        }
    }

    @SuppressLint("MissingPermission")
    private fun readBondState(device: BluetoothDevice): BleBondState {
        return try {
            mapBondState(device.bondState)
        } catch (_: SecurityException) {
            BleBondState.UNKNOWN
        }
    }

    private fun mapBondState(bondState: Int): BleBondState = when (bondState) {
        BluetoothDevice.BOND_BONDED -> BleBondState.BONDED
        BluetoothDevice.BOND_BONDING -> BleBondState.BONDING
        BluetoothDevice.BOND_NONE -> BleBondState.NONE
        else -> BleBondState.UNKNOWN
    }

    @Suppress("DEPRECATION")
    private fun extractBluetoothDevice(intent: Intent): BluetoothDevice? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            intent.getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
    }

    private fun registerSystemReceivers() {
        if (!receiversRegistered.compareAndSet(false, true)) return
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        try {
            ContextCompat.registerReceiver(
                context,
                systemEventReceiver,
                filter,
                ContextCompat.RECEIVER_EXPORTED
            )
        } catch (_: Exception) {
            receiversRegistered.set(false)
        }
    }

    private fun unregisterSystemReceivers() {
        if (!receiversRegistered.compareAndSet(true, false)) return
        try {
            context.unregisterReceiver(systemEventReceiver)
        } catch (_: Exception) {
        }
    }

    private fun syncConnectedClientsState() {
        val (trusted, selected) = synchronized(trustedAddressesLock) {
            trustedDeviceAddresses to selectedTargetAddress
        }
        val rawSorted = clientStates.values.sortedBy { it.connectedAtMs }
        val flagged = BleClientAuthorizationPolicy.applyFlags(rawSorted, trusted, selected)
        val effectiveTarget = BleClientAuthorizationPolicy.resolveEffectiveTargetAddress(
            rawSorted,
            trusted,
            selected
        )
        _state.update {
            it.copy(
                connectedClients = flagged,
                trustedDeviceAddresses = trusted,
                selectedTargetAddress = effectiveTarget ?: selected
            )
        }
    }

    private fun appendLog(
        direction: BleLogDirection,
        source: String,
        summary: String,
        hexPayload: String = ""
    ) {
        val entry = BleLogEntry(
            id = logIdGen.getAndIncrement(),
            timestampMs = System.currentTimeMillis(),
            direction = direction,
            source = source,
            summary = summary,
            hexPayload = hexPayload
        )
        _logs.update { current ->
            val updated = listOf(entry) + current
            if (updated.size > MAX_LOG_ENTRIES) updated.take(MAX_LOG_ENTRIES) else updated
        }
    }

    companion object {
        private const val MAX_LOG_ENTRIES = 200
        private const val MAX_RECENT_DELIVERIES = 20
    }
}
