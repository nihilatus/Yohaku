package com.example.ble

import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothGattService
import java.util.UUID

internal data class BuiltGattServices(
    val orderedServices: List<Pair<String, BluetoothGattService>>,
    val hidReportChar: BluetoothGattCharacteristic,
    val batteryLevelChar: BluetoothGattCharacteristic,
    val customTxChar: BluetoothGattCharacteristic
)

/**
 * Builds the 4 primary BLE GATT services exposed to Kobo / Linux hosts and formats UUID labels
 * for diagnostic logging.
 *
 * Security hardening:
 * - Momoji TX characteristic exposes ONLY `PROPERTY_NOTIFY` (no `PROPERTY_READ` / `PERMISSION_READ`),
 *   preventing unauthorized clients from polling previously transmitted handwriting text.
 * - Optional encrypted link permissions (`requireEncryptedUtf8Link`) can be enabled on the
 *   Momoji RX characteristic and TX CCCD while defaulting to standard permissions for broad
 *   Kobo/BlueZ compatibility.
 */
internal object BleGattServiceFactory {

    fun buildAll(
        customServiceUuid: UUID,
        customTxUuid: UUID,
        customRxUuid: UUID,
        requireEncryptedUtf8Link: Boolean = false
    ): BuiltGattServices {
        val deviceInfoService = buildDeviceInfoService()
        val (batteryService, batteryChar) = buildBatteryService()
        val (hidService, hidReportChar) = buildHidService()
        val (customService, customTxChar) = buildCustomUtf8Service(
            customServiceUuid = customServiceUuid,
            customTxUuid = customTxUuid,
            customRxUuid = customRxUuid,
            requireEncryptedLink = requireEncryptedUtf8Link
        )

        return BuiltGattServices(
            orderedServices = listOf(
                "Device Info (0x180A)" to deviceInfoService,
                "Battery (0x180F)" to batteryService,
                "HID over GATT (0x1812)" to hidService,
                "Momoji UTF-8" to customService
            ),
            hidReportChar = hidReportChar,
            batteryLevelChar = batteryChar,
            customTxChar = customTxChar
        )
    }

    fun serviceLabel(uuid: UUID, customServiceUuid: UUID): String = when (uuid) {
        BleConstants.SERVICE_DEVICE_INFO -> "Device Info (0x180A)"
        BleConstants.SERVICE_BATTERY -> "Battery (0x180F)"
        BleConstants.SERVICE_HID -> "HID over GATT (0x1812)"
        customServiceUuid -> "Momoji UTF-8"
        else -> uuid.toString().take(8)
    }

    fun characteristicLabel(uuid: UUID?, customTxUuid: UUID, customRxUuid: UUID): String = when (uuid) {
        BleConstants.CHAR_MANUFACTURER_NAME -> "Manufacturer (0x2A29)"
        BleConstants.CHAR_MODEL_NUMBER -> "Model (0x2A24)"
        BleConstants.CHAR_PNP_ID -> "PnP ID (0x2A50)"
        BleConstants.CHAR_BATTERY_LEVEL -> "Battery (0x2A19)"
        BleConstants.CHAR_HID_INFO -> "HID Info (0x2A4A)"
        BleConstants.CHAR_REPORT_MAP -> "Report Map (0x2A4B)"
        BleConstants.CHAR_HID_CONTROL_POINT -> "HID Ctrl (0x2A4C)"
        BleConstants.CHAR_HID_REPORT -> "HID Report (0x2A4D)"
        BleConstants.CHAR_PROTOCOL_MODE -> "Protocol Mode (0x2A4E)"
        customTxUuid -> "Momoji TX"
        customRxUuid -> "Momoji RX"
        null -> "Unknown"
        else -> uuid.toString().take(8)
    }

    fun descriptorLabel(uuid: UUID): String = when (uuid) {
        BleConstants.DESC_CCCD -> "CCCD (0x2902)"
        BleConstants.DESC_REPORT_REFERENCE -> "Report Ref (0x2908)"
        else -> uuid.toString().take(8)
    }

    private fun buildDeviceInfoService(): BluetoothGattService {
        val service = BluetoothGattService(
            BleConstants.SERVICE_DEVICE_INFO,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )
        listOf(
            BleConstants.CHAR_MANUFACTURER_NAME,
            BleConstants.CHAR_MODEL_NUMBER,
            BleConstants.CHAR_PNP_ID
        ).forEach { charUuid ->
            service.addCharacteristic(
                BluetoothGattCharacteristic(
                    charUuid,
                    BluetoothGattCharacteristic.PROPERTY_READ,
                    BluetoothGattCharacteristic.PERMISSION_READ
                )
            )
        }
        return service
    }

    private fun buildBatteryService(): Pair<BluetoothGattService, BluetoothGattCharacteristic> {
        val service = BluetoothGattService(
            BleConstants.SERVICE_BATTERY,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )
        val battery = BluetoothGattCharacteristic(
            BleConstants.CHAR_BATTERY_LEVEL,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        ).apply {
            addDescriptor(createCccdDescriptor(encrypted = false))
        }
        service.addCharacteristic(battery)
        return service to battery
    }

    private fun buildHidService(): Pair<BluetoothGattService, BluetoothGattCharacteristic> {
        val service = BluetoothGattService(
            BleConstants.SERVICE_HID,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )
        val hidInfo = BluetoothGattCharacteristic(
            BleConstants.CHAR_HID_INFO,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ
        )
        val reportMap = BluetoothGattCharacteristic(
            BleConstants.CHAR_REPORT_MAP,
            BluetoothGattCharacteristic.PROPERTY_READ,
            BluetoothGattCharacteristic.PERMISSION_READ
        )
        val controlPoint = BluetoothGattCharacteristic(
            BleConstants.CHAR_HID_CONTROL_POINT,
            BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        val protocolModeChar = BluetoothGattCharacteristic(
            BleConstants.CHAR_PROTOCOL_MODE,
            BluetoothGattCharacteristic.PROPERTY_READ or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            BluetoothGattCharacteristic.PERMISSION_READ or BluetoothGattCharacteristic.PERMISSION_WRITE
        )
        val report = BluetoothGattCharacteristic(
            BleConstants.CHAR_HID_REPORT,
            BluetoothGattCharacteristic.PROPERTY_READ or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            BluetoothGattCharacteristic.PERMISSION_READ
        ).apply {
            addDescriptor(createCccdDescriptor(encrypted = false))
            addDescriptor(
                BluetoothGattDescriptor(
                    BleConstants.DESC_REPORT_REFERENCE,
                    BluetoothGattDescriptor.PERMISSION_READ
                )
            )
        }

        service.addCharacteristic(hidInfo)
        service.addCharacteristic(reportMap)
        service.addCharacteristic(controlPoint)
        service.addCharacteristic(protocolModeChar)
        service.addCharacteristic(report)
        return service to report
    }

    private fun buildCustomUtf8Service(
        customServiceUuid: UUID,
        customTxUuid: UUID,
        customRxUuid: UUID,
        requireEncryptedLink: Boolean
    ): Pair<BluetoothGattService, BluetoothGattCharacteristic> {
        val service = BluetoothGattService(
            customServiceUuid,
            BluetoothGattService.SERVICE_TYPE_PRIMARY
        )
        // Notify-only: intentionally no PROPERTY_READ or PERMISSION_READ so unauthorized peers
        // cannot read cached text over GATT.
        val txChar = BluetoothGattCharacteristic(
            customTxUuid,
            BluetoothGattCharacteristic.PROPERTY_NOTIFY,
            0
        ).apply {
            addDescriptor(createCccdDescriptor(encrypted = requireEncryptedLink))
        }
        val rxPermissions = if (requireEncryptedLink) {
            BluetoothGattCharacteristic.PERMISSION_WRITE_ENCRYPTED
        } else {
            BluetoothGattCharacteristic.PERMISSION_WRITE
        }
        val rxChar = BluetoothGattCharacteristic(
            customRxUuid,
            BluetoothGattCharacteristic.PROPERTY_WRITE or
                BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE,
            rxPermissions
        )
        service.addCharacteristic(txChar)
        service.addCharacteristic(rxChar)
        return service to txChar
    }

    private fun createCccdDescriptor(encrypted: Boolean): BluetoothGattDescriptor {
        val permissions = if (encrypted) {
            BluetoothGattDescriptor.PERMISSION_READ_ENCRYPTED or
                BluetoothGattDescriptor.PERMISSION_WRITE_ENCRYPTED
        } else {
            BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
        }
        return BluetoothGattDescriptor(BleConstants.DESC_CCCD, permissions)
    }
}
