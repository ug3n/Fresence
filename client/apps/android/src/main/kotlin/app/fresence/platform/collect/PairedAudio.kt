package app.fresence.platform.collect

import android.Manifest.permission.BLUETOOTH_CONNECT
import android.annotation.SuppressLint
import android.bluetooth.BluetoothClass
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.content.Context
import android.content.IntentFilter
import app.fresence.platform.settings.granted

private const val ACTION_BATTERY_LEVEL_CHANGED = "android.bluetooth.device.action.BATTERY_LEVEL_CHANGED"
private val Percent = 0..100

// Not a data class: a generated toString would carry the address into a log.
class PairedAudio(val address: String, val name: String, val percent: Int?)

internal fun pairedAudioEvents() = IntentFilter().apply {
    addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
    addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
    addAction(ACTION_BATTERY_LEVEL_CHANGED)
}

@SuppressLint("MissingPermission")
internal fun pairedAudio(context: Context): List<PairedAudio> {
    if (!granted(context, BLUETOOTH_CONNECT)) return emptyList()
    return try {
        context.getSystemService(BluetoothManager::class.java)?.adapter?.bondedDevices.orEmpty()
            .filter { it.bluetoothClass?.majorDeviceClass == BluetoothClass.Device.Major.AUDIO_VIDEO }
            .map { PairedAudio(it.address, it.alias ?: it.name.orEmpty(), it.percent()) }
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
