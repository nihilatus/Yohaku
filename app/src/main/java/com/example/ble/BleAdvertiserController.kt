package com.example.ble

import android.annotation.SuppressLint
import android.bluetooth.le.AdvertiseCallback
import android.bluetooth.le.AdvertiseData
import android.bluetooth.le.AdvertiseSettings
import android.bluetooth.le.BluetoothLeAdvertiser
import android.os.ParcelUuid
import java.util.UUID

/**
 * Manages BLE Peripheral advertising with automatic 31-byte ScanResponse fallback when a
 * custom 128-bit UUID plus device name exceeds legacy advertising packet limits.
 */
internal class BleAdvertiserController(
    private val onStateChanged: (AdvertisingState) -> Unit,
    private val onLog: (BleLogDirection, String, String) -> Unit
) {
    private var advertiser: BluetoothLeAdvertiser? = null
    private var activeCustomUuid: UUID? = null

    @Volatile
    private var pendingIncludeCustomUuidInScanResponse: Boolean = true

    @SuppressLint("MissingPermission")
    fun start(
        leAdvertiser: BluetoothLeAdvertiser,
        customServiceUuid: UUID,
        includeCustomUuid: Boolean = true
    ) {
        advertiser = leAdvertiser
        activeCustomUuid = customServiceUuid
        pendingIncludeCustomUuidInScanResponse = includeCustomUuid

        val settings = AdvertiseSettings.Builder()
            .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
            .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
            .setConnectable(true)
            .setTimeout(0)
            .build()

        // Primary packet advertises HID over GATT (0x1812) so Kobo/Linux UI lists it as an input device
        val advertiseData = AdvertiseData.Builder()
            .setIncludeDeviceName(false)
            .setIncludeTxPowerLevel(false)
            .addServiceUuid(ParcelUuid(BleConstants.SERVICE_HID))
            .build()

        // Scan response carries device name (+ optional 128-bit KoboDeck UUID if it fits within 31 bytes)
        val scanResponseBuilder = AdvertiseData.Builder()
            .setIncludeDeviceName(true)
        if (includeCustomUuid) {
            scanResponseBuilder.addServiceUuid(ParcelUuid(customServiceUuid))
        }
        val scanResponse = scanResponseBuilder.build()

        try {
            leAdvertiser.startAdvertising(settings, advertiseData, scanResponse, advertiseCallback)
        } catch (se: SecurityException) {
            val msg = "廣播啟動權限不足：${se.message}"
            onStateChanged(AdvertisingState.Error(msg))
            onLog(BleLogDirection.ERR, "ADV", msg)
        }
    }

    @SuppressLint("MissingPermission")
    fun stop(hasPermissions: Boolean) {
        if (hasPermissions) {
            try {
                advertiser?.stopAdvertising(advertiseCallback)
            } catch (_: Exception) {
            }
        }
        advertiser = null
        activeCustomUuid = null
    }

    private val advertiseCallback = object : AdvertiseCallback() {
        override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
            val included = pendingIncludeCustomUuidInScanResponse
            onStateChanged(AdvertisingState.Advertising(included))
            val detail = if (included) {
                "廣播已啟動（HID 0x1812 + ScanResponse 含裝置名與自訂 UUID）"
            } else {
                "廣播已啟動（HID 0x1812 + ScanResponse 含裝置名）"
            }
            onLog(BleLogDirection.SYS, "ADV", detail)
        }

        override fun onStartFailure(errorCode: Int) {
            val leAdv = advertiser
            val customUuid = activeCustomUuid
            if (errorCode == ADVERTISE_FAILED_DATA_TOO_LARGE &&
                pendingIncludeCustomUuidInScanResponse &&
                leAdv != null &&
                customUuid != null
            ) {
                onLog(
                    BleLogDirection.SYS,
                    "ADV",
                    "ScanResponse 超出 31 bytes，改以精簡廣播（僅名稱 + 主封包 HID 0x1812）重試"
                )
                start(
                    leAdvertiser = leAdv,
                    customServiceUuid = customUuid,
                    includeCustomUuid = false
                )
                return
            }

            val reason = when (errorCode) {
                ADVERTISE_FAILED_DATA_TOO_LARGE -> "廣播封包過大 (DATA_TOO_LARGE)"
                ADVERTISE_FAILED_TOO_MANY_ADVERTISERS -> "系統廣播通道已滿"
                ADVERTISE_FAILED_ALREADY_STARTED -> "廣播已在執行中"
                ADVERTISE_FAILED_FEATURE_UNSUPPORTED -> "硬體不支援 BLE 廣播"
                else -> "廣播失敗 (code=$errorCode)"
            }
            onStateChanged(AdvertisingState.Error(reason))
            onLog(BleLogDirection.ERR, "ADV", reason)
        }
    }
}
