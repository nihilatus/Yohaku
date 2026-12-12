package com.example.ble

/**
 * User-configurable BLE GATT Server settings.
 */
data class BleServerConfig(
    val deviceName: String = BleConstants.DEFAULT_DEVICE_NAME,
    val customServiceUuid: String = BleConstants.DEFAULT_KOBO_SERVICE_UUID,
    val customTxUuid: String = BleConstants.DEFAULT_KOBO_TX_UUID,
    val customRxUuid: String = BleConstants.DEFAULT_KOBO_RX_UUID,
    val mirrorAsciiOverHid: Boolean = true
)

sealed interface AdvertisingState {
    data object Idle : AdvertisingState
    data object Starting : AdvertisingState
    data class Advertising(val includeCustomUuidInScanResponse: Boolean) : AdvertisingState
    data class Error(val message: String) : AdvertisingState
}

data class ConnectedBleClient(
    val address: String,
    val name: String,
    val mtu: Int = BleConstants.DEFAULT_BLE_MTU,
    val hidSubscribed: Boolean = false,
    val utf8Subscribed: Boolean = false,
    val batterySubscribed: Boolean = false,
    val connectedAtMs: Long = System.currentTimeMillis()
) {
    val maxPayloadBytes: Int
        get() = (mtu - BleConstants.ATT_HEADER_OVERHEAD).coerceAtLeast(20)
}

enum class BleLogDirection {
    TX,
    RX,
    SYS,
    ERR
}

data class BleLogEntry(
    val id: Long,
    val timestampMs: Long,
    val direction: BleLogDirection,
    val source: String,
    val summary: String,
    val hexPayload: String = ""
)

data class BleServerState(
    val bluetoothSupported: Boolean = true,
    val bluetoothEnabled: Boolean = false,
    val advertisingSupported: Boolean = true,
    val hasPermissions: Boolean = false,
    val advertisingState: AdvertisingState = AdvertisingState.Idle,
    val servicesRegistered: List<String> = emptyList(),
    val connectedClients: List<ConnectedBleClient> = emptyList(),
    val activeConfig: BleServerConfig = BleServerConfig(),
    val totalPacketsSent: Long = 0L,
    val totalBytesSent: Long = 0L
) {
    val isRunning: Boolean
        get() = advertisingState is AdvertisingState.Advertising ||
            advertisingState is AdvertisingState.Starting ||
            connectedClients.isNotEmpty()
}
