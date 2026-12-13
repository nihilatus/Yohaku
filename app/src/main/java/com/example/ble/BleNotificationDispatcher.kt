package com.example.ble

import android.bluetooth.BluetoothGatt
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal sealed interface BleStackSubmitResult {
    data object Submitted : BleStackSubmitResult
    data class PermissionDenied(val reason: String) : BleStackSubmitResult
    data class Failed(val reason: String) : BleStackSubmitResult
}

internal interface BleNotificationTransport {
    fun isReady(): Boolean
    fun hasPermissions(): Boolean
    fun isDeviceConnected(deviceAddress: String): Boolean
    fun maxPayloadBytes(deviceAddress: String): Int
    fun sendNotification(
        deviceAddress: String,
        characteristicUuid: UUID,
        payload: ByteArray,
        confirm: Boolean
    ): BleStackSubmitResult
}

internal data class BleRawFrame(
    val payload: ByteArray,
    val sourceLabel: String,
    val metadataDescription: String,
    val verboseDescription: String
)

internal sealed interface BlePayloadSource {
    data class Utf8Text(
        val text: String,
        val protocolVersion: BleProtocolVersion = BleProtocolVersion.LEGACY_RAW_UTF8,
        val messageId: Int? = null
    ) : BlePayloadSource

    data class RawFrames(
        val frames: List<BleRawFrame>
    ) : BlePayloadSource
}

internal data class BleMessageTransaction(
    val id: Long,
    val deviceAddress: String,
    val sessionEpoch: Long,
    val characteristicUuid: UUID,
    val confirm: Boolean,
    val channelLabel: String,
    val payloadSource: BlePayloadSource,
    val maxAckRetries: Int = 2
)

/**
 * Reliable, serialized BLE notification dispatcher built around atomic [BleMessageTransaction]s
 * and an explicit callback-synchronization state machine.
 *
 * Key guarantees:
 * 1. Bounded queue with explicit [BleEnqueueResult.Enqueued] / [BleEnqueueResult.Rejected] outcomes.
 * 2. Notification callback timeout is NEVER counted as success; it transitions the affected link
 *    into [BleDispatcherState.Desynchronized] so late `onNotificationSent` callbacks can never
 *    corrupt subsequent transactions.
 * 3. Multi-chunk UTF-8 messages are sliced against the live negotiated MTU right at dispatch time
 *    and transmitted atomically without interleaving across messages.
 * 4. Disconnection or session reset invalidates the device's session epoch so queued stale
 *    transactions are failed rather than replayed blindly after reconnect.
 */
internal class BleNotificationDispatcher(
    private val scope: CoroutineScope,
    private val transport: BleNotificationTransport,
    private val verboseLoggingProvider: () -> Boolean,
    private val onStateChanged: (BleDispatcherState) -> Unit,
    private val onPacketTransmitted: (byteCount: Int) -> Unit,
    private val onPacketFailed: () -> Unit,
    private val onTransactionUpdated: (BleTransmissionRecord) -> Unit,
    private val onDesynchronized: (deviceAddress: String, reason: String) -> Unit,
    private val onLog: (BleLogDirection, String, String, String) -> Unit,
    private val maxQueueCapacity: Int = DEFAULT_QUEUE_CAPACITY,
    private val notificationTimeoutMs: Long = DEFAULT_NOTIFICATION_TIMEOUT_MS,
    private val ackTimeoutMs: Long = DEFAULT_ACK_TIMEOUT_MS,
    private val packetSpacingMs: Long = DEFAULT_PACKET_SPACING_MS
) {
    private val queue = Channel<BleMessageTransaction>(capacity = maxQueueCapacity)
    private val transactionIdGen = AtomicLong(1L)
    private val messageIdGen = AtomicInteger(1)
    private val closed = AtomicBoolean(false)

    private val lock = Any()
    private val deviceEpochs = ConcurrentHashMap<String, Long>()
    private val desynchronizedDevices = ConcurrentHashMap<String, String>()
    private val pendingAckWaiters = ConcurrentHashMap<Pair<String, Int>, CompletableDeferred<AckOutcome>>()

    private data class InflightNotification(
        val deviceAddress: String,
        val sessionEpoch: Long,
        val transactionId: Long,
        val chunkIndex: Int,
        val deferred: CompletableDeferred<Int>
    )

    private sealed interface AckOutcome {
        data object Acked : AckOutcome
        data class Nacked(val reasonCode: Byte) : AckOutcome
        data object Disconnected : AckOutcome
    }

    private var inflight: InflightNotification? = null

    init {
        startWorker()
    }

    fun nextMessageId(): Int = messageIdGen.getAndIncrement()

    fun onDeviceConnected(deviceAddress: String): Long {
        val nextEpoch: Long
        synchronized(lock) {
            nextEpoch = (deviceEpochs[deviceAddress] ?: 0L) + 1L
            deviceEpochs[deviceAddress] = nextEpoch
            desynchronizedDevices.remove(deviceAddress)
            if (desynchronizedDevices.isEmpty() && inflight == null) {
                onStateChanged(BleDispatcherState.Idle)
            }
        }
        return nextEpoch
    }

    fun onDeviceDisconnected(deviceAddress: String) {
        synchronized(lock) {
            deviceEpochs[deviceAddress] = (deviceEpochs[deviceAddress] ?: 0L) + 1L
            desynchronizedDevices.remove(deviceAddress)
            val active = inflight
            if (active != null && active.deviceAddress == deviceAddress) {
                inflight = null
                active.deferred.complete(STATUS_INTERNAL_DISCONNECTED)
            }
        }
        failPendingAcksForDevice(deviceAddress)
        if (desynchronizedDevices.isEmpty()) {
            onStateChanged(BleDispatcherState.Idle)
        }
    }

    fun markRecovering(deviceAddress: String, reason: String) {
        synchronized(lock) {
            deviceEpochs[deviceAddress] = (deviceEpochs[deviceAddress] ?: 0L) + 1L
            val active = inflight
            if (active != null && active.deviceAddress == deviceAddress) {
                inflight = null
                active.deferred.complete(STATUS_INTERNAL_RESET)
            }
        }
        failPendingAcksForDevice(deviceAddress)
        onStateChanged(BleDispatcherState.Recovering(reason))
    }

    fun clearDesynchronized(deviceAddress: String) {
        synchronized(lock) {
            desynchronizedDevices.remove(deviceAddress)
            deviceEpochs[deviceAddress] = (deviceEpochs[deviceAddress] ?: 0L) + 1L
            if (desynchronizedDevices.isEmpty() && inflight == null) {
                onStateChanged(BleDispatcherState.Idle)
            }
        }
    }

    fun isDeviceDesynchronized(deviceAddress: String): Boolean =
        desynchronizedDevices.containsKey(deviceAddress)

    fun currentEpochFor(deviceAddress: String): Long =
        deviceEpochs[deviceAddress] ?: 0L

    fun enqueue(
        deviceAddress: String,
        characteristicUuid: UUID,
        confirm: Boolean,
        channelLabel: String,
        payloadSource: BlePayloadSource,
        maxAckRetries: Int = 2
    ): BleEnqueueResult {
        if (closed.get()) {
            val msg = "BLE 傳送排程器已關閉"
            onLog(BleLogDirection.ERR, "TX-QUEUE", msg, "")
            return BleEnqueueResult.Rejected(BleRejectReason.DISPATCHER_CLOSED, msg)
        }
        if (!transport.isReady()) {
            val msg = "GATT Server 尚未就緒，無法加入佇列"
            onLog(BleLogDirection.ERR, "TX-QUEUE", msg, "")
            return BleEnqueueResult.Rejected(BleRejectReason.SERVER_NOT_READY, msg)
        }
        if (!transport.hasPermissions()) {
            val msg = "缺少藍牙權限，無法加入佇列"
            onLog(BleLogDirection.ERR, "TX-QUEUE", msg, "")
            return BleEnqueueResult.Rejected(BleRejectReason.NO_PERMISSION, msg)
        }
        if (!transport.isDeviceConnected(deviceAddress)) {
            val msg = "目標裝置 ${BlePrivacyUtils.maskMacAddress(deviceAddress)} 未連線"
            onLog(BleLogDirection.ERR, "TX-QUEUE", msg, "")
            return BleEnqueueResult.Rejected(BleRejectReason.NO_CONNECTED_CLIENT, msg)
        }

        val desyncReason = desynchronizedDevices[deviceAddress]
        if (desyncReason != null) {
            val msg = "BLE 連線狀態不同步，已暫停傳送（$desyncReason），請待重連後再試"
            onLog(BleLogDirection.ERR, "TX-SYNC", msg, "")
            return BleEnqueueResult.Rejected(BleRejectReason.LINK_DESYNCHRONIZED, msg)
        }

        val estimatedBytes: Int
        val estimatedChunks: Int
        when (payloadSource) {
            is BlePayloadSource.Utf8Text -> {
                if (payloadSource.text.isEmpty()) {
                    return BleEnqueueResult.Rejected(BleRejectReason.EMPTY_PAYLOAD, "傳送內容為空")
                }
                val liveMax = transport.maxPayloadBytes(deviceAddress)
                estimatedBytes = payloadSource.text.toByteArray(Charsets.UTF_8).size
                estimatedChunks = if (payloadSource.protocolVersion == BleProtocolVersion.V1_FRAMED_ACK) {
                    val msgId = payloadSource.messageId ?: 0
                    BleFramedProtocolCodec.encodeDataChunks(msgId, payloadSource.text, liveMax).size
                } else {
                    HidProtocolUtils.chunkUtf8ByCodePoints(payloadSource.text, liveMax).size
                }
            }

            is BlePayloadSource.RawFrames -> {
                if (payloadSource.frames.isEmpty()) {
                    return BleEnqueueResult.Rejected(BleRejectReason.EMPTY_PAYLOAD, "無封包可傳送")
                }
                estimatedBytes = payloadSource.frames.sumOf { it.payload.size }
                estimatedChunks = payloadSource.frames.size
            }
        }

        val epoch = synchronized(lock) {
            deviceEpochs.getOrPut(deviceAddress) { 1L }
        }
        val txId = transactionIdGen.getAndIncrement()
        val transaction = BleMessageTransaction(
            id = txId,
            deviceAddress = deviceAddress,
            sessionEpoch = epoch,
            characteristicUuid = characteristicUuid,
            confirm = confirm,
            channelLabel = channelLabel,
            payloadSource = payloadSource,
            maxAckRetries = maxAckRetries
        )

        val sendResult = queue.trySend(transaction)
        if (sendResult.isSuccess) {
            onTransactionUpdated(
                BleTransmissionRecord(
                    id = txId,
                    maskedDeviceAddress = BlePrivacyUtils.maskMacAddress(deviceAddress),
                    channelLabel = channelLabel,
                    byteCount = estimatedBytes,
                    chunkCount = estimatedChunks,
                    status = BleDeliveryStatus.QUEUED
                )
            )
            return BleEnqueueResult.Enqueued(
                transactionId = txId,
                targetAddress = deviceAddress,
                estimatedChunks = estimatedChunks
            )
        }

        val reason = if (sendResult.isClosed) {
            BleRejectReason.DISPATCHER_CLOSED
        } else {
            BleRejectReason.QUEUE_FULL
        }
        val msg = if (reason == BleRejectReason.QUEUE_FULL) {
            "BLE 傳送佇列已滿（上限 $maxQueueCapacity 筆），已拒絕 tx#$txId，避免無聲遺失"
        } else {
            "BLE 傳送佇列已關閉，已拒絕 tx#$txId"
        }
        onPacketFailed()
        onTransactionUpdated(
            BleTransmissionRecord(
                id = txId,
                maskedDeviceAddress = BlePrivacyUtils.maskMacAddress(deviceAddress),
                channelLabel = channelLabel,
                byteCount = estimatedBytes,
                chunkCount = estimatedChunks,
                status = BleDeliveryStatus.FAILED,
                errorReason = msg
            )
        )
        onLog(BleLogDirection.ERR, "TX-QUEUE", msg, "")
        return BleEnqueueResult.Rejected(reason, msg)
    }

    fun onNotificationSent(deviceAddress: String, status: Int) {
        val matched: InflightNotification?
        val ignoreReason: String?
        synchronized(lock) {
            val active = inflight
            when {
                desynchronizedDevices.containsKey(deviceAddress) -> {
                    matched = null
                    ignoreReason = "忽略不同步連線的遲到 callback (${BlePrivacyUtils.maskMacAddress(deviceAddress)}, status=$status)"
                }

                active == null -> {
                    matched = null
                    ignoreReason = "忽略無對應工作的遲到 callback (${BlePrivacyUtils.maskMacAddress(deviceAddress)}, status=$status)"
                }

                active.deviceAddress != deviceAddress -> {
                    matched = null
                    ignoreReason = "忽略其他裝置的 callback (${BlePrivacyUtils.maskMacAddress(deviceAddress)}, status=$status)"
                }

                active.sessionEpoch != deviceEpochs[deviceAddress] -> {
                    matched = null
                    ignoreReason = "忽略舊工作階段的遲到 callback (tx#${active.transactionId}, status=$status)"
                }

                else -> {
                    inflight = null
                    matched = active
                    ignoreReason = null
                }
            }
        }

        if (matched != null) {
            matched.deferred.complete(status)
        } else if (ignoreReason != null) {
            onLog(BleLogDirection.SYS, "TX-SYNC", ignoreReason, "")
        }
    }

    fun onAppLayerAck(deviceAddress: String, messageId: Int) {
        pendingAckWaiters.remove(deviceAddress to messageId)?.complete(AckOutcome.Acked)
    }

    fun onAppLayerNack(deviceAddress: String, messageId: Int, reasonCode: Byte) {
        pendingAckWaiters.remove(deviceAddress to messageId)?.complete(AckOutcome.Nacked(reasonCode))
    }

    /**
     * Cancels in-flight transmission and drains any queued transactions as FAILED.
     * Used on GATT server stop/restart so stale jobs never carry over to the next session.
     */
    fun resetAllSessions(reason: String) {
        synchronized(lock) {
            deviceEpochs.keys.forEach { addr ->
                deviceEpochs[addr] = (deviceEpochs[addr] ?: 0L) + 1L
            }
            desynchronizedDevices.clear()
            inflight?.let { active ->
                inflight = null
                active.deferred.complete(STATUS_INTERNAL_RESET)
            }
        }
        pendingAckWaiters.keys.toList().forEach { key ->
            pendingAckWaiters.remove(key)?.complete(AckOutcome.Disconnected)
        }
        drainQueuedAsFailed(reason)
        onStateChanged(BleDispatcherState.Idle)
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        resetAllSessions("BLE 伺服器已釋放")
        queue.close()
    }

    private fun drainQueuedAsFailed(reason: String) {
        while (true) {
            val stale = queue.tryReceive().getOrNull() ?: break
            val byteCount = estimateByteCount(stale.payloadSource)
            onTransactionUpdated(
                BleTransmissionRecord(
                    id = stale.id,
                    maskedDeviceAddress = BlePrivacyUtils.maskMacAddress(stale.deviceAddress),
                    channelLabel = stale.channelLabel,
                    byteCount = byteCount,
                    chunkCount = 0,
                    status = BleDeliveryStatus.FAILED,
                    errorReason = reason
                )
            )
        }
    }

    private fun failPendingAcksForDevice(deviceAddress: String) {
        pendingAckWaiters.keys.filter { it.first == deviceAddress }.forEach { key ->
            pendingAckWaiters.remove(key)?.complete(AckOutcome.Disconnected)
        }
    }

    private fun startWorker() {
        scope.launch {
            for (tx in queue) {
                processTransaction(tx)
            }
        }
    }

    private suspend fun processTransaction(tx: BleMessageTransaction) {
        val maskedAddr = BlePrivacyUtils.maskMacAddress(tx.deviceAddress)
        val rawByteCount = estimateByteCount(tx.payloadSource)

        fun failTx(reason: String, chunkCount: Int = 0, countAsPacketFailure: Boolean = false) {
            if (countAsPacketFailure) {
                onPacketFailed()
            }
            onTransactionUpdated(
                BleTransmissionRecord(
                    id = tx.id,
                    maskedDeviceAddress = maskedAddr,
                    channelLabel = tx.channelLabel,
                    byteCount = rawByteCount,
                    chunkCount = chunkCount,
                    status = BleDeliveryStatus.FAILED,
                    errorReason = reason
                )
            )
        }

        // Guard 1: verify session epoch, connection, and synchronization before touching BLE stack
        val desyncReason = desynchronizedDevices[tx.deviceAddress]
        if (desyncReason != null) {
            val reason = "連線不同步，略過 tx#${tx.id}（$desyncReason）"
            failTx(reason)
            onLog(BleLogDirection.ERR, "TX-SYNC", reason, "")
            return
        }
        if (currentEpochFor(tx.deviceAddress) != tx.sessionEpoch) {
            val reason = "工作階段已變更，已捨棄過期 tx#${tx.id}"
            failTx(reason)
            onLog(BleLogDirection.SYS, "TX-DROP", reason, "")
            return
        }
        if (!transport.isReady() || !transport.hasPermissions() || !transport.isDeviceConnected(tx.deviceAddress)) {
            val reason = "裝置 $maskedAddr 已斷線或 GATT 未就緒，中止 tx#${tx.id}"
            failTx(reason)
            onLog(BleLogDirection.ERR, "TX", reason, "")
            return
        }

        val usesAppAck = (tx.payloadSource as? BlePayloadSource.Utf8Text)
            ?.let { it.protocolVersion == BleProtocolVersion.V1_FRAMED_ACK && it.messageId != null }
            ?: false
        val maxAttempts = if (usesAppAck) (tx.maxAckRetries + 1).coerceAtLeast(1) else 1

        for (attempt in 1..maxAttempts) {
            val frames = materializeFrames(tx)
            if (frames.isEmpty()) {
                failTx("無有效封包內容")
                return
            }

            onStateChanged(BleDispatcherState.Sending(tx.id))
            onTransactionUpdated(
                BleTransmissionRecord(
                    id = tx.id,
                    maskedDeviceAddress = maskedAddr,
                    channelLabel = tx.channelLabel,
                    byteCount = rawByteCount,
                    chunkCount = frames.size,
                    status = BleDeliveryStatus.TRANSMITTING
                )
            )

            // Register ACK waiter BEFORE sending the last chunk if using v1 protocol
            val ackMessageId = (tx.payloadSource as? BlePayloadSource.Utf8Text)?.messageId
            val ackDeferred = if (usesAppAck && ackMessageId != null) {
                CompletableDeferred<AckOutcome>().also {
                    pendingAckWaiters[tx.deviceAddress to ackMessageId] = it
                }
            } else {
                null
            }

            val chunkSuccess = sendFramesSequentially(tx, frames, rawByteCount, maskedAddr)
            if (!chunkSuccess) {
                if (ackMessageId != null) {
                    pendingAckWaiters.remove(tx.deviceAddress to ackMessageId)
                }
                return
            }

            // Stack confirmed all chunks transmitted
            onTransactionUpdated(
                BleTransmissionRecord(
                    id = tx.id,
                    maskedDeviceAddress = maskedAddr,
                    channelLabel = tx.channelLabel,
                    byteCount = rawByteCount,
                    chunkCount = frames.size,
                    status = BleDeliveryStatus.TRANSMITTED
                )
            )

            if (!usesAppAck || ackDeferred == null || ackMessageId == null) {
                if (desynchronizedDevices.isEmpty()) {
                    onStateChanged(BleDispatcherState.Idle)
                }
                return
            }

            // Wait for remote Momoji v1 application-layer ACK
            val ackOutcome = withTimeoutOrNull(ackTimeoutMs) { ackDeferred.await() }
            pendingAckWaiters.remove(tx.deviceAddress to ackMessageId)

            when (ackOutcome) {
                AckOutcome.Acked -> {
                    onTransactionUpdated(
                        BleTransmissionRecord(
                            id = tx.id,
                            maskedDeviceAddress = maskedAddr,
                            channelLabel = tx.channelLabel,
                            byteCount = rawByteCount,
                            chunkCount = frames.size,
                            status = BleDeliveryStatus.ACKNOWLEDGED
                        )
                    )
                    onLog(
                        BleLogDirection.RX,
                        "ACK",
                        "tx#${tx.id} (msgId=$ackMessageId) 已獲遠端確認",
                        ""
                    )
                    if (desynchronizedDevices.isEmpty()) {
                        onStateChanged(BleDispatcherState.Idle)
                    }
                    return
                }

                AckOutcome.Disconnected -> {
                    failTx("等待遠端 ACK 時連線中斷", chunkCount = frames.size)
                    return
                }

                is AckOutcome.Nacked -> {
                    onLog(
                        BleLogDirection.ERR,
                        "NACK",
                        "tx#${tx.id} 收到遠端 NACK (reason=0x%02X, attempt=$attempt/$maxAttempts)".format(ackOutcome.reasonCode),
                        ""
                    )
                    if (attempt >= maxAttempts) {
                        failTx("遠端回傳 NACK，重送 $maxAttempts 次仍失敗", chunkCount = frames.size)
                        onStateChanged(BleDispatcherState.Failed("遠端回傳 NACK"))
                        return
                    }
                }

                null -> {
                    onLog(
                        BleLogDirection.ERR,
                        "ACK-TIMEOUT",
                        "tx#${tx.id} (msgId=$ackMessageId) 等待遠端 ACK 逾時 (attempt=$attempt/$maxAttempts)",
                        ""
                    )
                    if (attempt >= maxAttempts) {
                        failTx("等待遠端應用層 ACK 逾時（已重送 ${maxAttempts - 1} 次）", chunkCount = frames.size)
                        onStateChanged(BleDispatcherState.Failed("應用層 ACK 逾時"))
                        return
                    }
                }
            }
        }
    }

    private suspend fun sendFramesSequentially(
        tx: BleMessageTransaction,
        frames: List<BleRawFrame>,
        rawByteCount: Int,
        maskedAddr: String
    ): Boolean {
        val total = frames.size
        for (idx in frames.indices) {
            val frame = frames[idx]

            // Re-validate connection & session epoch before every chunk
            if (currentEpochFor(tx.deviceAddress) != tx.sessionEpoch ||
                !transport.isReady() ||
                !transport.hasPermissions() ||
                !transport.isDeviceConnected(tx.deviceAddress)
            ) {
                val reason = "分段傳送中斷（第 ${idx + 1}/$total 包前連線失效）"
                onTransactionUpdated(
                    BleTransmissionRecord(
                        id = tx.id,
                        maskedDeviceAddress = maskedAddr,
                        channelLabel = tx.channelLabel,
                        byteCount = rawByteCount,
                        chunkCount = total,
                        status = BleDeliveryStatus.FAILED,
                        errorReason = reason
                    )
                )
                onLog(BleLogDirection.ERR, frame.sourceLabel, reason, "")
                return false
            }

            val deferred = CompletableDeferred<Int>()
            val entry = InflightNotification(
                deviceAddress = tx.deviceAddress,
                sessionEpoch = tx.sessionEpoch,
                transactionId = tx.id,
                chunkIndex = idx,
                deferred = deferred
            )
            synchronized(lock) {
                inflight = entry
            }

            onStateChanged(BleDispatcherState.Sending(tx.id))
            val submitResult = transport.sendNotification(
                deviceAddress = tx.deviceAddress,
                characteristicUuid = tx.characteristicUuid,
                payload = frame.payload,
                confirm = tx.confirm
            )

            when (submitResult) {
                is BleStackSubmitResult.PermissionDenied -> {
                    clearInflightIfSame(entry)
                    onPacketFailed()
                    val reason = "藍牙權限不足：${submitResult.reason}"
                    onTransactionUpdated(
                        BleTransmissionRecord(
                            id = tx.id,
                            maskedDeviceAddress = maskedAddr,
                            channelLabel = tx.channelLabel,
                            byteCount = rawByteCount,
                            chunkCount = total,
                            status = BleDeliveryStatus.FAILED,
                            errorReason = reason
                        )
                    )
                    onStateChanged(BleDispatcherState.Failed(reason))
                    onLog(BleLogDirection.ERR, frame.sourceLabel, reason, "")
                    return false
                }

                is BleStackSubmitResult.Failed -> {
                    clearInflightIfSame(entry)
                    onPacketFailed()
                    val reason = "Android BLE Stack 拒絕傳送：${submitResult.reason}"
                    onTransactionUpdated(
                        BleTransmissionRecord(
                            id = tx.id,
                            maskedDeviceAddress = maskedAddr,
                            channelLabel = tx.channelLabel,
                            byteCount = rawByteCount,
                            chunkCount = total,
                            status = BleDeliveryStatus.FAILED,
                            errorReason = reason
                        )
                    )
                    onStateChanged(BleDispatcherState.Failed(reason))
                    val (summary, hex) = BlePrivacyUtils.formatPayloadLog(
                        metadataSummary = "tx#${tx.id} 提交失敗 (${frame.payload.size}B)：${submitResult.reason}",
                        verboseSummary = "${frame.verboseDescription} 提交失敗：${submitResult.reason}",
                        rawBytes = frame.payload,
                        verbosePayloadLogging = verboseLoggingProvider()
                    )
                    onLog(BleLogDirection.ERR, frame.sourceLabel, summary, hex)
                    return false
                }

                BleStackSubmitResult.Submitted -> {
                    onStateChanged(BleDispatcherState.AwaitingCallback(tx.id, idx + 1, total))
                }
            }

            val status = withTimeoutOrNull(notificationTimeoutMs) { deferred.await() }

            when (status) {
                null -> {
                    // TIMEOUT: NEVER treat as success! Enter Desynchronized state because Android's
                    // onNotificationSent has no Job ID and a late callback would corrupt future jobs.
                    val reason = "tx#${tx.id} 第 ${idx + 1}/$total 包 callback 逾時 (${notificationTimeoutMs}ms)，傳輸狀態不明"
                    synchronized(lock) {
                        clearInflightLockedIfSame(entry)
                        desynchronizedDevices[tx.deviceAddress] = reason
                        deviceEpochs[tx.deviceAddress] = (deviceEpochs[tx.deviceAddress] ?: 0L) + 1L
                    }
                    onPacketFailed()
                    onTransactionUpdated(
                        BleTransmissionRecord(
                            id = tx.id,
                            maskedDeviceAddress = maskedAddr,
                            channelLabel = tx.channelLabel,
                            byteCount = rawByteCount,
                            chunkCount = total,
                            status = BleDeliveryStatus.FAILED,
                            errorReason = reason
                        )
                    )
                    onStateChanged(BleDispatcherState.Desynchronized(tx.deviceAddress, reason))
                    onLog(BleLogDirection.ERR, "TX-TIMEOUT", reason, "")
                    onDesynchronized(tx.deviceAddress, reason)
                    return false
                }

                STATUS_INTERNAL_DISCONNECTED -> {
                    clearInflightIfSame(entry)
                    onPacketFailed()
                    val reason = "tx#${tx.id} 傳送中途連線中斷（第 ${idx + 1}/$total 包）"
                    onTransactionUpdated(
                        BleTransmissionRecord(
                            id = tx.id,
                            maskedDeviceAddress = maskedAddr,
                            channelLabel = tx.channelLabel,
                            byteCount = rawByteCount,
                            chunkCount = total,
                            status = BleDeliveryStatus.FAILED,
                            errorReason = reason
                        )
                    )
                    onLog(BleLogDirection.ERR, "TX-DISC", reason, "")
                    return false
                }

                STATUS_INTERNAL_RESET -> {
                    clearInflightIfSame(entry)
                    val reason = "tx#${tx.id} 因 GATT 工作階段重置而中止"
                    onTransactionUpdated(
                        BleTransmissionRecord(
                            id = tx.id,
                            maskedDeviceAddress = maskedAddr,
                            channelLabel = tx.channelLabel,
                            byteCount = rawByteCount,
                            chunkCount = total,
                            status = BleDeliveryStatus.FAILED,
                            errorReason = reason
                        )
                    )
                    onLog(BleLogDirection.SYS, "TX-RESET", reason, "")
                    return false
                }

                BluetoothGatt.GATT_SUCCESS -> {
                    onPacketTransmitted(frame.payload.size)
                    val (summary, hex) = BlePrivacyUtils.formatPayloadLog(
                        metadataSummary = "tx#${tx.id} ${frame.metadataDescription}（BLE Stack 已回報傳送）",
                        verboseSummary = "tx#${tx.id} ${frame.verboseDescription}（BLE Stack 已回報傳送）",
                        rawBytes = frame.payload,
                        verbosePayloadLogging = verboseLoggingProvider()
                    )
                    onLog(BleLogDirection.TX, frame.sourceLabel, summary, hex)
                    if (packetSpacingMs > 0L) {
                        delay(packetSpacingMs)
                    }
                }

                else -> {
                    clearInflightIfSame(entry)
                    onPacketFailed()
                    val reason = "tx#${tx.id} 第 ${idx + 1}/$total 包 BLE 傳送失敗 (status=$status)"
                    onTransactionUpdated(
                        BleTransmissionRecord(
                            id = tx.id,
                            maskedDeviceAddress = maskedAddr,
                            channelLabel = tx.channelLabel,
                            byteCount = rawByteCount,
                            chunkCount = total,
                            status = BleDeliveryStatus.FAILED,
                            errorReason = reason
                        )
                    )
                    onStateChanged(BleDispatcherState.Failed(reason))
                    val (summary, hex) = BlePrivacyUtils.formatPayloadLog(
                        metadataSummary = reason,
                        verboseSummary = "${frame.verboseDescription} 失敗 (status=$status)",
                        rawBytes = frame.payload,
                        verbosePayloadLogging = verboseLoggingProvider()
                    )
                    onLog(BleLogDirection.ERR, frame.sourceLabel, summary, hex)
                    return false
                }
            }
        }
        return true
    }

    private fun materializeFrames(tx: BleMessageTransaction): List<BleRawFrame> {
        return when (val source = tx.payloadSource) {
            is BlePayloadSource.RawFrames -> source.frames
            is BlePayloadSource.Utf8Text -> {
                // Always slice with the live negotiated MTU right before sending so MTU changes
                // never cause oversized ATT notifications.
                val liveMaxBytes = transport.maxPayloadBytes(tx.deviceAddress)
                if (source.protocolVersion == BleProtocolVersion.V1_FRAMED_ACK && source.messageId != null) {
                    val encodedChunks = BleFramedProtocolCodec.encodeDataChunks(
                        messageId = source.messageId,
                        text = source.text,
                        maxPacketBytes = liveMaxBytes
                    )
                    encodedChunks.mapIndexed { idx, bytes ->
                        val tag = if (encodedChunks.size > 1) "UTF8v1 ${idx + 1}/${encodedChunks.size}" else "UTF8v1"
                        BleRawFrame(
                            payload = bytes,
                            sourceLabel = tag,
                            metadataDescription = "UTF-8 v1 msg#${source.messageId} (${bytes.size}B)",
                            verboseDescription = "UTF-8 v1 msg#${source.messageId} (${bytes.size}B)"
                        )
                    }
                } else {
                    val chunks = HidProtocolUtils.chunkUtf8ByCodePoints(source.text, liveMaxBytes)
                    chunks.mapIndexed { idx, chunk ->
                        val tag = if (chunks.size > 1) "UTF8 ${idx + 1}/${chunks.size}" else "UTF8"
                        val chunkPreview = String(chunk, Charsets.UTF_8)
                        BleRawFrame(
                            payload = chunk,
                            sourceLabel = tag,
                            metadataDescription = "UTF-8 分段 ${idx + 1}/${chunks.size} (${chunk.size}B)",
                            verboseDescription = "傳送「$chunkPreview」(${chunk.size}B)"
                        )
                    }
                }
            }
        }
    }

    private fun estimateByteCount(source: BlePayloadSource): Int = when (source) {
        is BlePayloadSource.Utf8Text -> source.text.toByteArray(Charsets.UTF_8).size
        is BlePayloadSource.RawFrames -> source.frames.sumOf { it.payload.size }
    }

    private fun clearInflightIfSame(entry: InflightNotification) {
        synchronized(lock) {
            clearInflightLockedIfSame(entry)
        }
    }

    private fun clearInflightLockedIfSame(entry: InflightNotification) {
        if (inflight === entry) {
            inflight = null
        }
    }

    companion object {
        const val DEFAULT_QUEUE_CAPACITY = 64
        const val DEFAULT_NOTIFICATION_TIMEOUT_MS = 1200L
        const val DEFAULT_ACK_TIMEOUT_MS = 1500L
        const val DEFAULT_PACKET_SPACING_MS = 12L

        private const val STATUS_INTERNAL_DISCONNECTED = -1001
        private const val STATUS_INTERNAL_RESET = -1002
    }
}
