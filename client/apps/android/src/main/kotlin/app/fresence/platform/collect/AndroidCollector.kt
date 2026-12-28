package app.fresence.platform.collect

import android.content.Context
import app.fresence.client.collect.AccessoryTracker
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.client.collect.SleepReading
import app.fresence.client.collect.SleepSession
import app.fresence.client.collect.StepsReading
import app.fresence.client.collect.preferredSteps
import app.fresence.client.runtime.Logger
import app.fresence.platform.perf.SourceMeter
import io.ktor.client.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.withContext
import kotlin.time.Instant

class AndroidCollector(
    private val music: MusicTracker,
    private val foreground: ForegroundTracker,
    private val playStore: PlayStoreArt,
    private val battery: BatteryTracker,
    private val steps: StepsTracker,
    private val health: HealthTracker,
    private val sleepSegments: SleepSegments,
    private val dnd: DndTracker,
    val accessories: AccessoryTracker,
    log: Logger,
    meter: SourceMeter,
) : Collector {
    private val readings = AndroidReadings(
        AndroidSources(
            battery = battery::read,
            stopSteps = steps::stop,
            steps = { present -> stepsToday(present) },
            stopSleep = sleepSegments::stop,
            sleep = { lastNight() },
            dnd = dnd::read,
            foreground = foreground::read,
            gameArt = playStore::art,
            music = music::read,
            accessories = accessories::read,
        ),
        log,
        meter,
    )
    private val pushed = MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)

    override val changes: Flow<Unit> get() = pushed

    fun sourceChanged() {
        pushed.tryEmit(Unit)
    }

    // Registering the sensor anew also brings back one that went silent.
    suspend fun refreshSteps() {
        steps.stop()
        sourceChanged()
    }

    fun saveSteps() = steps.save()

    fun recordSleep(nights: List<SleepSession>) {
        sleepSegments.record(nights)
        sourceChanged()
    }

    override suspend fun collect(request: CollectRequest): Readings = withContext(Dispatchers.IO) { readings.collect(request) }

    override fun incognitoStarted(at: Instant) {
        readings.incognitoStarted(at)
    }

    private suspend fun stepsToday(interactive: Boolean): StepsReading? {
        val fromHealth = health.steps()
        val healthCounts = health.countsSteps()
        if (fromHealth != null || healthCounts) steps.stop()
        return preferredSteps(fromHealth, healthCounts) { steps.read(interactive) }
    }

    // The phone's own nights are read even while Health Connect answers: reading keeps them subscribed.
    private suspend fun lastNight(): SleepReading? {
        val fromPhone = sleepSegments.read()
        return health.sleep() ?: fromPhone
    }
}

fun androidCollector(context: Context, foreground: ForegroundTracker, http: HttpClient, log: Logger, meter: SourceMeter): AndroidCollector = AndroidCollector(
    music = MusicTracker(context),
    foreground = foreground,
    playStore = PlayStoreArt(http, log),
    battery = BatteryTracker(context),
    steps = StepsTracker(context),
    health = HealthTracker(context, log),
    sleepSegments = SleepSegments(context, log),
    dnd = DndTracker(context),
    accessories = accessoryTracker(context),
    log = log,
    meter = meter,
)
