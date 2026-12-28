package app.fresence.platform.collect

import android.Manifest
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Looper
import android.os.SystemClock
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowSensor
import kotlin.test.Test
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
class StepsShutdownTest {
    private val app = RuntimeEnvironment.getApplication()
    private val sensors = app.getSystemService(SensorManager::class.java)
    private val counter = ShadowSensor.newInstance(Sensor.TYPE_STEP_COUNTER)

    private fun count(steps: Int) {
        val event = SensorEventBuilder.newBuilder()
            .setSensor(counter)
            .setValues(floatArrayOf(steps.toFloat()))
            .setTimestamp(SystemClock.elapsedRealtimeNanos())
            .build()
        shadowOf(sensors).sendSensorEventToListeners(event)
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun StepsTracker.readAt(steps: Int) = runBlocking {
        val reading = async(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { read(interactive = false) }
        count(steps)
        reading.await()
    }

    @Test
    fun stepsWalkedSinceTheLastReadSurviveAShutdown() {
        shadowOf(app).grantPermissions(Manifest.permission.ACTIVITY_RECOGNITION)
        shadowOf(sensors).addSensor(counter)
        val before = StepsTracker(app)
        before.readAt(1_000)
        count(1_300)

        before.save()

        assertEquals(350, StepsTracker(app).readAt(50)?.steps)
    }
}
