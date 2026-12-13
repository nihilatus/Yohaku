package com.example.ble

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Wire protocol version negotiated between Yohaku (sender) and Momoji (receiver).
 *
 * By default Yohaku always starts in [LEGACY_RAW_UTF8] so existing Momoji builds remain
 * 100% compatible without breaking raw UTF-8 reception.
 *
 * [V1_FRAMED_ACK] is only activated after explicit capability negotiation on the RX channel.
 */
enum class BleProtocolVersion {
    LEGACY_RAW_UTF8,
    V1_FRAMED_ACK
}

/**
 * Versioned application-layer frame types for [BleProtocolVersion.V1_FRAMED_ACK].
 */
enum class BleFrameType(val code: Byte) {
    DATA(0x01),
    ACK(0x02),
    NACK(0x03),
    CAPABILITY(0x04);

    companion object {
        fun fromCode(code: Byte): BleFrameType? = entries.firstOrNull { it.code == code }
    }
}

sealed interface BleFramedPacket {
    data class DataChunk(
        val version: Byte = PROTOCOL_VERSION_1,
        val messageId: Int,
        val chunkIndex: Int,
        val totalChunks: Int,
        val payload: ByteArray
    ) : BleFramedPacket

    data class Ack(
        val version: Byte = PROTOCOL_VERSION_1,
        val messageId: Int,
        val chunkIndex: Int
    ) : BleFramedPacket

    data class Nack(
        val version: Byte = PROTOCOL_VERSION_1,
        val messageId: Int,
        val chunkIndex: Int,
        val reasonCode: Byte
    ) : BleFramedPacket

    data class Capability(
        val version: Byte = PROTOCOL_VERSION_1,
        val flags: Byte
    ) : BleFramedPacket

    companion object {
        const val MAGIC_0: Byte = 0x59 // 'Y'
        const val MAGIC_1: Byte = 0x48 // 'H'
        const val PROTOCOL_VERSION_1: Byte = 0x01
        const val DATA_HEADER_BYTES: Int = 12 // magic(2) + ver(1) + type(1) + msgId(4) + idx(2) + total(2)
        const val ACK_PACKET_BYTES: Int = 10  // magic(2) + ver(1) + type(1) + msgId(4) + idx(2)
        const val NACK_PACKET_BYTES: Int = 11 // magic(2) + ver(1) + type(1) + msgId(4) + idx(2) + reason(1)
        const val CAP_PACKET_BYTES: Int = 5   // magic(2) + ver(1) + type(1) + flags(1)
        const val CAP_FLAG_ACK_V1: Byte = 0x01
    }
}

/**
 * Encodes and decodes Yohaku/Momoji v1 framed application-layer packets.
 *
 * Packet header format (Big-Endian):
 * - `[0..1]` Magic bytes: `0x59, 0x48` ("YH")
 * - `[2]`    Protocol version (`0x01`)
 * - `[3]`    Frame type (`0x01=DATA, 0x02=ACK, 0x03=NACK, 0x04=CAPABILITY`)
 * - DATA:    `[4..7] messageId (uint32)`, `[8..9] chunkIndex (uint16)`, `[10..11] totalChunks (uint16)`, `[12..N] UTF-8 payload`
 * - ACK:     `[4..7] messageId (uint32)`, `[8..9] chunkIndex (uint16)` (`0xFFFF` = entire message ACKed)
 * - NACK:    `[4..7] messageId (uint32)`, `[8..9] chunkIndex (uint16)`, `[10] reasonCode`
 * - CAP:     `[4] capability flags`
 */
object BleFramedProtocolCodec {

    const val FULL_MESSAGE_CHUNK_INDEX: Int = 0xFFFF

    fun encodeDataChunks(
        messageId: Int,
        text: String,
        maxPacketBytes: Int
    ): List<ByteArray> {
        val maxPayloadPerChunk = (maxPacketBytes - BleFramedPacket.DATA_HEADER_BYTES).coerceAtLeast(4)
        val rawChunks = HidProtocolUtils.chunkUtf8ByCodePoints(text, maxPayloadPerChunk)
        if (rawChunks.isEmpty()) return emptyList()
        val total = rawChunks.size
        return rawChunks.mapIndexed { idx, chunk ->
            encode(
                BleFramedPacket.DataChunk(
                    messageId = messageId,
                    chunkIndex = idx,
                    totalChunks = total,
                    payload = chunk
                )
            )
        }
    }

    fun encode(packet: BleFramedPacket): ByteArray {
        return when (packet) {
            is BleFramedPacket.DataChunk -> {
                val buf = ByteBuffer.allocate(BleFramedPacket.DATA_HEADER_BYTES + packet.payload.size)
                    .order(ByteOrder.BIG_ENDIAN)
                buf.put(BleFramedPacket.MAGIC_0)
                buf.put(BleFramedPacket.MAGIC_1)
                buf.put(packet.version)
                buf.put(BleFrameType.DATA.code)
                buf.putInt(packet.messageId)
                buf.putShort(packet.chunkIndex.toShort())
                buf.putShort(packet.totalChunks.toShort())
                buf.put(packet.payload)
                buf.array()
            }

            is BleFramedPacket.Ack -> {
                val buf = ByteBuffer.allocate(BleFramedPacket.ACK_PACKET_BYTES)
                    .order(ByteOrder.BIG_ENDIAN)
                buf.put(BleFramedPacket.MAGIC_0)
                buf.put(BleFramedPacket.MAGIC_1)
                buf.put(packet.version)
                buf.put(BleFrameType.ACK.code)
                buf.putInt(packet.messageId)
                buf.putShort(packet.chunkIndex.toShort())
                buf.array()
            }

            is BleFramedPacket.Nack -> {
                val buf = ByteBuffer.allocate(BleFramedPacket.NACK_PACKET_BYTES)
                    .order(ByteOrder.BIG_ENDIAN)
                buf.put(BleFramedPacket.MAGIC_0)
                buf.put(BleFramedPacket.MAGIC_1)
                buf.put(packet.version)
                buf.put(BleFrameType.NACK.code)
                buf.putInt(packet.messageId)
                buf.putShort(packet.chunkIndex.toShort())
                buf.put(packet.reasonCode)
                buf.array()
            }

            is BleFramedPacket.Capability -> {
                byteArrayOf(
                    BleFramedPacket.MAGIC_0,
                    BleFramedPacket.MAGIC_1,
                    packet.version,
                    BleFrameType.CAPABILITY.code,
                    packet.flags
                )
            }
        }
    }

    fun decode(bytes: ByteArray): BleFramedPacket? {
        if (bytes.size < 4) return null
        if (bytes[0] != BleFramedPacket.MAGIC_0 || bytes[1] != BleFramedPacket.MAGIC_1) return null
        val version = bytes[2]
        if (version != BleFramedPacket.PROTOCOL_VERSION_1) return null
        val type = BleFrameType.fromCode(bytes[3]) ?: return null
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.BIG_ENDIAN)
        buf.position(4)

        return when (type) {
            BleFrameType.DATA -> {
                if (bytes.size < BleFramedPacket.DATA_HEADER_BYTES) return null
                val messageId = buf.int
                val chunkIndex = buf.short.toInt() and 0xFFFF
                val totalChunks = buf.short.toInt() and 0xFFFF
                if (totalChunks <= 0 || chunkIndex >= totalChunks) return null
                val payload = bytes.copyOfRange(BleFramedPacket.DATA_HEADER_BYTES, bytes.size)
                BleFramedPacket.DataChunk(
                    version = version,
                    messageId = messageId,
                    chunkIndex = chunkIndex,
                    totalChunks = totalChunks,
                    payload = payload
                )
            }

            BleFrameType.ACK -> {
                if (bytes.size < BleFramedPacket.ACK_PACKET_BYTES) return null
                val messageId = buf.int
                val chunkIndex = buf.short.toInt() and 0xFFFF
                BleFramedPacket.Ack(version = version, messageId = messageId, chunkIndex = chunkIndex)
            }

            BleFrameType.NACK -> {
                if (bytes.size < BleFramedPacket.NACK_PACKET_BYTES) return null
                val messageId = buf.int
                val chunkIndex = buf.short.toInt() and 0xFFFF
                val reason = buf.get()
                BleFramedPacket.Nack(
                    version = version,
                    messageId = messageId,
                    chunkIndex = chunkIndex,
                    reasonCode = reason
                )
            }

            BleFrameType.CAPABILITY -> {
                if (bytes.size < BleFramedPacket.CAP_PACKET_BYTES) return null
                val flags = buf.get()
                BleFramedPacket.Capability(version = version, flags = flags)
            }
        }
    }
}

sealed interface ReceiverProcessResult {
    /** Message completed for the first time; emit [text] and send [ackPacket] back to sender. */
    data class Delivered(val messageId: Int, val text: String, val ackPacket: ByteArray) : ReceiverProcessResult

    /** Chunk accepted, waiting for remaining chunks; send chunk [ackPacket]. */
    data class ChunkAccepted(val messageId: Int, val chunkIndex: Int, val ackPacket: ByteArray) : ReceiverProcessResult

    /** Duplicate message/retry detected; do NOT re-emit text, re-send [ackPacket] in case prior ACK was lost. */
    data class DuplicateSuppressed(val messageId: Int, val ackPacket: ByteArray) : ReceiverProcessResult

    /** Invalid/corrupted packet; send [nackPacket]. */
    data class Rejected(val messageId: Int, val reason: String, val nackPacket: ByteArray) : ReceiverProcessResult
}

/**
 * Reference receiver-side reassembler and Message-ID deduplicator for [BleProtocolVersion.V1_FRAMED_ACK].
 *
 * Guarantees:
 * - Out-of-order chunks are reassembled by `chunkIndex`.
 * - Retransmitted chunks or full message retries (e.g. after a lost ACK) never commit duplicate text.
 * - Completed message IDs are retained in a bounded LRU window.
 */
class BleMessageReceiverReassembler(
    private val maxCompletedHistory: Int = 128,
    private val maxInflightMessages: Int = 16
) {
    private val completedMessageIds = LinkedHashSet<Int>()
    private val pendingMessages = LinkedHashMap<Int, PendingAssembly>()

    private data class PendingAssembly(
        val totalChunks: Int,
        val chunks: MutableMap<Int, ByteArray> = mutableMapOf()
    )

    fun onDataChunk(packet: BleFramedPacket.DataChunk): ReceiverProcessResult {
        if (packet.totalChunks <= 0 || packet.chunkIndex < 0 || packet.chunkIndex >= packet.totalChunks) {
            return ReceiverProcessResult.Rejected(
                messageId = packet.messageId,
                reason = "Invalid chunk index ${packet.chunkIndex}/${packet.totalChunks}",
                nackPacket = BleFramedProtocolCodec.encode(
                    BleFramedPacket.Nack(
                        messageId = packet.messageId,
                        chunkIndex = packet.chunkIndex.coerceAtLeast(0),
                        reasonCode = 0x01
                    )
                )
            )
        }

        // Duplicate delivery of an already-completed message (e.g. previous ACK was lost)
        if (completedMessageIds.contains(packet.messageId)) {
            val fullAck = BleFramedProtocolCodec.encode(
                BleFramedPacket.Ack(
                    messageId = packet.messageId,
                    chunkIndex = BleFramedProtocolCodec.FULL_MESSAGE_CHUNK_INDEX
                )
            )
            return ReceiverProcessResult.DuplicateSuppressed(packet.messageId, fullAck)
        }

        val assembly = pendingMessages.getOrPut(packet.messageId) {
            if (pendingMessages.size >= maxInflightMessages) {
                val oldestKey = pendingMessages.keys.firstOrNull()
                if (oldestKey != null) pendingMessages.remove(oldestKey)
            }
            PendingAssembly(totalChunks = packet.totalChunks)
        }

        if (assembly.totalChunks != packet.totalChunks) {
            return ReceiverProcessResult.Rejected(
                messageId = packet.messageId,
                reason = "Conflicting totalChunks ${packet.totalChunks} vs ${assembly.totalChunks}",
                nackPacket = BleFramedProtocolCodec.encode(
                    BleFramedPacket.Nack(
                        messageId = packet.messageId,
                        chunkIndex = packet.chunkIndex,
                        reasonCode = 0x02
                    )
                )
            )
        }

        assembly.chunks[packet.chunkIndex] = packet.payload.copyOf()

        if (assembly.chunks.size == assembly.totalChunks) {
            val orderedBytes = (0 until assembly.totalChunks)
                .fold(ByteArray(0)) { acc, idx -> acc + (assembly.chunks[idx] ?: ByteArray(0)) }
            pendingMessages.remove(packet.messageId)
            rememberCompleted(packet.messageId)

            val fullAck = BleFramedProtocolCodec.encode(
                BleFramedPacket.Ack(
                    messageId = packet.messageId,
                    chunkIndex = BleFramedProtocolCodec.FULL_MESSAGE_CHUNK_INDEX
                )
            )
            return ReceiverProcessResult.Delivered(
                messageId = packet.messageId,
                text = String(orderedBytes, Charsets.UTF_8),
                ackPacket = fullAck
            )
        }

        val chunkAck = BleFramedProtocolCodec.encode(
            BleFramedPacket.Ack(
                messageId = packet.messageId,
                chunkIndex = packet.chunkIndex
            )
        )
        return ReceiverProcessResult.ChunkAccepted(
            messageId = packet.messageId,
            chunkIndex = packet.chunkIndex,
            ackPacket = chunkAck
        )
    }

    fun clear() {
        pendingMessages.clear()
        completedMessageIds.clear()
    }

    private fun rememberCompleted(messageId: Int) {
        completedMessageIds.add(messageId)
        while (completedMessageIds.size > maxCompletedHistory) {
            val oldest = completedMessageIds.firstOrNull() ?: break
            completedMessageIds.remove(oldest)
        }
    }
}
