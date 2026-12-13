package com.example.ble

/**
 * Privacy utilities for sanitizing BLE logs and masking device identifiers.
 */
object BlePrivacyUtils {

    /**
     * Masks a Bluetooth MAC address (e.g. `AA:BB:CC:DD:EE:FF` -> `AA:BB:••:••:EE:FF`)
     * so logs and UI do not unnecessarily expose full hardware identifiers.
     */
    fun maskMacAddress(address: String): String {
        val trimmed = address.trim()
        if (trimmed.isEmpty()) return "••:••"
        val parts = trimmed.split(":")
        if (parts.size == 6) {
            return "${parts[0]}:${parts[1]}:••:••:${parts[4]}:${parts[5]}"
        }
        return if (trimmed.length <= 4) {
            "••••"
        } else {
            "${trimmed.take(2)}••${trimmed.takeLast(2)}"
        }
    }

    /**
     * Formats diagnostic log summary and hex payload according to [verbosePayloadLogging].
     * When disabled (default), user text and raw packet hex are never recorded.
     */
    fun formatPayloadLog(
        metadataSummary: String,
        verboseSummary: String,
        rawBytes: ByteArray?,
        verbosePayloadLogging: Boolean,
        maxHexBytes: Int = 32
    ): Pair<String, String> {
        if (!verbosePayloadLogging) {
            return metadataSummary to ""
        }
        val hex = if (rawBytes != null) {
            HidProtocolUtils.bytesToHex(rawBytes, maxBytes = maxHexBytes)
        } else {
            ""
        }
        return verboseSummary to hex
    }
}
