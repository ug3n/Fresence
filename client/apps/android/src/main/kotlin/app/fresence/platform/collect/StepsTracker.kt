package app.fresence.platform.collect

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener2
import android.hardware.SensorManager
import android.os.SystemClock
import android.provider.Settings
import androidx.core.content.edit
import app.fresence.client.collect.HOURS_IN_DAY
import app.fresence.client.collect.StepDay
import app.fresence.client.collect.StepsReading
import app.fresence.client.collect.next
import app.fresence.client.collect.reading
import app.fresence.platform.settings.hasActivityRecognition
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val COUNTER_TIMEOUT = 2.seconds
private val MAX_REPORT_LATENCY_US = 10.minutes.inWholeMicroseconds.toInt()
private val MIN_FLUSH_INTERVAL = 30.seconds
private const val PREFS = "steps"
private const val DAY_KEY = "day"
private const val BASE_KEY = "base"
private const val LAST_KEY = "last"
private const val HOURS_KEY = "hours"
private const val BOOT_KEY = "boot"
private const val STEPS_BETWEEN_SAVES = 500

internal fun shouldFlushSteps(sinceLastFlush: Duration?, interactive: Boolean): Boolean =
    sinceLastFlush == null || (interactive && sinceLastFlush >= MIN_FLUSH_INTERVAL)

class StepsTracker(private val context: Context) {
    private val sensors = context.getSystemService(SensorManager::class.java)
    private val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
    private val lock = Mutex()
    private val day by lazy { MutableStateFlow(stored()) }
    private val boot = Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT, -1).takeIf { it >= 0 }
    private var registered = false

    @Volatile private var savedCounter = 0L

    @Volatile private var flushed: CompletableDeferred<Unit>? = null
    private var lastFlush: TimeMark? = null

    private val listener = object : SensorEventListener2 {
        override fun onSensorChanged(event: SensorEvent) {
            val at = wallTime(event.timestamp)
            val counted = day.updateAndGet { it.next(event.values[0].toLong(), at, boot) } ?: return
            if (abs(counted.last - savedCounter) >= STEPS_BETWEEN_SAVES) store(counted)
        }

        override fun onFlushCompleted(sensor: Sensor) {
            flushed?.complete(Unit)
        }

        override fun onAccuracyChanged(sensor: Sensor, accuracy: Int) {}
    }

    suspend fun read(interactive: Boolean): StepsReading? {
        if (!hasActivityRecognition(context)) return null
        return lock.withLock {
            val sensor = sensors.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return null
            if (!register(sensor)) return null
            if (shouldFlushSteps(lastFlush?.elapsedNow(), interactive)) flush()
            withTimeoutOrNull(COUNTER_TIMEOUT) { day.filterNotNull().first() } ?: return null
            val now = LocalDateTime.now()
            val rolled = day.updateAndGet { it?.next(it.last, now) } ?: return null
            store(rolled)
            rolled.reading(now)
        }
    }

    // The counter restarts at zero with the phone: what was not stored by then is gone.
    fun save() {
        day.value?.let { store(it, durably = true) }
    }

    suspend fun stop() = lock.withLock {
        if (registered) sensors.unregisterListener(listener)
        registered = false
        lastFlush = null
    }

    private fun register(sensor: Sensor): Boolean {
        if (!registered) {
            registered = sensors.registerListener(listener, sensor, SensorManager.SENSOR_DELAY_NORMAL, MAX_REPORT_LATENCY_US)
        }
        return registered
    }

    private suspend fun flush() {
        lastFlush = TimeSource.Monotonic.markNow()
        val done = CompletableDeferred<Unit>().also { flushed = it }
        if (sensors.flush(listener)) withTimeoutOrNull(COUNTER_TIMEOUT) { done.await() }
    }

    private fun wallTime(eventNanos: Long): LocalDateTime {
        val ageNanos = SystemClock.elapsedRealtimeNanos() - eventNanos
        return LocalDateTime.ofInstant(Instant.now().minusNanos(ageNanos), ZoneId.systemDefault())
    }

    private fun stored(): StepDay? {
        val day = prefs.getString(DAY_KEY, null) ?: return null
        val stepDay = StepDay(LocalDate.parse(day), prefs.getLong(BASE_KEY, 0), prefs.getLong(LAST_KEY, 0))
        val hours = prefs.getString(HOURS_KEY, null)?.split(',')?.map(String::toLong)?.takeIf { it.size == HOURS_IN_DAY }
        val boot = if (prefs.contains(BOOT_KEY)) prefs.getInt(BOOT_KEY, 0) else null
        return stepDay.copy(hours = hours ?: stepDay.hours, boot = boot)
    }

    private fun store(day: StepDay, durably: Boolean = false) = prefs.edit(commit = durably) {
        savedCounter = day.last
        putString(DAY_KEY, day.day.toString())
        putLong(BASE_KEY, day.base)
        putLong(LAST_KEY, day.last)
        putString(HOURS_KEY, day.hours.joinToString(","))
        day.boot?.let { putInt(BOOT_KEY, it) } ?: remove(BOOT_KEY)
    }
}
