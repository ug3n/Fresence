package app.fresence.platform.haptic

import android.app.Application
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import app.fresence.ui.platform.AccelerometerSample
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import org.robolectric.shadows.SensorEventBuilder
import org.robolectric.shadows.ShadowSensor
import org.robolectric.shadows.ShadowSensorManager
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

// Robolectric creates the shadow from SystemSensorManager's own call site, which a shadow of the parent never invalidates.
@Implements(className = "android.hardware.SystemSensorManager")
class BatchRecordingSensorManager : ShadowSensorManager() {
    var listener: SensorEventListener? = null
    var samplingPeriod: Int? = null
    var maxReportLatencyUs = 0

    @Implementation
    override fun registerListener(listener: SensorEventListener, sensor: Sensor, samplingPeriod: Int, maxReportLatencyUs: Int): Boolean {
        this.listener = listener
        this.samplingPeriod = samplingPeriod
        this.maxReportLatencyUs = maxReportLatencyUs
        return true
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, shadows = [BatchRecordingSensorManager::class])
class AccelerometerBatchingTest {
    private val context: Context = RuntimeEnvironment.getApplication()
    private val manager = context.getSystemService(SensorManager::class.java)
    private val shadow = Shadow.extract<BatchRecordingSensorManager>(manager).apply {
        addSensor(ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER))
    }

    private fun TestScope.listen(maxReportLatency: Duration = Duration.ZERO): List<AccelerometerSample> {
        val samples = mutableListOf<AccelerometerSample>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            accelerometerSamples(context, maxReportLatency, SensorManager.SENSOR_DELAY_GAME).toList(samples)
        }
        return samples
    }

    private fun event(timestampMs: Long): SensorEvent = SensorEventBuilder.newBuilder()
        .setSensor(ShadowSensor.newInstance(Sensor.TYPE_ACCELEROMETER))
        .setValues(FloatArray(3))
        .setTimestamp(timestampMs * 1_000_000)
        .build()

    @Test
    fun aListenerThatAllowsLatencyLetsTheSensorBatch() = runTest {
        listen(200.milliseconds)

        assertEquals(SensorManager.SENSOR_DELAY_GAME, shadow.samplingPeriod)
        assertEquals(200_000, shadow.maxReportLatencyUs)
    }

    @Test
    fun aListenerThatAllowsNoLatencyGetsEverySampleAtOnce() = runTest {
        shadow.maxReportLatencyUs = -1

        listen(Duration.ZERO)

        assertEquals(0, shadow.maxReportLatencyUs)
    }

    @Test
    fun samplesDeliveredInOneBurstKeepTheTimeTheyWereMeasured() = runTest {
        val samples = listen()

        listOf(1_000L, 1_020L, 1_040L).forEach { shadow.listener!!.onSensorChanged(event(it)) }

        assertEquals(listOf(1_000L, 1_020L, 1_040L), samples.map { it.atMs })
    }
}
