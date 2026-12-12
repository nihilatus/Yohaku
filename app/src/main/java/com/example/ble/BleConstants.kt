package com.example.ble

import java.util.UUID

/**
 * Standard Bluetooth SIG UUIDs and KoboDeck custom UTF-8 service defaults.
 */
object BleConstants {

    private fun sigUuid(shortHex: String): UUID =
        UUID.fromString("0000$shortHex-0000-1000-8000-00805F9B34FB")

    // (A) Standard Compatible Services for Linux / Kobo discovery & pairing
    val SERVICE_DEVICE_INFO: UUID = sigUuid("180A")
    val CHAR_MANUFACTURER_NAME: UUID = sigUuid("2A29")
    val CHAR_MODEL_NUMBER: UUID = sigUuid("2A24")
    val CHAR_PNP_ID: UUID = sigUuid("2A50")

    val SERVICE_BATTERY: UUID = sigUuid("180F")
    val CHAR_BATTERY_LEVEL: UUID = sigUuid("2A19")

    val SERVICE_HID: UUID = sigUuid("1812")
    val CHAR_HID_INFO: UUID = sigUuid("2A4A")
    val CHAR_REPORT_MAP: UUID = sigUuid("2A4B")
    val CHAR_HID_CONTROL_POINT: UUID = sigUuid("2A4C")
    val CHAR_HID_REPORT: UUID = sigUuid("2A4D")
    val CHAR_PROTOCOL_MODE: UUID = sigUuid("2A4E")

    // Standard Descriptors
    val DESC_CCCD: UUID = sigUuid("2902")
    val DESC_REPORT_REFERENCE: UUID = sigUuid("2908")

    // (B) Default Custom KoboDeck UTF-8 Transfer Service (NUS-compatible, user-configurable)
    const val DEFAULT_DEVICE_NAME: String = "Yohaku"
    const val DEFAULT_KOBO_SERVICE_UUID: String = "6E400001-B5A3-F393-E0A9-E50E24DCCA9E"
    const val DEFAULT_KOBO_RX_UUID: String = "6E400002-B5A3-F393-E0A9-E50E24DCCA9E"
    const val DEFAULT_KOBO_TX_UUID: String = "6E400003-B5A3-F393-E0A9-E50E24DCCA9E"

    // Static characteristic payloads
    val MANUFACTURER_NAME_BYTES: ByteArray = "Yohaku".toByteArray(Charsets.UTF_8)
    val MODEL_NUMBER_BYTES: ByteArray = "KoboDeck-Pad-1".toByteArray(Charsets.UTF_8)

    /**
     * PnP ID (0x2A50): Vendor ID Source = USB-IF (0x02), VID = 0x1D6B (Linux Foundation generic),
     * PID = 0x0104, Product Version = 0x0100.
     */
    val PNP_ID_BYTES: ByteArray = byteArrayOf(
        0x02,
        0x6B, 0x1D,
        0x04, 0x01,
        0x00, 0x01
    )

    /** Fixed 100% battery level (0x64). */
    val BATTERY_LEVEL_FULL: ByteArray = byteArrayOf(0x64)

    /**
     * HID Information (0x2A4A):
     * bcdHID = 0x0111 (HID v1.11, little-endian: 0x11, 0x01)
     * bCountryCode = 0x00 (not localized)
     * Flags = 0x02 (NormallyConnectable = true, RemoteWake = false)
     */
    val HID_INFO_BYTES: ByteArray = byteArrayOf(0x11, 0x01, 0x00, 0x02)

    /** Protocol Mode: Report Protocol (0x01). */
    val PROTOCOL_MODE_REPORT: ByteArray = byteArrayOf(0x01)

    /** Report Reference (0x2908): Report ID = 0x00 (none), Report Type = 0x01 (Input). */
    val REPORT_REFERENCE_INPUT: ByteArray = byteArrayOf(0x00, 0x01)

    /** Empty 8-byte HID keyboard release report: [modifier, reserved, key1..key6]. */
    val EMPTY_KEYBOARD_REPORT: ByteArray = ByteArray(8)

    /**
     * Standard 8-byte Keyboard HID Report Descriptor (45 bytes, no Report ID).
     * Report structure: [modifier(1), reserved(1), key1..key6(6)].
     *
     * Note: At default BLE MTU=23, Linux BlueZ reads this across multiple ATT Read Blob
     * requests with increasing `offset` values.
     */
    val KEYBOARD_REPORT_MAP: ByteArray = byteArrayOf(
        0x05.toByte(), 0x01.toByte(), // Usage Page (Generic Desktop Ctrls)
        0x09.toByte(), 0x06.toByte(), // Usage (Keyboard)
        0xA1.toByte(), 0x01.toByte(), // Collection (Application)
        0x05.toByte(), 0x07.toByte(), //   Usage Page (Kbrd/Keypad)
        0x19.toByte(), 0xE0.toByte(), //   Usage Minimum (0xE0 - Left Control)
        0x29.toByte(), 0xE7.toByte(), //   Usage Maximum (0xE7 - Right GUI)
        0x15.toByte(), 0x00.toByte(), //   Logical Minimum (0)
        0x25.toByte(), 0x01.toByte(), //   Logical Maximum (1)
        0x75.toByte(), 0x01.toByte(), //   Report Size (1)
        0x95.toByte(), 0x08.toByte(), //   Report Count (8)
        0x81.toByte(), 0x02.toByte(), //   Input (Data,Var,Abs)
        0x95.toByte(), 0x01.toByte(), //   Report Count (1)
        0x75.toByte(), 0x08.toByte(), //   Report Size (8)
        0x81.toByte(), 0x01.toByte(), //   Input (Const,Array,Abs) - Reserved
        0x95.toByte(), 0x06.toByte(), //   Report Count (6)
        0x75.toByte(), 0x08.toByte(), //   Report Size (8)
        0x15.toByte(), 0x00.toByte(), //   Logical Minimum (0)
        0x25.toByte(), 0x65.toByte(), //   Logical Maximum (101)
        0x05.toByte(), 0x07.toByte(), //   Usage Page (Kbrd/Keypad)
        0x19.toByte(), 0x00.toByte(), //   Usage Minimum (0x00)
        0x29.toByte(), 0x65.toByte(), //   Usage Maximum (0x65)
        0x81.toByte(), 0x00.toByte(), //   Input (Data,Array,Abs)
        0xC0.toByte()                 // End Collection
    )

    const val DEFAULT_BLE_MTU: Int = 23
    const val ATT_HEADER_OVERHEAD: Int = 3

    fun isValidUuid(raw: String): Boolean {
        return try {
            UUID.fromString(raw.trim())
            true
        } catch (_: IllegalArgumentException) {
            false
        }
    }

    fun parseUuidOrDefault(raw: String, fallback: String): UUID {
        return try {
            UUID.fromString(raw.trim())
        } catch (_: IllegalArgumentException) {
            UUID.fromString(fallback)
        }
    }
}
