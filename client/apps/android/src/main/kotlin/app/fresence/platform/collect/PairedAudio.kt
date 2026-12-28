package app.fresence.platform.collect

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.IntentFilter
import android.content.SharedPreferences
import androidx.core.content.edit
import app.fresence.client.collect.AccessoryStore
import app.fresence.client.collect.AccessoryTracker
import app.fresence.client.collect.NearbyAccessory
import app.fresence.model.ACCESSORY_HEADPHONES
import app.fresence.platform.settings.granted
import kotlin.time.Clock

private const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
internal const val ACCESSORY_PREFS = "accessories"
private val Percent = 0..100

private class PrefsAccessoryStore(private val prefs: SharedPreferences) : AccessoryStore {
    override fun load(): Map<String, String> = prefs.all.mapNotNull { (id, text) -> (text as? String)?.let { id to it } }.toMap()

    override fun put(id: String, text: String) = prefs.edit { putString(id, text) }

    override fun clear() = prefs.edit { clear() }
}

internal fun accessoryTracker(context: Context): AccessoryTracker {
    val store = PrefsAccessoryStore(context.getSharedPreferences(ACCESSORY_PREFS, Context.MODE_PRIVATE))
    return AccessoryTracker(ACCESSORY_HEADPHONES, store, Clock.System) { pairedAudio(context) }
}

internal fun pairedAudioEvents() = IntentFilter().apply {
    addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
    addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
    addAction(ACTION_BATTERY_LEVEL_CHANGED)
}

@SuppressLint("MissingPermission")
internal fun pairedAudio(context: Context): List<NearbyAccessory> {
    if (!granted(context, BLUETOOTH_CONNECT)) return emptyList()
    return try {
        context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
            .filter { it.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO }
            .map { NearbyAccessory(it.address, it.alias ?: it.name.orEmpty(), it.percent()) }
    } catch (_: SecurityException) {
        emptyList()
    }
}

private fun BluetoothDevice.percent(): Int? = (hidden("getBatteryLevel") as? Int)?.takeIf { it in Percent && hidden("isConnected") == true }

private fun BluetoothDevice.hidden(method: String): Any? = try {
    BluetoothDevice::class.java.getMethod(method).invoke(this)
} catch (_: ReflectiveOperationException) {
    null
}
