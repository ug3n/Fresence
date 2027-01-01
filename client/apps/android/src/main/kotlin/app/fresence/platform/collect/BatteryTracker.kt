package app.fresence.platform.collect

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.PowerManager
import androidx.core.content.ContextCompat
import app.fresence.client.collect.BatteryReading
import app.fresence.client.collect.DevicePower
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate

class BatteryTracker(private val context: Context) {
    fun read(): BatteryReading? {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)) ?: return null
        return readBatteryIntent(intent)
    }
}

fun devicePower(context: Context): Flow<DevicePower> = callbackFlow {
    val power = context.getSystemService(PowerManager::class.java)
    var plugged = BatteryTracker(context).read()?.charging != false
    val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                Intent.ACTION_POWER_CONNECTED -> plugged = true
                Intent.ACTION_POWER_DISCONNECTED -> plugged = false
            }
            trySend(DevicePower(plugged, power.isPowerSaveMode))
        }
    }
    val changes = IntentFilter().apply {
        addAction(Intent.ACTION_POWER_CONNECTED)
        addAction(Intent.ACTION_POWER_DISCONNECTED)
        addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
    }
    ContextCompat.registerReceiver(context, receiver, changes, ContextCompat.RECEIVER_NOT_EXPORTED)
    trySend(DevicePower(plugged, power.isPowerSaveMode))
    awaitClose { context.unregisterReceiver(receiver) }
}.conflate()

internal fun readBatteryIntent(intent: Intent): BatteryReading? {
    val level = intent.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
    val scale = intent.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
    if (level < 0 || scale <= 0) return null
    val charging = intent.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
    return BatteryReading(percent = level * 100 / scale, charging = charging)
}
