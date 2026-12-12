package com.example.ble

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HidProtocolUtilsTest {

    @Test
    fun hidInfoAndBatteryMatchSpec() {
        assertArrayEquals(
            byteArrayOf(0x11, 0x01, 0x00, 0x02),
            BleConstants.HID_INFO_BYTES
        )
        assertArrayEquals(
            byteArrayOf(0x64),
            BleConstants.BATTERY_LEVEL_FULL
        )
        assertEquals(8, BleConstants.EMPTY_KEYBOARD_REPORT.size)
    }

    @Test
    fun reportMapOffsetSlicingHandlesChunkedLinuxReads() {
        val map = BleConstants.KEYBOARD_REPORT_MAP
        assertTrue("Report Map should exceed default 20-byte ATT MTU payload", map.size > 22)

        val firstRead = HidProtocolUtils.sliceForOffset(map, 0)
        assertNotNull(firstRead)
        assertArrayEquals(map, firstRead)

        val secondRead = HidProtocolUtils.sliceForOffset(map, 22)
        assertNotNull(secondRead)
        assertArrayEquals(map.copyOfRange(22, map.size), secondRead)

        val exactEnd = HidProtocolUtils.sliceForOffset(map, map.size)
        assertNotNull(exactEnd)
        assertEquals(0, exactEnd!!.size)

        assertNull(HidProtocolUtils.sliceForOffset(map, -1))
        assertNull(HidProtocolUtils.sliceForOffset(map, map.size + 1))
    }

    @Test
    fun utf8ChunkerPreservesMultiByteTraditionalChineseAndJapanese() {
        val sample = "繁體中文手寫測試、日本語入力テスト！Hello KoboDeck."
        val chunks = HidProtocolUtils.chunkUtf8ByCodePoints(sample, maxChunkBytes = 20)

        assertTrue(chunks.size >= 3)
        chunks.forEach { chunk ->
            assertTrue("Chunk ${chunk.size}B exceeded 20B MTU limit", chunk.size <= 20)
        }

        val reconstructed = chunks.joinToString(separator = "") { String(it, Charsets.UTF_8) }
        assertEquals(sample, reconstructed)
    }

    @Test
    fun hidKeyboardReportMatchesStandard8ByteLayout() {
        val (shiftMod, keyA) = HidProtocolUtils.asciiToHidKey('A')!!
        val report = HidProtocolUtils.buildKeyboardReport(shiftMod, keyA)
        assertArrayEquals(
            byteArrayOf(0x02, 0x00, 0x04, 0x00, 0x00, 0x00, 0x00, 0x00),
            report
        )

        val enterReport = HidProtocolUtils.buildKeyboardReport(keyCode = ControlKey.ENTER.hidUsageId)
        assertArrayEquals(
            byteArrayOf(0x00, 0x00, 0x28, 0x00, 0x00, 0x00, 0x00, 0x00),
            enterReport
        )
    }

    @Test
    fun uuidValidationAcceptsStandardAndRejectsMalformed() {
        assertTrue(BleConstants.isValidUuid(BleConstants.DEFAULT_KOBO_SERVICE_UUID))
        assertTrue(BleConstants.isValidUuid(BleConstants.DEFAULT_KOBO_TX_UUID))
        assertFalse(BleConstants.isValidUuid("not-a-uuid"))
        assertFalse(BleConstants.isValidUuid(""))
    }
}
