package com.example.ble

/**
 * Navigation and editing control keys transmitted over both HID Keyboard Reports and UTF-8 channel.
 */
enum class ControlKey(
    val label: String,
    val hidUsageId: Byte,
    val utf8Sequence: String
) {
    BACKSPACE("退格", 0x2A.toByte(), "\u0008"),
    SPACE("空白", 0x2C.toByte(), " "),
    ENTER("換行", 0x28.toByte(), "\n"),
    ARROW_UP("上", 0x52.toByte(), "\u001B[A"),
    ARROW_DOWN("下", 0x51.toByte(), "\u001B[B"),
    ARROW_LEFT("左", 0x50.toByte(), "\u001B[D"),
    ARROW_RIGHT("右", 0x4F.toByte(), "\u001B[C")
}

/**
 * Maps ASCII characters and control keys into standard 8-byte USB HID Keyboard reports
 * and slices BLE payloads safely for offset reads and UTF-8 MTU chunking.
 */
object HidProtocolUtils {

    private const val MOD_LEFT_SHIFT: Byte = 0x02

    fun buildKeyboardReport(modifier: Byte = 0x00, keyCode: Byte): ByteArray {
        return byteArrayOf(modifier, 0x00, keyCode, 0x00, 0x00, 0x00, 0x00, 0x00)
    }

    /**
     * Converts a printable ASCII character into a (modifier, HID usage ID) pair, or null
     * if the character is non-ASCII (e.g. CJK) and must travel over the custom UTF-8 service.
     */
    fun asciiToHidKey(ch: Char): Pair<Byte, Byte>? {
        return when (ch) {
            in 'a'..'z' -> 0x00.toByte() to (0x04 + (ch - 'a')).toByte()
            in 'A'..'Z' -> MOD_LEFT_SHIFT to (0x04 + (ch - 'A')).toByte()
            in '1'..'9' -> 0x00.toByte() to (0x1E + (ch - '1')).toByte()
            '0' -> 0x00.toByte() to 0x27.toByte()
            '\n' -> 0x00.toByte() to 0x28.toByte()
            '\t' -> 0x00.toByte() to 0x2B.toByte()
            ' ' -> 0x00.toByte() to 0x2C.toByte()
            '-' -> 0x00.toByte() to 0x2D.toByte()
            '_' -> MOD_LEFT_SHIFT to 0x2D.toByte()
            '=' -> 0x00.toByte() to 0x2E.toByte()
            '+' -> MOD_LEFT_SHIFT to 0x2E.toByte()
            '[' -> 0x00.toByte() to 0x2F.toByte()
            '{' -> MOD_LEFT_SHIFT to 0x2F.toByte()
            ']' -> 0x00.toByte() to 0x30.toByte()
            '}' -> MOD_LEFT_SHIFT to 0x30.toByte()
            '\\' -> 0x00.toByte() to 0x31.toByte()
            '|' -> MOD_LEFT_SHIFT to 0x31.toByte()
            ';' -> 0x00.toByte() to 0x33.toByte()
            ':' -> MOD_LEFT_SHIFT to 0x33.toByte()
            '\'' -> 0x00.toByte() to 0x34.toByte()
            '"' -> MOD_LEFT_SHIFT to 0x34.toByte()
            '`' -> 0x00.toByte() to 0x35.toByte()
            '~' -> MOD_LEFT_SHIFT to 0x35.toByte()
            ',' -> 0x00.toByte() to 0x36.toByte()
            '<' -> MOD_LEFT_SHIFT to 0x36.toByte()
            '.' -> 0x00.toByte() to 0x37.toByte()
            '>' -> MOD_LEFT_SHIFT to 0x37.toByte()
            '/' -> 0x00.toByte() to 0x38.toByte()
            '?' -> MOD_LEFT_SHIFT to 0x38.toByte()
            '!' -> MOD_LEFT_SHIFT to 0x1E.toByte()
            '@' -> MOD_LEFT_SHIFT to 0x1F.toByte()
            '#' -> MOD_LEFT_SHIFT to 0x20.toByte()
            '$' -> MOD_LEFT_SHIFT to 0x21.toByte()
            '%' -> MOD_LEFT_SHIFT to 0x22.toByte()
            '^' -> MOD_LEFT_SHIFT to 0x23.toByte()
            '&' -> MOD_LEFT_SHIFT to 0x24.toByte()
            '*' -> MOD_LEFT_SHIFT to 0x25.toByte()
            '(' -> MOD_LEFT_SHIFT to 0x26.toByte()
            ')' -> MOD_LEFT_SHIFT to 0x27.toByte()
            else -> null
        }
    }

    /**
     * Handles ATT Read / Read Blob offset slicing for Report Map (0x2A4B) and other characteristics.
     * Returns null when `offset` is out of range (caller responds with GATT_INVALID_OFFSET).
     */
    fun sliceForOffset(data: ByteArray, offset: Int): ByteArray? {
        if (offset < 0 || offset > data.size) return null
        if (offset == data.size) return ByteArray(0)
        return data.copyOfRange(offset, data.size)
    }

    /**
     * Splits a UTF-8 string into BLE notification chunks respecting [maxChunkBytes] (typically MTU - 3)
     * without ever splitting a multi-byte Unicode character across packet boundaries.
     */
    fun chunkUtf8ByCodePoints(text: String, maxChunkBytes: Int): List<ByteArray> {
        if (text.isEmpty()) return emptyList()
        val safeLimit = maxChunkBytes.coerceAtLeast(4)
        val chunks = mutableListOf<ByteArray>()
        val current = StringBuilder()
        var currentByteSize = 0

        var index = 0
        while (index < text.length) {
            val codePoint = text.codePointAt(index)
            val charCount = Character.charCount(codePoint)
            val segment = text.substring(index, index + charCount)
            val segmentBytes = segment.toByteArray(Charsets.UTF_8)

            if (currentByteSize + segmentBytes.size > safeLimit && currentByteSize > 0) {
                chunks.add(current.toString().toByteArray(Charsets.UTF_8))
                current.setLength(0)
                currentByteSize = 0
            }

            current.append(segment)
            currentByteSize += segmentBytes.size
            index += charCount
        }

        if (current.isNotEmpty()) {
            chunks.add(current.toString().toByteArray(Charsets.UTF_8))
        }
        return chunks
    }

    fun bytesToHex(bytes: ByteArray, maxBytes: Int = 32): String {
        if (bytes.isEmpty()) return "(empty)"
        val slice = if (bytes.size > maxBytes) bytes.copyOf(maxBytes) else bytes
        val hex = slice.joinToString(" ") { b -> "%02X".format(b) }
        return if (bytes.size > maxBytes) "$hex … (+${bytes.size - maxBytes}B)" else hex
    }
}
