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
import android.bluetooth.le.BluetoothLeAdvertiser
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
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
 * running `kobodeck`.
 *
 * Delegates GATT service construction to [BleGattServiceFactory], BLE advertising to
 * [BleAdvertiserController], and serialized notification delivery to [BleNotificationDispatcher].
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

    private var gattServer: BluetoothGattServer? = null
    private var pendingAdvertiser: BluetoothLeAdvertiser? = null
    private var currentConfig: BleServerConfig = BleServerConfig()

    // Active characteristic references
    private var hidReportChar: BluetoothGattCharacteristic? = null
    private var batteryLevelChar: BluetoothGattCharacteristic? = null
    private var customTxChar: BluetoothGattCharacteristic? = null
    private var customRxUuid: UUID = UUID.fromString(BleConstants.DEFAULT_KOBO_RX_UUID)
    private var customTxUuid: UUID = UUID.fromString(BleConstants.DEFAULT_KOBO_TX_UUID)
    private var customServiceUuid: UUID = UUID.fromString(BleConstants.DEFAULT_KOBO_SERVICE_UUID)

    @Volatile
    private var protocolMode: ByteArray = BleConstants.PROTOCOL_MODE_REPORT.copyOf()

    @Volatile
    private var lastUtf8Payload: ByteArray = ByteArray(0)

    // Sequential addService queue (Android drops overlapping addService calls)
    private val pendingServices = ArrayDeque<Pair<String, BluetoothGattService>>()
    private val serviceQueueLock = Any()

    // Connected devices & CCCD subscription states keyed by device MAC address
    private val connectedDevices = ConcurrentHashMap<String, BluetoothDevice>()
    private val clientStates = ConcurrentHashMap<String, ConnectedBleClient>()

    private val advertiserController = BleAdvertiserController(
        onStateChanged = { nextAdvState ->
            _state.update { it.copy(advertisingState = nextAdvState) }
        },
        onLog = { dir, src, summary -> appendLog(dir, src, summary) }
    )

    private val notificationDispatcher = BleNotificationDispatcher(
        scope = scope,
        gattServerProvider = { gattServer },
        hasPermissionsProvider = ::hasBlePermissions,
        onPacketSent = { bytes ->
            _state.update {
                it.copy(
                    totalPacketsSent = it.totalPacketsSent + 1,
                    totalBytesSent = it.totalBytesSent + bytes
                )
            }
        },
        onLog = ::appendLog
    )

    init {
        refreshHardwareState()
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

    fun refreshHardwareState() {
        val adapter = bluetoothAdapter
        val supported = adapter != null &&
            context.packageManager.hasSystemFeature(PackageManager.FEATURE_BLUETOOTH_LE)
        val enabled = adapter?.isEnabled == true
        val advSupported = supported && (!enabled || adapter?.bluetoothLeAdvertiser != null)
        val perms = hasBlePermissions()

        _state.update {
            it.copy(
                bluetoothSupported = supported,
                bluetoothEnabled = enabled,
                advertisingSupported = advSupported,
                hasPermissions = perms
            )
        }
    }

    @SuppressLint("MissingPermission")
    fun start(config: BleServerConfig) {
        currentConfig = config
        refreshHardwareState()

        val leAdvertiser = validatePreconditions() ?: return
        stopInternal(silent = true)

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

        val targetName = applyBluetoothDeviceName(config.deviceName)
        _state.update {
            it.copy(
                advertisingState = AdvertisingState.Starting,
                servicesRegistered = emptyList(),
                activeConfig = config.copy(deviceName = targetName)
            )
        }

        val server = openServerOrReportError() ?: return
        gattServer = server
        pendingAdvertiser = leAdvertiser

        appendLog(
            BleLogDirection.SYS,
            "GATT",
            "正在註冊 4 個 GATT Services（0x180A / 0x180F / 0x1812 / Custom UTF-8）"
        )

        val built = BleGattServiceFactory.buildAll(
            customServiceUuid = customServiceUuid,
            customTxUuid = customTxUuid,
            customRxUuid = customRxUuid
        )
        hidReportChar = built.hidReportChar
        batteryLevelChar = built.batteryLevelChar
        customTxChar = built.customTxChar

        synchronized(serviceQueueLock) {
            pendingServices.clear()
            built.orderedServices.forEach { pendingServices.addLast(it) }
        }
        enqueueNextServiceLocked()
    }

    fun restart(config: BleServerConfig) {
        appendLog(BleLogDirection.SYS, "GATT", "套用新設定並重啟 GATT Server")
        stopInternal(silent = true)
        start(config)
    }

    fun stop() {
        stopInternal(silent = false)
    }

    /**
     * Sends recognized UTF-8 text to all subscribed `kobodeck` clients.
     * Also mirrors printable ASCII characters over HID Keyboard Report if enabled & subscribed.
     */
    fun sendText(text: String): Boolean {
        if (text.isEmpty()) return false
        lastUtf8Payload = text.toByteArray(Charsets.UTF_8)

        val clients = clientStates.values.toList()
        if (clients.isEmpty()) {
            appendLog(
                BleLogDirection.SYS,
                "TX-LOCAL",
                "目前無連線閱讀器（本機模擬輸出：「$text」）",
                HidProtocolUtils.bytesToHex(lastUtf8Payload)
            )
            return false
        }

        var dispatched = false
        val txChar = customTxChar
        val hidChar = hidReportChar

        clients.forEach { client ->
            val device = connectedDevices[client.address] ?: return@forEach

            if (client.utf8Subscribed && txChar != null) {
                val chunks = HidProtocolUtils.chunkUtf8ByCodePoints(text, client.maxPayloadBytes)
                chunks.forEachIndexed { idx, chunk ->
                    val chunkPreview = String(chunk, Charsets.UTF_8)
                    val tag = if (chunks.size > 1) "UTF8 ${idx + 1}/${chunks.size}" else "UTF8"
                    notificationDispatcher.enqueue(
                        BleNotificationJob(
                            device = device,
                            characteristic = txChar,
                            payload = chunk,
                            confirm = false,
                            sourceLabel = tag,
                            previewText = "傳送「$chunkPreview」(${chunk.size}B)"
                        )
                    )
                }
                dispatched = true
            } else if (client.hidSubscribed && hidChar != null && currentConfig.mirrorAsciiOverHid) {
                text.forEach { ch ->
                    val mapped = HidProtocolUtils.asciiToHidKey(ch)
                    if (mapped != null) {
                        val (mod, keyCode) = mapped
                        notificationDispatcher.enqueueHidKeyPressAndRelease(
                            device = device,
                            hidChar = hidChar,
                            modifier = mod,
                            keyCode = keyCode,
                            label = "ASCII '$ch'"
                        )
                        dispatched = true
                    }
                }
            }
        }

        if (!dispatched) {
            appendLog(
                BleLogDirection.ERR,
                "TX",
                "已連線但遠端尚未訂閱 UTF-8 或 HID Notify（CCCD 0x2902 未啟用）"
            )
        }
        return dispatched
    }

    /**
     * Sends editing/navigation control keys (Backspace, Enter, Space, Arrows) over HID Report
     * (0x2A4D) and Custom UTF-8 TX for subscribed clients.
     */
    fun sendControlKey(key: ControlKey): Boolean {
        val clients = clientStates.values.toList()
        if (clients.isEmpty()) {
            val report = HidProtocolUtils.buildKeyboardReport(keyCode = key.hidUsageId)
            appendLog(
                BleLogDirection.SYS,
                "CTRL-LOCAL",
                "無連線裝置（模擬按鍵：${key.label} / HID 0x%02X）".format(key.hidUsageId),
                HidProtocolUtils.bytesToHex(report)
            )
            return false
        }

        var dispatched = false
        val hidChar = hidReportChar
        val txChar = customTxChar

        clients.forEach { client ->
            val device = connectedDevices[client.address] ?: return@forEach
            if (client.hidSubscribed && hidChar != null) {
                notificationDispatcher.enqueueHidKeyPressAndRelease(
                    device = device,
                    hidChar = hidChar,
                    modifier = 0x00,
                    keyCode = key.hidUsageId,
                    label = key.label
                )
                dispatched = true
            }
            if (client.utf8Subscribed && txChar != null) {
                notificationDispatcher.enqueue(
                    BleNotificationJob(
                        device = device,
                        characteristic = txChar,
                        payload = key.utf8Sequence.toByteArray(Charsets.UTF_8),
                        confirm = false,
                        sourceLabel = "UTF8-CTRL",
                        previewText = "控制鍵「${key.label}」"
                    )
                )
                dispatched = true
            }
        }
        return dispatched
    }

    fun sendTestUtf8Packet() {
        sendText("測試 KoboDeck 繁體中文連線！")
    }

    fun sendTestHidKey() {
        sendControlKey(ControlKey.ENTER)
    }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    fun release() {
        stopInternal(silent = true)
        notificationDispatcher.close()
        scope.cancel()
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
    private fun applyBluetoothDeviceName(requestedName: String): String {
        val targetName = requestedName.trim().ifEmpty { BleConstants.DEFAULT_DEVICE_NAME }
        val adapter = bluetoothAdapter ?: return targetName
        try {
            if (adapter.name != targetName) {
                adapter.name = targetName
            }
        } catch (_: SecurityException) {
            appendLog(BleLogDirection.SYS, "SYS", "系統限制修改藍牙名稱，沿用裝置名稱")
        }
        return targetName
    }

    @SuppressLint("MissingPermission")
    private fun openServerOrReportError(): BluetoothGattServer? {
        val manager = bluetoothManager ?: return null
        val server = try {
            manager.openGattServer(context, gattServerCallback)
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
    private fun stopInternal(silent: Boolean) {
        val perms = hasBlePermissions()
        advertiserController.stop(hasPermissions = perms)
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
                servicesRegistered = emptyList(),
                connectedClients = emptyList()
            )
        }
        if (!silent) {
            appendLog(BleLogDirection.SYS, "ADV", "已停止 BLE 廣播並關閉 GATT Server")
        }
    }

    @SuppressLint("MissingPermission")
    private fun enqueueNextServiceLocked() {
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
            enqueueNextServiceLocked()
        }
    }

    private val gattServerCallback = object : BluetoothGattServerCallback() {

        override fun onServiceAdded(status: Int, service: BluetoothGattService) {
            val name = BleGattServiceFactory.serviceLabel(service.uuid, customServiceUuid)
            if (status == BluetoothGatt.GATT_SUCCESS) {
                _state.update { it.copy(servicesRegistered = it.servicesRegistered + name) }
                appendLog(BleLogDirection.SYS, "GATT", "Service 已掛載：$name")
            } else {
                appendLog(BleLogDirection.ERR, "GATT", "Service 掛載失敗：$name (status=$status)")
            }
            enqueueNextServiceLocked()
        }

        @SuppressLint("MissingPermission")
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            val addr = device.address
            val devName = try {
                device.name?.takeIf { it.isNotBlank() } ?: "BLE Client"
            } catch (_: SecurityException) {
                "BLE Client"
            }

            if (newState == BluetoothProfile.STATE_CONNECTED) {
                connectedDevices[addr] = device
                clientStates[addr] = ConnectedBleClient(address = addr, name = devName)
                syncConnectedClientsState()
                appendLog(BleLogDirection.SYS, "CONN", "裝置已連線：$devName ($addr)")
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                connectedDevices.remove(addr)
                clientStates.remove(addr)
                syncConnectedClientsState()
                appendLog(BleLogDirection.SYS, "CONN", "裝置已斷線：$devName ($addr)")
            }
        }

        override fun onMtuChanged(device: BluetoothDevice, mtu: Int) {
            val safeMtu = mtu.coerceAtLeast(BleConstants.DEFAULT_BLE_MTU)
            clientStates.computeIfPresent(device.address) { _, current ->
                current.copy(mtu = safeMtu)
            }
            syncConnectedClientsState()
            appendLog(
                BleLogDirection.SYS,
                "MTU",
                "${device.address} 協商 MTU=$safeMtu（單包上限 ${safeMtu - 3} bytes）"
            )
        }

        @SuppressLint("MissingPermission")
        override fun onCharacteristicReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            characteristic: BluetoothGattCharacteristic
        ) {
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
                appendLog(BleLogDirection.ERR, "READ", "未知 Characteristic: ${characteristic.uuid}")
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
            appendLog(
                BleLogDirection.RX,
                "READ",
                "$label (offset=$offset, 回傳 ${sliced.size}/${fullData.size}B)",
                HidProtocolUtils.bytesToHex(sliced, maxBytes = 24)
            )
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
            val server = gattServer ?: return
            val bytes = value ?: ByteArray(0)
            handleCharacteristicWrite(characteristic.uuid, bytes)
            if (responseNeeded) {
                server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, bytes)
            }
        }

        @SuppressLint("MissingPermission")
        override fun onDescriptorReadRequest(
            device: BluetoothDevice,
            requestId: Int,
            offset: Int,
            descriptor: BluetoothGattDescriptor
        ) {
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
                "$charName / ${BleGattServiceFactory.descriptorLabel(descriptor.uuid)}",
                HidProtocolUtils.bytesToHex(sliced)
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
            val server = gattServer ?: return
            val bytes = value ?: ByteArray(0)

            if (descriptor.uuid == BleConstants.DESC_CCCD) {
                val enabled = bytes.contentEquals(BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE) ||
                    bytes.contentEquals(BluetoothGattDescriptor.ENABLE_INDICATION_VALUE)
                val parentUuid = descriptor.characteristic?.uuid

                clientStates.compute(device.address) { addr, existing ->
                    val base = existing ?: ConnectedBleClient(address = addr, name = "BLE Client")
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
                    "$charName $statusText",
                    HidProtocolUtils.bytesToHex(bytes)
                )
            }

            if (responseNeeded) {
                server.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, offset, bytes)
            }
        }

        override fun onNotificationSent(device: BluetoothDevice, status: Int) {
            notificationDispatcher.onNotificationSent(status)
        }
    }

    private fun resolveCharacteristicReadPayload(uuid: UUID): ByteArray? = when (uuid) {
        BleConstants.CHAR_MANUFACTURER_NAME -> BleConstants.MANUFACTURER_NAME_BYTES
        BleConstants.CHAR_MODEL_NUMBER -> BleConstants.MODEL_NUMBER_BYTES
        BleConstants.CHAR_PNP_ID -> BleConstants.PNP_ID_BYTES
        BleConstants.CHAR_BATTERY_LEVEL -> BleConstants.BATTERY_LEVEL_FULL
        BleConstants.CHAR_HID_INFO -> BleConstants.HID_INFO_BYTES
        BleConstants.CHAR_REPORT_MAP -> BleConstants.KEYBOARD_REPORT_MAP
        BleConstants.CHAR_PROTOCOL_MODE -> protocolMode
        BleConstants.CHAR_HID_REPORT -> BleConstants.EMPTY_KEYBOARD_REPORT
        customTxUuid -> lastUtf8Payload
        else -> null
    }

    private fun handleCharacteristicWrite(uuid: UUID, bytes: ByteArray) {
        when (uuid) {
            BleConstants.CHAR_PROTOCOL_MODE -> {
                if (bytes.isNotEmpty()) {
                    protocolMode = bytes.copyOf(1)
                }
                appendLog(
                    BleLogDirection.RX,
                    "WRITE",
                    "HID Protocol Mode 設為 0x%02X".format(protocolMode.firstOrNull() ?: 1),
                    HidProtocolUtils.bytesToHex(bytes)
                )
            }

            BleConstants.CHAR_HID_CONTROL_POINT -> {
                val cmd = bytes.firstOrNull()?.toInt() ?: -1
                val desc = when (cmd) {
                    0 -> "Suspend"
                    1 -> "Exit Suspend"
                    else -> "0x%02X".format(cmd)
                }
                appendLog(BleLogDirection.RX, "HID-CP", "HID Control Point: $desc")
            }

            customRxUuid -> {
                val utf8Text = String(bytes, Charsets.UTF_8)
                appendLog(
                    BleLogDirection.RX,
                    "KOBO-RX",
                    "收到 kobodeck 訊息：「$utf8Text」(${bytes.size}B)",
                    HidProtocolUtils.bytesToHex(bytes)
                )
            }

            else -> {
                val charName = BleGattServiceFactory.characteristicLabel(
                    uuid,
                    customTxUuid,
                    customRxUuid
                )
                appendLog(
                    BleLogDirection.RX,
                    "WRITE",
                    "$charName (${bytes.size}B)",
                    HidProtocolUtils.bytesToHex(bytes)
                )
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

    private fun syncConnectedClientsState() {
        val list = clientStates.values.sortedBy { it.connectedAtMs }
        _state.update { it.copy(connectedClients = list) }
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
    }
}
