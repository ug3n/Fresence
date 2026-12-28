package app.fresence.platform.collect

import android.content.Context
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.client.collect.StepsReading
import app.fresence.client.collect.preferredSteps
import app.fresence.client.runtime.Logger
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
    private val dnd: DndTracker,
    log: Logger,
) : Collector {
    private val readings = AndroidReadings(
        AndroidSources(
            battery = battery::read,
            stopSteps = steps::stop,
            steps = { present -> stepsToday(present) },
            sleep = health::sleep,
            dnd = dnd::read,
            foreground = foreground::read,
            gameArt = playStore::art,
            music = music::read,
        ),
        log,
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
}

fun androidCollector(context: Context, foreground: ForegroundTracker, http: HttpClient, log: Logger): AndroidCollector = AndroidCollector(
    music = MusicTracker(context),
    foreground = foreground,
    playStore = PlayStoreArt(http, log),
    battery = BatteryTracker(context),
    steps = StepsTracker(context),
    health = HealthTracker(context, log),
    dnd = DndTracker(context),
    log = log,
)
