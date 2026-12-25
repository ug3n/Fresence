package app.fresence.platform.haptic

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import app.fresence.ui.platform.AccelerometerSample
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlin.time.Duration

private const val NANOS_PER_MS = 1_000_000L

fun accelerometerSamples(context: Context, maxLatency: Duration, delay: Int = SensorManager.SENSOR_DELAY_FASTEST): Flow<AccelerometerSample> = callbackFlow {
    val manager = context.getSystemService(SensorManager::class.java)
    val sensor = manager?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
    if (manager == null || sensor == null) {
        close()
        return@callbackFlow
    }
    val listener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) {
            trySend(AccelerometerSample(event.timestamp / NANOS_PER_MS, event.values[0], event.values[1], event.values[2]))
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) = Unit
    }
    manager.registerListener(listener, sensor, delay, maxLatency.inWholeMicroseconds.toInt())
    awaitClose { manager.unregisterListener(listener) }
}
