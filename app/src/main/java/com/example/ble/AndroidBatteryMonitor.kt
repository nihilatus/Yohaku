package com.example.ble

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

/**
 * Reads actual Android device battery percentage (0..100) for Bluetooth Battery Service (0x180F),
 * replacing the previous hardcoded 100% response.
 */
internal object AndroidBatteryMonitor {

    fun readBatteryPercent(context: Context): Int? {
        val manager = context.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
        val capacity = manager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
        if (capacity != null && capacity in 0..100) {
            return capacity
        }
        return try {
            val sticky = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            extractPercentFromIntent(sticky)
        } catch (_: Exception) {
            null
        }
    }

    fun extractPercentFromIntent(intent: Intent?): Int? {
        if (intent == null) return null
        val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        if (level < 0 || scale <= 0) return null
        return ((level * 100f) / scale.toFloat()).toInt().coerceIn(0, 100)
    }

    fun toBatteryCharacteristicBytes(percent: Int?): ByteArray {
        val value = (percent ?: 100).coerceIn(0, 100)
        return byteArrayOf(value.toByte())
    }
}
