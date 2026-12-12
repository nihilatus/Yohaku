package com.example.ble

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattServer
import android.bluetooth.BluetoothStatusCodes
import android.os.Build
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

internal data class BleNotificationJob(
    val device: BluetoothDevice,
    val characteristic: BluetoothGattCharacteristic,
    val payload: ByteArray,
    val confirm: Boolean,
    val sourceLabel: String,
    val previewText: String
)

/**
 * Serializes outgoing BLE GATT notifications and waits for `onNotificationSent` callbacks
 * so HID press/release frames and multi-chunk UTF-8 packets never coalesce or drop.
 */
internal class BleNotificationDispatcher(
    private val scope: CoroutineScope,
    private val gattServerProvider: () -> BluetoothGattServer?,
    private val hasPermissionsProvider: () -> Boolean,
    private val onPacketSent: (byteCount: Int) -> Unit,
    private val onLog: (BleLogDirection, String, String, String) -> Unit
) {
    private val queue = Channel<BleNotificationJob>(capacity = 256)

    @Volatile
    private var inflightNotification: CompletableDeferred<Int>? = null

    init {
        startWorker()
    }

    fun enqueue(job: BleNotificationJob) {
        queue.trySend(job)
    }

    fun enqueueHidKeyPressAndRelease(
        device: BluetoothDevice,
        hidChar: BluetoothGattCharacteristic,
        modifier: Byte,
        keyCode: Byte,
        label: String
    ) {
        val pressReport = HidProtocolUtils.buildKeyboardReport(modifier, keyCode)
        enqueue(
            BleNotificationJob(
                device = device,
                characteristic = hidChar,
                payload = pressReport,
                confirm = false,
                sourceLabel = "HID-DOWN",
                previewText = "$label (key=0x%02X)".format(keyCode)
            )
        )
        enqueue(
            BleNotificationJob(
                device = device,
                characteristic = hidChar,
                payload = BleConstants.EMPTY_KEYBOARD_REPORT.copyOf(),
                confirm = false,
                sourceLabel = "HID-UP",
                previewText = "$label 釋放"
            )
        )
    }

    fun onNotificationSent(status: Int) {
        inflightNotification?.complete(status)
    }

    fun close() {
        inflightNotification?.cancel()
        inflightNotification = null
        queue.close()
    }

    private fun startWorker() {
        scope.launch {
            for (job in queue) {
                val server = gattServerProvider() ?: continue
                if (!hasPermissionsProvider()) continue

                val deferred = CompletableDeferred<Int>()
                inflightNotification = deferred

                val queued = try {
                    notifyCharacteristicCompat(
                        server = server,
                        device = job.device,
                        characteristic = job.characteristic,
                        confirm = job.confirm,
                        value = job.payload
                    )
                } catch (se: SecurityException) {
                    onLog(BleLogDirection.ERR, job.sourceLabel, "權限不足：${se.message}", "")
                    false
                } catch (e: Exception) {
                    onLog(BleLogDirection.ERR, job.sourceLabel, "傳送例外：${e.message}", "")
                    false
                }

                if (queued) {
                    val status = withTimeoutOrNull(NOTIFICATION_TIMEOUT_MS) { deferred.await() }
                    inflightNotification = null
                    if (status == null || status == BluetoothGatt.GATT_SUCCESS) {
                        onPacketSent(job.payload.size)
                        onLog(
                            BleLogDirection.TX,
                            job.sourceLabel,
                            job.previewText,
                            HidProtocolUtils.bytesToHex(job.payload)
                        )
                    } else {
                        onLog(
                            BleLogDirection.ERR,
                            job.sourceLabel,
                            "${job.previewText} 失敗 (status=$status)",
                            HidProtocolUtils.bytesToHex(job.payload)
                        )
                    }
                    // Brief spacing prevents BlueZ/Bluedroid HID report coalescing
                    delay(PACKET_SPACING_MS)
                } else {
                    inflightNotification = null
                    onLog(
                        BleLogDirection.ERR,
                        job.sourceLabel,
                        "notifyCharacteristicChanged 回傳失敗：${job.previewText}",
                        HidProtocolUtils.bytesToHex(job.payload)
                    )
                }
            }
        }
    }

    /**
     * Explicit Android 13 (TIRAMISU / API 33) vs legacy BLE notification branching.
     */
    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun notifyCharacteristicCompat(
        server: BluetoothGattServer,
        device: BluetoothDevice,
        characteristic: BluetoothGattCharacteristic,
        confirm: Boolean,
        value: ByteArray
    ): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val statusCode = server.notifyCharacteristicChanged(device, characteristic, confirm, value)
            statusCode == BluetoothStatusCodes.SUCCESS
        } else {
            characteristic.value = value
            server.notifyCharacteristicChanged(device, characteristic, confirm)
        }
    }

    companion object {
        private const val NOTIFICATION_TIMEOUT_MS = 1200L
        private const val PACKET_SPACING_MS = 12L
    }
}
