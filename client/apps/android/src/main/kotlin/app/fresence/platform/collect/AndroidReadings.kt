package app.fresence.platform.collect

import app.fresence.client.collect.BatteryReading
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.HideRules
import app.fresence.client.collect.History
import app.fresence.client.collect.Readings
import app.fresence.client.collect.SleepReading
import app.fresence.client.collect.SourceGuard
import app.fresence.client.collect.StepsReading
import app.fresence.client.collect.gameElement
import app.fresence.client.collect.hideRulesOf
import app.fresence.client.collect.mediaElement
import app.fresence.client.collect.toBattery
import app.fresence.client.collect.toSleep
import app.fresence.client.collect.toSteps
import app.fresence.client.runtime.Logger
import app.fresence.model.isAccessoryBattery
import fresence.content.v1.App
import fresence.content.v1.Dnd
import fresence.content.v1.Element
import fresence.content.v1.GameArt
import fresence.content.v1.Media
import fresence.content.v1.TimeZone
import fresence.local.v1.Config
import kotlinx.datetime.offsetAt
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.datetime.TimeZone as SystemZone

internal class AndroidSources(
    val battery: () -> BatteryReading?,
    val stopSteps: suspend () -> Unit,
    val steps: suspend (present: Boolean) -> StepsReading?,
    val stopSleep: () -> Unit,
    val sleep: suspend () -> SleepReading?,
    val dnd: () -> Dnd?,
    val foreground: () -> Foreground,
    val gameArt: suspend (packageName: String) -> GameArt?,
    val music: (config: Config, hidden: HideRules) -> Media?,
    val accessories: (ids: Set<String>) -> List<Element>,
)

// What an Android device reads for the elements some card shows; the readings carry raw numbers and no text.
internal class AndroidReadings(
    private val sources: AndroidSources,
    log: Logger,
    private val clock: Clock = Clock.System,
    private val zone: () -> SystemZone = SystemZone::currentSystemDefault,
) {
    private val history = History()
    private val guard = SourceGuard(log)

    fun incognitoStarted(at: Instant) = history.endOpen(at)

    suspend fun collect(request: CollectRequest): Readings {
        val wanted = request.wanted
        val hidden = hideRulesOf(request.hide)
        stopUnread(wanted)
        val now = clock.now()
        val onScreen = if ("app" in wanted || "game" in wanted) guard.read("app") { sources.foreground().visible(hidden, request.config) } else null
        val elements = buildList {
            if ("battery" in wanted) guard.read("battery") { sources.battery() }?.let { add(Element(id = "battery", battery = it.toBattery())) }
            if ("steps" in wanted) guard.read("steps") { sources.steps(request.present) }?.let { add(Element(id = "steps", steps = it.toSteps())) }
            if ("sleep" in wanted) guard.read("sleep") { sources.sleep() }?.let { add(Element(id = "sleep", sleep = it.toSleep())) }
            if ("dnd" in wanted) guard.read("dnd") { sources.dnd() }?.let { add(Element(id = "dnd", dnd = it)) }
            if ("app" in wanted) onScreen?.app?.let { add(Element(id = "app", app = App(name = it))) }
            if ("game" in wanted && onScreen != null) {
                val game = onScreen.game?.let { game ->
                    game.copy(art = game.id.takeIf { it.isNotEmpty() }?.let { id -> guard.read("game_art") { sources.gameArt(id) } })
                }
                history.gameElement(now, game, hidden)?.let(::add)
            }
            if ("media" in wanted) history.mediaElement(guard, now, hidden) { sources.music(request.config, hidden) }?.let(::add)
            if (request.present && "time_zone" in wanted) {
                add(Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = zone().offsetAt(now).totalSeconds)))
            }
        }
        return Readings.of(*(elements + accessories(wanted)).toTypedArray())
    }

    private suspend fun accessories(wanted: Set<String>): List<Element> {
        val ids = wanted.filterTo(mutableSetOf(), ::isAccessoryBattery).ifEmpty { return emptyList() }
        return guard.read("accessories") { sources.accessories(ids) }.orEmpty()
    }

    private suspend fun stopUnread(wanted: Set<String>) {
        if ("steps" !in wanted) sources.stopSteps()
        if ("sleep" !in wanted) sources.stopSleep()
    }
}
