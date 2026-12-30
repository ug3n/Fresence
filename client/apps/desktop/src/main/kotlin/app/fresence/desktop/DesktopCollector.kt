package app.fresence.desktop

import app.fresence.client.catalog.CoverResolver
import app.fresence.client.catalog.youtubeFrame
import app.fresence.client.collect.COMMAND_PREFIX
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.HideRules
import app.fresence.client.collect.History
import app.fresence.client.collect.Readings
import app.fresence.client.collect.SourceGuard
import app.fresence.client.collect.gameElement
import app.fresence.client.collect.hideRulesOf
import app.fresence.client.collect.mediaElement
import app.fresence.client.runtime.Logger
import app.fresence.desktop.doctor.SeenKind
import app.fresence.desktop.doctor.SeenThings
import app.fresence.desktop.doctor.seenThings
import app.fresence.desktop.os.osCapabilities
import app.fresence.model.appCatalog
import app.fresence.model.isAccessoryBattery
import fresence.content.v1.App
import fresence.content.v1.Element
import fresence.content.v1.Game
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.TimeZone
import fresence.local.v1.Config
import io.ktor.client.HttpClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.merge
import java.nio.file.Path
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

private val COLLECT_TIMEOUT = 3.seconds

internal val SYSTEM_VALUES = setOf("cpu", "memory", "disk", "battery", "uptime")

internal fun interface SystemSource {
    suspend fun reading(id: String): Element?

    val values: Set<String> get() = SYSTEM_VALUES
}

internal data class ForegroundWindow(val title: String, val app: String, val appId: String = "", val exe: String = "", val windowClass: String = "")

internal fun interface WindowSource {
    suspend fun window(): ForegroundWindow?

    val label: String? get() = null

    val supported: Boolean get() = true
}

internal fun List<String>.containsAnyIgnoreCase(vararg ids: String?): Boolean = ids.any { id -> id != null && any { it.equals(id, ignoreCase = true) } }

internal fun interface MediaSource {
    suspend fun media(config: Config, hidden: HideRules, hiddenApps: HiddenApps): Media?

    fun changes(): Flow<Unit> = emptyFlow()

    val label: String? get() = null
}

internal fun interface GameSource {
    suspend fun game(): Game?
}

internal fun interface AccessorySource {
    suspend fun read(ids: Set<String>): List<Element>

    fun changes(): Flow<Unit> = emptyFlow()

    fun forget() {}
}

/** A missing source means no data on this system. */
internal class DesktopSources(
    val system: SystemSource? = null,
    val window: WindowSource? = null,
    val media: MediaSource? = null,
    val games: List<GameSource> = emptyList(),
    val apps: AppsSource? = null,
    val accessories: AccessorySource? = null,
)

internal fun desktopSources(
    http: HttpClient,
    scope: CoroutineScope,
    log: Logger,
    cacheDir: Path,
    helper: Helper?,
    accessories: AccessorySource? = null,
): DesktopSources = DesktopSources(
    system = systemMetrics(),
    window = osCapabilities.window(scope),
    media = osCapabilities.media(scope, helper),
    games = osCapabilities.gameSources(http, scope, log, cacheDir),
    apps = helper,
    accessories = accessories,
)

internal class DesktopCollector(
    private val sources: DesktopSources,
    private val commands: CommandValues,
    log: Logger,
    private val clock: Clock = Clock.System,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val covers: CoverResolver? = null,
    private val pushes: Flow<Unit> = emptyFlow(),
    private val seen: SeenThings = seenThings,
) : Collector {
    private val history = History(zone)
    private val guard = SourceGuard(log, COLLECT_TIMEOUT)

    init {
        seen.supports(SeenKind.WINDOWS, sources.window?.supported == true, sources.window?.label)
        seen.supports(SeenKind.PLAYERS, sources.media != null, sources.media?.label)
        seen.supports(SeenKind.GAMES, sources.games.isNotEmpty())
    }

    @Volatile private var resolvedHiddenApps: Pair<List<String>, HiddenApps>? = null

    @Volatile private var lastWindow: ForegroundWindow? = null

    @Volatile private var mediaReferenced = false

    val mediaChanges: Flow<Unit> = sources.media?.changes()?.filter { mediaReferenced } ?: emptyFlow()

    override val changes: Flow<Unit> get() = merge(mediaChanges, pushes, sources.accessories?.changes() ?: emptyFlow())

    override fun incognitoStarted(at: Instant) {
        history.endOpen(at)
    }

    override suspend fun collect(request: CollectRequest): Readings {
        val wanted = request.wanted
        mediaReferenced = "media" in wanted
        val hiddenApps = hiddenApps(request.hide?.apps.orEmpty())
        val hidden = hideRulesOf(request.hide, apps = hiddenApps.players)
        val now = clock.now()
        val window = if ("app" in wanted) appWindow(hidden, hiddenApps) else null
        val elements = buildList {
            val system = sources.system
            if (system != null) {
                system.values.filter { it in wanted }.forEach { id -> guard.read(id) { system.reading(id) }?.let(::add) }
            }
            window?.let { add(Element(id = "app", app = App(name = it.app))) }
            if ("media" in wanted) mediaElement(request, hidden, hiddenApps, now)?.let(::add)
            if ("game" in wanted) gameElement(hidden, now)?.let(::add)
            if (request.present && "time_zone" in wanted) {
                add(Element(id = "time_zone", time_zone = TimeZone(utc_offset_s = zone().rules.getOffset(now.toJavaInstant()).totalSeconds)))
            }
            request.config.commands.filter { COMMAND_PREFIX + it.id in wanted }.forEach { command ->
                val id = COMMAND_PREFIX + command.id
                commands.value(id, command.command, command.interval_s.toLong(), command.timeout_s.toLong().takeIf { it > 0 })
                    ?.let { add(Element(id = id, value_ = it.toElement())) }
            }
            addAll(accessories(wanted))
        }
        return Readings.of(*elements.toTypedArray())
    }

    private suspend fun accessories(wanted: Set<String>): List<Element> {
        val source = sources.accessories ?: return emptyList()
        val ids = wanted.filterTo(mutableSetOf(), ::isAccessoryBattery).ifEmpty { return emptyList() }
        return guard.read("accessories") { source.read(ids) }.orEmpty()
    }

    private suspend fun appWindow(hidden: HideRules, hiddenApps: HiddenApps): ForegroundWindow? {
        val source = sources.window ?: return null
        val focused = guard.read("window") { source.window() }?.takeIf { it.title.isNotEmpty() || it.app.isNotEmpty() }
        seen.supports(SeenKind.WINDOWS, source.supported, source.label)
        seen.read(SeenKind.WINDOWS, guard.failing("window"))
        if (focused != null) lastWindow = focused
        val window = lastWindow?.takeUnless {
            hidden.hides(appCatalog.windowNameByPrefix(it.windowClass)) ||
                hidden.hidesPackage(it.app, it.windowClass) ||
                hiddenApps.hidesWindow(it.appId, it.exe)
        } ?: return null
        seen.see(SeenKind.WINDOWS, listOf(window.windowClass.ifEmpty { window.appId }, window.exe), window.app)
        return window.takeIf { it.app.isNotEmpty() }
    }

    private suspend fun mediaElement(request: CollectRequest, hidden: HideRules, hiddenApps: HiddenApps, now: Instant): Element? {
        val source = sources.media ?: return null
        val element = history.mediaElement(guard, now, hidden) { source.media(request.config, hidden, hiddenApps)?.let(::withCover) }
        seen.read(SeenKind.PLAYERS, guard.failing("media"))
        return element
    }

    private fun withCover(media: Media): Media {
        if (media.art_url.isNotEmpty()) return media
        youtubeFrame(media.url)?.let { return media.copy(art_url = it) }
        if (media.kind != MediaKind.MEDIA_KIND_MUSIC || media.artist.isEmpty()) return media
        return covers?.url(media.artist, media.title)?.let { media.copy(art_url = it) } ?: media
    }

    private suspend fun gameElement(hidden: HideRules, now: Instant): Element? {
        val running = sources.games.mapIndexedNotNull { launcher, source -> guard.read("game_$launcher") { source.game() } }
        val shown = running.filterNot { hidden.hidesGame(it.name, it.id) }
        if (sources.games.isNotEmpty()) seen.read(SeenKind.GAMES, sources.games.indices.any { guard.failing("game_$it") })
        shown.forEach { seen.see(SeenKind.GAMES, listOf(it.id), it.name) }
        val latest = shown.maxByOrNull { it.started_at?.toKotlinInstant() ?: Instant.DISTANT_PAST }
        return history.gameElement(now, latest, hidden)
    }

    // Not cached on failure: the next collect reads the Start menu again, meanwhile the ids alone hide by AUMID.
    private suspend fun hiddenApps(chosen: List<String>): HiddenApps {
        resolvedHiddenApps?.takeIf { it.first == chosen }?.let { return it.second }
        val apps = sources.apps?.takeIf { chosen.isNotEmpty() }
        val installed = if (apps == null) emptyList() else guard.read("hide_apps") { apps.installed(icons = false) } ?: return HiddenApps(chosen, emptyList())
        return HiddenApps(chosen, installed).also { resolvedHiddenApps = chosen to it }
    }
}
