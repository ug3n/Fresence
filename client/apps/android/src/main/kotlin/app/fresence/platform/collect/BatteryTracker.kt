package app.fresence.platform.collect

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import app.fresence.client.collect.BatteryReading

class BatteryTracker(private val context: Context) {
    fun read(): BatteryReading? {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        return readBatteryIntent(intent)
    }
}

internal fun readBatteryIntent(intent: Intent): BatteryReading? {
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level < 0 || scale <= 0) return null
    val charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    return BatteryReading(percent = level * 100 / scale, charging = charging)
}
