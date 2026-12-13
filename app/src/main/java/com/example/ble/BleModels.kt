package com.example.ble

/**
 * User-configurable BLE GATT Server settings.
 */
data class BleServerConfig(
    val deviceName: String = BleConstants.DEFAULT_DEVICE_NAME,
    val customServiceUuid: String = BleConstants.DEFAULT_KOBO_SERVICE_UUID,
    val customTxUuid: String = BleConstants.DEFAULT_KOBO_TX_UUID,
    val customRxUuid: String = BleConstants.DEFAULT_KOBO_RX_UUID,
    val mirrorAsciiOverHid: Boolean = true,
    val verbosePayloadLogging: Boolean = false,
    val requireEncryptedUtf8Link: Boolean = false
)

sealed interface AdvertisingState {
    data object Idle : AdvertisingState
    data object Starting : AdvertisingState
    data class Advertising(val includeCustomUuidInScanResponse: Boolean) : AdvertisingState
    data class Error(val message: String) : AdvertisingState
}

enum class BleBondState {
    NONE,
    BONDING,
    BONDED,
    UNKNOWN
}

data class ConnectedBleClient(
    val address: String,
    val name: String,
    val mtu: Int = BleConstants.DEFAULT_BLE_MTU,
    val hidSubscribed: Boolean = false,
    val utf8Subscribed: Boolean = false,
    val batterySubscribed: Boolean = false,
    val bondState: BleBondState = BleBondState.UNKNOWN,
    val isTrusted: Boolean = false,
    val isSelectedTarget: Boolean = false,
    val sessionEpoch: Long = 1L,
    val protocolVersion: BleProtocolVersion = BleProtocolVersion.LEGACY_RAW_UTF8,
    val connectedAtMs: Long = System.currentTimeMillis()
) {
    val maxPayloadBytes: Int
        get() = (mtu - BleConstants.ATT_HEADER_OVERHEAD).coerceAtLeast(20)

    val maskedAddress: String
        get() = BlePrivacyUtils.maskMacAddress(address)
}

/**
 * Explicit delivery lifecycle for a BLE message transaction.
 *
 * - [QUEUED]: Accepted into Yohaku's bounded dispatch queue (NOT yet submitted to Android BLE stack).
 * - [TRANSMITTING]: Submitted to Android BLE stack via `notifyCharacteristicChanged`, awaiting callback.
 * - [TRANSMITTED]: Android BLE stack reported `GATT_SUCCESS` for all chunks (does NOT prove remote app receipt).
 * - [ACKNOWLEDGED]: Remote Momoji explicitly confirmed receipt via application-layer ACK (v1 protocol).
 * - [FAILED]: Rejected, stack failure, callback timeout, disconnect mid-transfer, or desynchronized link.
 */
enum class BleDeliveryStatus {
    QUEUED,
    TRANSMITTING,
    TRANSMITTED,
    ACKNOWLEDGED,
    FAILED
}

enum class BleRejectReason {
    QUEUE_FULL,
    DISPATCHER_CLOSED,
    LINK_DESYNCHRONIZED,
    NO_CONNECTED_CLIENT,
    CLIENT_NOT_AUTHORIZED,
    CLIENT_NOT_SUBSCRIBED,
    EMPTY_PAYLOAD,
    SERVER_NOT_READY,
    NO_PERMISSION
}

sealed interface BleEnqueueResult {
    data class Enqueued(
        val transactionId: Long,
        val targetAddress: String,
        val estimatedChunks: Int
    ) : BleEnqueueResult

    data class Rejected(
        val reason: BleRejectReason,
        val message: String
    ) : BleEnqueueResult
}

sealed interface BleDispatcherState {
    data object Idle : BleDispatcherState
    data class Sending(val transactionId: Long) : BleDispatcherState
    data class AwaitingCallback(
        val transactionId: Long,
        val chunkIndex: Int,
        val totalChunks: Int
    ) : BleDispatcherState

    data class Failed(val reason: String) : BleDispatcherState
    data class Desynchronized(
        val deviceAddress: String,
        val reason: String
    ) : BleDispatcherState

    data class Recovering(val reason: String) : BleDispatcherState
}

data class BleTransmissionRecord(
    val id: Long,
    val maskedDeviceAddress: String,
    val channelLabel: String,
    val byteCount: Int,
    val chunkCount: Int,
    val status: BleDeliveryStatus,
    val errorReason: String? = null,
    val updatedAtMs: Long = System.currentTimeMillis()
)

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
    val systemBluetoothName: String? = null,
    val advertisingState: AdvertisingState = AdvertisingState.Idle,
    val dispatcherState: BleDispatcherState = BleDispatcherState.Idle,
    val servicesRegistered: List<String> = emptyList(),
    val connectedClients: List<ConnectedBleClient> = emptyList(),
    val trustedDeviceAddresses: Set<String> = emptySet(),
    val selectedTargetAddress: String? = null,
    val activeConfig: BleServerConfig = BleServerConfig(),
    val totalPacketsSent: Long = 0L,
    val totalBytesSent: Long = 0L,
    val totalPacketsFailed: Long = 0L,
    val totalTransactionsQueued: Long = 0L,
    val totalTransactionsTransmitted: Long = 0L,
    val totalTransactionsAcknowledged: Long = 0L,
    val totalTransactionsFailed: Long = 0L,
    val lastTransmissionError: String? = null,
    val recentDeliveries: List<BleTransmissionRecord> = emptyList(),
    val batteryLevelPercent: Int? = null
) {
    val isRunning: Boolean
        get() = advertisingState is AdvertisingState.Advertising ||
            advertisingState is AdvertisingState.Starting ||
            connectedClients.isNotEmpty()

    val activeTargetClient: ConnectedBleClient?
        get() = connectedClients.firstOrNull { it.isSelectedTarget && it.isTrusted }
            ?: connectedClients.firstOrNull { it.isTrusted }

    val hasUnauthorizedConnectedClient: Boolean
        get() = connectedClients.any { !it.isTrusted }

    val displayDeviceName: String
        get() = systemBluetoothName?.takeIf { it.isNotBlank() } ?: BleConstants.DEFAULT_DEVICE_NAME
}
