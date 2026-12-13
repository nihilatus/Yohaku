package com.example.ble

import android.bluetooth.BluetoothGatt
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class BleNotificationDispatcherTest {

    private val txUuid: UUID = UUID.fromString(BleConstants.DEFAULT_KOBO_TX_UUID)
    private val deviceAddr = "AA:BB:CC:DD:EE:FF"

    private class FakeBleTransport(
        var ready: Boolean = true,
        var permissions: Boolean = true,
        val connectedDevices: MutableSet<String> = mutableSetOf("AA:BB:CC:DD:EE:FF"),
        val maxPayloadByDevice: MutableMap<String, Int> = mutableMapOf("AA:BB:CC:DD:EE:FF" to 20),
        var submitResultProvider: (device: String, payload: ByteArray) -> BleStackSubmitResult =
            { _, _ -> BleStackSubmitResult.Submitted }
    ) : BleNotificationTransport {
        data class SentCall(
            val deviceAddress: String,
            val characteristicUuid: UUID,
            val payload: ByteArray
        )

        val sentCalls = mutableListOf<SentCall>()

        override fun isReady(): Boolean = ready
        override fun hasPermissions(): Boolean = permissions
        override fun isDeviceConnected(deviceAddress: String): Boolean = deviceAddress in connectedDevices
        override fun maxPayloadBytes(deviceAddress: String): Int = maxPayloadByDevice[deviceAddress] ?: 20

        override fun sendNotification(
            deviceAddress: String,
            characteristicUuid: UUID,
            payload: ByteArray,
            confirm: Boolean
        ): BleStackSubmitResult {
            val res = submitResultProvider(deviceAddress, payload)
            if (res is BleStackSubmitResult.Submitted) {
                sentCalls.add(SentCall(deviceAddress, characteristicUuid, payload.copyOf()))
            }
            return res
        }
    }

    @Test
    fun queueAcceptsWorkNormallyAndTracksTransmittedCountOnlyOnGattSuccess() = runTest {
        val transport = FakeBleTransport()
        val states = mutableListOf<BleDispatcherState>()
        val records = mutableListOf<BleTransmissionRecord>()
        var packetsSent = 0
        var bytesSent = 0
        var packetsFailed = 0

        val dispatcher = BleNotificationDispatcher(
            scope = backgroundScope,
            transport = transport,
            verboseLoggingProvider = { false },
            onStateChanged = { states.add(it) },
            onPacketTransmitted = { bytes ->
                packetsSent++
                bytesSent += bytes
            },
            onPacketFailed = { packetsFailed++ },
            onTransactionUpdated = { records.add(it) },
            onDesynchronized = { _, _ -> },
            onLog = { _, _, _, _ -> },
            packetSpacingMs = 0L
        )
        dispatcher.onDeviceConnected(deviceAddr)

        val enqueueResult = dispatcher.enqueue(
            deviceAddress = deviceAddr,
            characteristicUuid = txUuid,
            confirm = false,
            channelLabel = "UTF8",
            payloadSource = BlePayloadSource.Utf8Text("你好")
        )
        assertTrue(enqueueResult is BleEnqueueResult.Enqueued)
        runCurrent()

        assertEquals(1, transport.sentCalls.size)
        // Before callback: packet is NOT counted as sent
        assertEquals(0, packetsSent)

        dispatcher.onNotificationSent(deviceAddr, BluetoothGatt.GATT_SUCCESS)
        runCurrent()

        assertEquals(1, packetsSent)
        assertEquals("你好".toByteArray(Charsets.UTF_8).size, bytesSent)
        assertEquals(0, packetsFailed)
        assertEquals(BleDeliveryStatus.TRANSMITTED, records.last().status)
        assertTrue(states.last() is BleDispatcherState.Idle)
        dispatcher.close()
    }

    @Test
    fun queueFullExplicitlyRejectsWithoutSilentDrop() = runTest {
        val transport = FakeBleTransport()
        val logs = mutableListOf<String>()
        var packetsFailed = 0

        val dispatcher = BleNotificationDispatcher(
            scope = backgroundScope,
            transport = transport,
            verboseLoggingProvider = { false },
            onStateChanged = {},
            onPacketTransmitted = {},
            onPacketFailed = { packetsFailed++ },
            onTransactionUpdated = {},
            onDesynchronized = { _, _ -> },
            onLog = { _, _, summary, _ -> logs.add(summary) },
            maxQueueCapacity = 2,
            packetSpacingMs = 0L
        )
        dispatcher.onDeviceConnected(deviceAddr)

        // First tx will be picked up by worker and pause awaiting callback
        val r1 = dispatcher.enqueue(deviceAddr, txUuid, false, "UTF8", BlePayloadSource.Utf8Text("1"))
        runCurrent()
        // Next 2 fill the bounded channel capacity=2
        val r2 = dispatcher.enqueue(deviceAddr, txUuid, false, "UTF8", BlePayloadSource.Utf8Text("2"))
        val r3 = dispatcher.enqueue(deviceAddr, txUuid, false, "UTF8", BlePayloadSource.Utf8Text("3"))
        // 4th MUST be explicitly rejected with QUEUE_FULL
        val r4 = dispatcher.enqueue(deviceAddr, txUuid, false, "UTF8", BlePayloadSource.Utf8Text("4"))

        assertTrue(r1 is BleEnqueueResult.Enqueued)
        assertTrue(r2 is BleEnqueueResult.Enqueued)
        assertTrue(r3 is BleEnqueueResult.Enqueued)
        assertTrue(r4 is BleEnqueueResult.Rejected)
        assertEquals(BleRejectReason.QUEUE_FULL, (r4 as BleEnqueueResult.Rejected).reason)
        assertEquals(1, packetsFailed)
        assertTrue(logs.any { it.contains("佇列已滿") })
        dispatcher.close()
    }

    @Test
    fun notificationTimeoutNeverCountsAsSuccessAndEntersDesynchronizedState() = runTest {
        val transport = FakeBleTransport()
        val states = mutableListOf<BleDispatcherState>()
        val records = mutableListOf<BleTransmissionRecord>()
        var packetsSent = 0
        var packetsFailed = 0
        var desyncCalls = 0

        val dispatcher = BleNotificationDispatcher(
            scope = backgroundScope,
            transport = transport,
            verboseLoggingProvider = { false },
            onStateChanged = { states.add(it) },
            onPacketTransmitted = { packetsSent++ },
            onPacketFailed = { packetsFailed++ },
            onTransactionUpdated = { records.add(it) },
            onDesynchronized = { _, _ -> desyncCalls++ },
            onLog = { _, _, _, _ -> },
            notificationTimeoutMs = 500L,
            packetSpacingMs = 0L
        )
        dispatcher.onDeviceConnected(deviceAddr)

        val enqueued = dispatcher.enqueue(deviceAddr, txUuid, false, "UTF8", BlePayloadSource.Utf8Text("逾時測試"))
        assertTrue(enqueued is BleEnqueueResult.Enqueued)
        runCurrent()
        assertEquals(1, transport.sentCalls.size)

        // Advance past timeout without delivering onNotificationSent
        advanceTimeBy(600L)
        runCurrent()

        assertEquals(0, packetsSent)
        assertEquals(1, packetsFailed)
        assertEquals(1, desyncCalls)
        assertTrue(dispatcher.isDeviceDesynchronized(deviceAddr))
        assertTrue(states.last() is BleDispatcherState.Desynchronized)
        assertEquals(BleDeliveryStatus.FAILED, records.last().status)

        // Subsequent enqueue while desynchronized MUST be rejected
        val rejected = dispatcher.enqueue(deviceAddr, txUuid, false, "UTF8", BlePayloadSource.Utf8Text("後續文字"))
        assertTrue(rejected is BleEnqueueResult.Rejected)
        assertEquals(BleRejectReason.LINK_DESYNCHRONIZED, (rejected as BleEnqueueResult.Rejected).reason)
        dispatcher.close()
    }

    @Test
    fun notificationStackFailureNeverCountsAsSuccessAndAbortsRemainingChunks() = runTest {
        val transport = FakeBleTransport(maxPayloadByDevice = mutableMapOf(deviceAddr to 6))
        val records = mutableListOf<BleTransmissionRecord>()
        var packetsSent = 0
        var packetsFailed = 0

        val dispatcher = BleNotificationDispatcher(
            scope = backgroundScope,
            transport = transport,
            verboseLoggingProvider = { false },
            onStateChanged = {},
            onPacketTransmitted = { packetsSent++ },
            onPacketFailed = { packetsFailed++ },
            onTransactionUpdated = { records.add(it) },
            onDesynchronized = { _, _ -> },
            onLog = { _, _, _, _ -> },
            packetSpacingMs = 0L
        )
        dispatcher.onDeviceConnected(deviceAddr)

        // 4 Chinese characters = 12 bytes -> 2 chunks of 6 bytes
        dispatcher.enqueue(deviceAddr, txUuid, false, "UTF8", BlePayloadSource.Utf8Text("繁體中文"))
        runCurrent()
        assertEquals(1, transport.sentCalls.size)

        // First chunk fails with GATT_FAILURE (0x101)
        dispatcher.onNotificationSent(deviceAddr, BluetoothGatt.GATT_FAILURE)
        runCurrent()

        assertEquals(0, packetsSent)
        assertEquals(1, packetsFailed)
        // Second chunk MUST NOT be transmitted after chunk 1 failed
        assertEquals(1, transport.sentCalls.size)
        assertEquals(BleDeliveryStatus.FAILED, records.last().status)
        dispatcher.close()
    }

    @Test
    fun lateCallbackAfterTimeoutCannotCompleteNextTransaction() = runTest {
        val transport = FakeBleTransport()
        val records = mutableListOf<BleTransmissionRecord>()
        var packetsSent = 0

        val dispatcher = BleNotificationDispatcher(
            scope = backgroundScope,
            transport = transport,
            verboseLoggingProvider = { false },
            onStateChanged = {},
            onPacketTransmitted = { packetsSent++ },
            onPacketFailed = {},
            onTransactionUpdated = { records.add(it) },
            onDesynchronized = { _, _ -> },
            onLog = { _, _, _, _ -> },
            notificationTimeoutMs = 400L,
            packetSpacingMs = 0L
        )
        dispatcher.onDeviceConnected(deviceAddr)

        // Tx1 times out
        dispatcher.enqueue(deviceAddr, txUuid, false, "UTF8", BlePayloadSource.Utf8Text("第一筆"))
        runCurrent()
        advanceTimeBy(450L)
        runCurrent()
        assertTrue(dispatcher.isDeviceDesynchronized(deviceAddr))
        assertEquals(0, packetsSent)

        // Late callback from Tx1 arrives while Desynchronized -> MUST be ignored
        dispatcher.onNotificationSent(deviceAddr, BluetoothGatt.GATT_SUCCESS)
        advanceUntilIdle()
        assertEquals(0, packetsSent)

        // Simulate clean reconnect (new session epoch) and send Tx2
        dispatcher.onDeviceDisconnected(deviceAddr)
        dispatcher.onDeviceConnected(deviceAddr)
        assertFalse(dispatcher.isDeviceDesynchronized(deviceAddr))

        // Even if a stray callback arrives before Tx2 is submitted, it does nothing
        dispatcher.onNotificationSent(deviceAddr, BluetoothGatt.GATT_SUCCESS)
        assertEquals(0, packetsSent)

        val r2 = dispatcher.enqueue(deviceAddr, txUuid, false, "UTF8", BlePayloadSource.Utf8Text("第二筆"))
        assertTrue(r2 is BleEnqueueResult.Enqueued)
        runCurrent()
        assertEquals(2, transport.sentCalls.size)
        assertEquals(0, packetsSent) // still awaiting Tx2 callback

        // Genuine callback for Tx2 completes it
        dispatcher.onNotificationSent(deviceAddr, BluetoothGatt.GATT_SUCCESS)
        runCurrent()
        assertEquals(1, packetsSent)
        assertEquals(BleDeliveryStatus.TRANSMITTED, records.last().status)
        dispatcher.close()
    }

    @Test
    fun disconnectAbortsInflightAndDropsStaleQueuedTransactionsAcrossReconnect() = runTest {
        val transport = FakeBleTransport()
        val records = mutableListOf<BleTransmissionRecord>()
        var packetsSent = 0

        val dispatcher = BleNotificationDispatcher(
            scope = backgroundScope,
            transport = transport,
            verboseLoggingProvider = { false },
            onStateChanged = {},
            onPacketTransmitted = { packetsSent++ },
            onPacketFailed = {},
            onTransactionUpdated = { records.add(it) },
            onDesynchronized = { _, _ -> },
            onLog = { _, _, _, _ -> },
            packetSpacingMs = 0L
        )
        dispatcher.onDeviceConnected(deviceAddr)

        val r1 = dispatcher.enqueue(deviceAddr, txUuid, false, "UTF8", BlePayloadSource.Utf8Text("舊訊息A"))
        runCurrent()
        val r2 = dispatcher.enqueue(deviceAddr, txUuid, false, "UTF8", BlePayloadSource.Utf8Text("舊訊息B"))
        assertTrue(r1 is BleEnqueueResult.Enqueued)
        assertTrue(r2 is BleEnqueueResult.Enqueued)
        assertEquals(1, transport.sentCalls.size)

        // Disconnect happens before Tx1 finishes and while Tx2 is still queued
        transport.connectedDevices.remove(deviceAddr)
        dispatcher.onDeviceDisconnected(deviceAddr)
        // Reconnect immediately
        transport.connectedDevices.add(deviceAddr)
        dispatcher.onDeviceConnected(deviceAddr)
        runCurrent()

        // Neither stale Tx1 nor stale Tx2 should be sent or marked successful!
        assertEquals(0, packetsSent)
        assertEquals(1, transport.sentCalls.size) // Tx2 was never sent to BLE stack
        val finalById = records.groupBy { it.id }.mapValues { it.value.last().status }
        assertEquals(BleDeliveryStatus.FAILED, finalById[(r1 as BleEnqueueResult.Enqueued).transactionId])
        assertEquals(BleDeliveryStatus.FAILED, finalById[(r2 as BleEnqueueResult.Enqueued).transactionId])
        dispatcher.close()
    }

    @Test
    fun multipleChunkedMessagesNeverInterleaveAndRespectDynamicMtuChanges() = runTest {
        val transport = FakeBleTransport(maxPayloadByDevice = mutableMapOf(deviceAddr to 9))
        val dispatcher = BleNotificationDispatcher(
            scope = backgroundScope,
            transport = transport,
            verboseLoggingProvider = { false },
            onStateChanged = {},
            onPacketTransmitted = {},
            onPacketFailed = {},
            onTransactionUpdated = {},
            onDesynchronized = { _, _ -> },
            onLog = { _, _, _, _ -> },
            packetSpacingMs = 0L
        )
        dispatcher.onDeviceConnected(deviceAddr)

        // Enqueue two multi-chunk messages back-to-back
        val msg1 = "一二三四五六" // 18 bytes -> 2 chunks at MTU payload=9
        val msg2 = "甲乙丙丁戊己" // 18 bytes -> if MTU shrinks to 6 before msg2 starts -> 3 chunks of 6 bytes
        dispatcher.enqueue(deviceAddr, txUuid, false, "UTF8", BlePayloadSource.Utf8Text(msg1))
        dispatcher.enqueue(deviceAddr, txUuid, false, "UTF8", BlePayloadSource.Utf8Text(msg2))

        // Pump first chunk of msg1 (max=9 -> "一二三")
        runCurrent()
        assertEquals(1, transport.sentCalls.size)
        assertEquals("一二三", String(transport.sentCalls[0].payload, Charsets.UTF_8))

        // Shrink MTU BEFORE msg2 is dispatched!
        transport.maxPayloadByDevice[deviceAddr] = 6

        // Complete chunk 1 & 2 of msg1
        dispatcher.onNotificationSent(deviceAddr, BluetoothGatt.GATT_SUCCESS)
        runCurrent()
        assertEquals("四五六", String(transport.sentCalls[1].payload, Charsets.UTF_8))
        dispatcher.onNotificationSent(deviceAddr, BluetoothGatt.GATT_SUCCESS)
        runCurrent()

        // Now msg2 starts with updated maxPayload=6 (<= 6 bytes per chunk, never interleaved with msg1!)
        val msg2Chunks = mutableListOf<String>()
        while (transport.sentCalls.size > 2 + msg2Chunks.size) {
            val payload = transport.sentCalls[2 + msg2Chunks.size].payload
            assertTrue("Chunk ${payload.size}B exceeded shrunk MTU payload 6B", payload.size <= 6)
            msg2Chunks.add(String(payload, Charsets.UTF_8))
            dispatcher.onNotificationSent(deviceAddr, BluetoothGatt.GATT_SUCCESS)
            runCurrent()
        }

        assertEquals(3, msg2Chunks.size)
        assertEquals(msg2, msg2Chunks.joinToString(""))
        dispatcher.close()
    }

    @Test
    fun v1FramedProtocolRetriesOnLostAckAndReceiverDeduplicatesWithoutDuplicateText() = runTest {
        val transport = FakeBleTransport(maxPayloadByDevice = mutableMapOf(deviceAddr to 24))
        val records = mutableListOf<BleTransmissionRecord>()
        val receiver = BleMessageReceiverReassembler()
        val deliveredTexts = mutableListOf<String>()

        val dispatcher = BleNotificationDispatcher(
            scope = backgroundScope,
            transport = transport,
            verboseLoggingProvider = { false },
            onStateChanged = {},
            onPacketTransmitted = {},
            onPacketFailed = {},
            onTransactionUpdated = { records.add(it) },
            onDesynchronized = { _, _ -> },
            onLog = { _, _, _, _ -> },
            ackTimeoutMs = 300L,
            packetSpacingMs = 0L
        )
        dispatcher.onDeviceConnected(deviceAddr)

        val msgId = dispatcher.nextMessageId()
        val text = "繁體中文測試！"
        dispatcher.enqueue(
            deviceAddress = deviceAddr,
            characteristicUuid = txUuid,
            confirm = false,
            channelLabel = "UTF8-v1",
            payloadSource = BlePayloadSource.Utf8Text(
                text = text,
                protocolVersion = BleProtocolVersion.V1_FRAMED_ACK,
                messageId = msgId
            ),
            maxAckRetries = 2
        )

        // Attempt 1: deliver all chunks to receiver, receiver delivers text ONCE,
        // but we simulate the ACK packet getting LOST in transit!
        var processed = 0
        runCurrent()
        while (processed < transport.sentCalls.size) {
            val call = transport.sentCalls[processed++]
            val pkt = BleFramedProtocolCodec.decode(call.payload) as BleFramedPacket.DataChunk
            val res = receiver.onDataChunk(pkt)
            if (res is ReceiverProcessResult.Delivered) {
                deliveredTexts.add(res.text)
            }
            dispatcher.onNotificationSent(deviceAddr, BluetoothGatt.GATT_SUCCESS)
            runCurrent()
        }
        assertEquals(listOf(text), deliveredTexts)
        assertEquals(BleDeliveryStatus.TRANSMITTED, records.last().status)

        // Advance past ACK timeout -> dispatcher retries with SAME messageId
        advanceTimeBy(350L)
        runCurrent()

        var duplicateSuppressedCount = 0
        while (processed < transport.sentCalls.size) {
            val call = transport.sentCalls[processed++]
            val pkt = BleFramedProtocolCodec.decode(call.payload) as BleFramedPacket.DataChunk
            assertEquals(msgId, pkt.messageId)
            val res = receiver.onDataChunk(pkt)
            when (res) {
                is ReceiverProcessResult.Delivered -> deliveredTexts.add(res.text)
                is ReceiverProcessResult.DuplicateSuppressed -> {
                    duplicateSuppressedCount++
                    // This time the re-sent ACK reaches Yohaku!
                    val ack = BleFramedProtocolCodec.decode(res.ackPacket) as BleFramedPacket.Ack
                    dispatcher.onAppLayerAck(deviceAddr, ack.messageId)
                }
                else -> Unit
            }
            dispatcher.onNotificationSent(deviceAddr, BluetoothGatt.GATT_SUCCESS)
            runCurrent()
        }
        advanceUntilIdle()

        // Receiver emitted text EXACTLY ONCE despite retry, and sender reached ACKNOWLEDGED!
        assertEquals(listOf(text), deliveredTexts)
        assertTrue(duplicateSuppressedCount >= 1)
        assertEquals(BleDeliveryStatus.ACKNOWLEDGED, records.last().status)
        dispatcher.close()
    }
}
