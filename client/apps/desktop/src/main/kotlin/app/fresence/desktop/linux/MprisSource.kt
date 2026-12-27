package app.fresence.desktop.linux

import app.fresence.client.collect.HideRules
import app.fresence.client.collect.PlayerCandidate
import app.fresence.client.collect.PlayerPick
import app.fresence.client.collect.SteadyPosition
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.Logger
import app.fresence.desktop.HiddenApps
import app.fresence.desktop.MediaSource
import app.fresence.desktop.ProcessLog
import app.fresence.desktop.containsAnyIgnoreCase
import app.fresence.desktop.doctor.SeenKind
import app.fresence.desktop.doctor.SeenThings
import app.fresence.desktop.doctor.seenThings
import app.fresence.desktop.entry
import app.fresence.desktop.sessionBus
import app.fresence.model.isKnownPlayer
import app.fresence.model.isMediaSite
import app.fresence.model.isMprisMusicPlayer
import app.fresence.model.isVideoSite
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.DBus
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.matchrules.DBusMatchRuleBuilder
import org.freedesktop.dbus.types.UInt64
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration
import kotlin.time.toJavaInstant

internal const val MPRIS_PREFIX = "org.mpris.MediaPlayer2."
private const val MPRIS_PATH = "/org/mpris/MediaPlayer2"
private const val ROOT_INTERFACE = "org.mpris.MediaPlayer2"
private const val PLAYER_INTERFACE = "$ROOT_INTERFACE.Player"
private val PHONE_MIRRORS = listOf("kdeconnect", "iitools_").map { MPRIS_PREFIX + it }
private const val PLASMA_BROWSER = MPRIS_PREFIX + "plasma-browser-integration"
private const val PLAYERCTLD = MPRIS_PREFIX + "playerctld"
private const val BROWSER_INSTANCE = ".instance"
private const val PLAYING = "Playing"
private const val STOPPED = "Stopped"
private const val MICROS_PER_MILLI = 1000
private const val SIGNALS_LINGER_MS = 5_000L
private val SIGNALS_RETRY_FIRST = 1.seconds
private val SIGNALS_RETRY_CAP = 1.minutes
private val TRACK_PROPERTIES = setOf("PlaybackStatus", "Metadata", "Volume")

private val VIDEO_EXTENSIONS = listOf(".mp4", ".mkv", ".webm", ".avi", ".mov", ".flv", ".wmv", ".m4v", ".mpg", ".mpeg")
private val DIGIT_RUNS = Regex("[0-9]+")
private val INSTANCE_SUFFIX = Regex("""\.instance[0-9_]+$""")

internal class MprisSource(
    private val scope: CoroutineScope,
    private val connect: () -> DBusConnection = ::sessionBus,
    private val clock: Clock = Clock.System,
    private val seen: SeenThings = seenThings,
    private val signalsRetry: Backoff = Backoff(SIGNALS_RETRY_FIRST, SIGNALS_RETRY_CAP, jitter = false),
    private val log: Logger = ProcessLog,
) : MediaSource {
    override val label = "MPRIS"

    private val lock = Mutex()
    private val steady = SteadyPosition()
    private var bus: DBusConnection? = null
    private val pick = PlayerPick()

    override suspend fun media(config: Config, hidden: HideRules, hiddenApps: HiddenApps): Media? = lock.withLock {
        runInterruptible(Dispatchers.IO) { read(config, hidden) }
    }

    private fun read(config: Config, hidden: HideRules): Media? {
        val bus = bus?.takeIf { it.isConnected } ?: connect().also { bus = it }
        val dbus = bus.getRemoteObject("org.freedesktop.DBus", "/org/freedesktop/DBus", DBus::class.java)
        val snapshot = BusSnapshot(bus)
        val players = playerNames(dbus.ListNames().toList())
        players.forEach { seePlayer(snapshot, it, hidden) }
        val names = dropMirroredBrowser(players) { snapshot.metadata(PLASMA_BROWSER)?.browserPid }
            .filter { snapshot.shown(it, config) }
        val tracks = names.mapNotNull { name -> snapshot.track(name, hidden)?.let { name to it } }.toMap()
        val entries = tracks.map { (name, track) -> MprisEntry(name, track.playing, isMuted(snapshot.volume(name))) }
        val chosen = pick.pick(mprisCandidates(entries, config.players)) ?: return null
        val media = tracks.getValue(chosen).copy(position = snapshot.position(chosen))
        return steady.settle(media.copy(position_at = media.position?.let { clock.now().toJavaInstant() }), speed = 1f)
    }

    private fun seePlayer(snapshot: BusSnapshot, name: String, hidden: HideRules) {
        val player = name.removePrefix(MPRIS_PREFIX).replace(INSTANCE_SUFFIX, "")
        val identity = snapshot.identity(name)
        val desktopEntry = snapshot.desktopEntry(name)
        if (hidden.hides(player, identity, desktopEntry) || hidden.hidesApp(player) || hidden.hidesApp(desktopEntry)) return
        seen.see(SeenKind.PLAYERS, listOf(desktopEntry, player, identity))
    }

    private val shared: Flow<Unit> by lazy {
        busSignals().shareIn(scope, SharingStarted.WhileSubscribed(stopTimeoutMillis = SIGNALS_LINGER_MS))
    }

    override fun changes(): Flow<Unit> = shared

    private fun busSignals(): Flow<Unit> = callbackFlow {
        val bus = connect()
        val handlers = try {
            val properties = DBusMatchRuleBuilder.create().withType(Properties.PropertiesChanged::class.java)
                .withPath(MPRIS_PATH).withArg0123(0, PLAYER_INTERFACE).build()
            val names = DBusMatchRuleBuilder.create().withType(DBus.NameOwnerChanged::class.java)
                .withArg0Namespace(MPRIS_PREFIX.removeSuffix(".")).build()
            listOf(
                bus.addSigHandler<Properties.PropertiesChanged>(properties) { if (changesTrack(it.propertiesChanged.keys)) trySend(Unit) },
                bus.addSigHandler<DBus.NameOwnerChanged>(names) { trySend(Unit) },
            )
        } catch (e: Exception) {
            bus.close()
            throw e
        }
        signalsRetry.reset()
        awaitClose {
            handlers.forEach(AutoCloseable::close)
            bus.close()
        }
    }.retriedOnFailure().flowOn(Dispatchers.IO)

    private fun Flow<Unit>.retriedOnFailure(): Flow<Unit> {
        var logged: String? = null
        return retryWhen { failure, _ ->
            if (failure !is Exception) return@retryWhen false
            if (failure.toString() != logged) log.warn("desktop_mpris_signals_failed", cause = failure)
            logged = failure.toString()
            delay(signalsRetry.next())
            true
        }
    }
}

// MPRIS leaves Position out of PropertiesChanged, but players still send Rate, CanSeek and the like.
internal fun changesTrack(properties: Set<String>) = properties.any { it in TRACK_PROPERTIES }

private class BusSnapshot(private val bus: DBusConnection) {
    private val statuses = mutableMapOf<String, String?>()
    private val metadata = mutableMapOf<String, TrackMeta?>()
    private val identities = mutableMapOf<String, String?>()
    private val desktopEntries = mutableMapOf<String, String?>()

    fun status(name: String): String? = statuses.getOrPut(name) { property(name, "PlaybackStatus") as? String }

    fun volume(name: String): Double? = property(name, "Volume") as? Double

    fun identity(name: String): String? = identities.getOrPut(name) { property(name, "Identity", ROOT_INTERFACE) as? String }

    fun desktopEntry(name: String): String? = desktopEntries.getOrPut(name) { property(name, "DesktopEntry", ROOT_INTERFACE) as? String }

    fun shown(name: String, config: Config): Boolean =
        mprisShown(name.removePrefix(MPRIS_PREFIX), identity(name), desktopEntry(name), metadata(name)?.url, config)

    fun metadata(name: String): TrackMeta? = metadata.getOrPut(name) {
        property(name, "Metadata")?.let { trackMeta((it as? Map<*, *>).orEmpty()) }
    }

    fun track(name: String, hidden: HideRules): Media? {
        val status = status(name)?.takeIf(::isActive) ?: return null
        return mprisMedia(name.removePrefix(MPRIS_PREFIX), status, metadata(name) ?: return null, hidden)
    }

    fun position(name: String) = positionMs(property(name, "Position"))?.milliseconds?.toJavaDuration()

    private fun property(name: String, property: String, iface: String = PLAYER_INTERFACE): Any? = try {
        bus.getRemoteObject(name, MPRIS_PATH, Properties::class.java, false).Get<Any>(iface, property)
    } catch (_: DBusExecutionException) {
        null
    }
}

internal data class TrackMeta(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val artUrl: String? = null,
    val url: String? = null,
    val lengthUs: Long? = null,
    val browserPid: Int? = null,
)

internal fun trackMeta(metadata: Map<*, *>): TrackMeta {
    fun value(key: String) = metadata[key]
    fun string(key: String) = (value(key) as? String)?.takeIf { it.isNotEmpty() }
    return TrackMeta(
        title = string("xesam:title"),
        artist = joinArtist(value("xesam:artist")),
        album = string("xesam:album")?.takeUnless(::isSiteAddress),
        artUrl = string("mpris:artUrl"),
        url = string("xesam:url"),
        lengthUs = microseconds(value("mpris:length")),
        browserPid = value("kde:pid") as? Int,
    )
}

// plasma-browser-integration fills the album of a page without Media Session data with its origin.
private fun isSiteAddress(album: String) = album.startsWith("https://") || album.startsWith("http://")

private fun joinArtist(value: Any?): String? = when (value) {
    is String -> value
    is List<*> -> value.filterIsInstance<String>().joinToString(", ")
    is Array<*> -> value.filterIsInstance<String>().joinToString(", ")
    else -> null
}?.takeIf { it.isNotEmpty() }

// Chromium reports a live stream's infinite duration as the largest int64.
private fun microseconds(value: Any?): Long? = when (value) {
    is Long -> value
    is UInt64 -> value.value().takeIf { it.bitLength() < Long.SIZE_BITS }?.toLong()
    else -> null
}?.takeIf { it != Long.MAX_VALUE }

// plasma-browser-integration publishes every playing <video>, including a muted autoplay
// loop on a landing page, and reports it with Volume 0.
internal fun isMuted(volume: Double?) = volume == 0.0

private fun isActive(status: String?) = !status.isNullOrEmpty() && status != STOPPED

internal fun mprisMedia(player: String, status: String?, meta: TrackMeta, hidden: HideRules): Media? {
    val title = meta.title ?: return null
    if (!isActive(status) || hidden.hides(player, title, meta.artist, meta.album, meta.url)) return null
    return Media(
        kind = mediaKind(player, meta),
        playing = status == PLAYING,
        title = title,
        artist = meta.artist.orEmpty(),
        album = meta.album.orEmpty(),
        url = meta.url.orEmpty(),
        art_url = meta.artUrl?.takeIf { it.startsWith("https://") }.orEmpty(),
        player = player,
        length = meta.lengthUs?.takeIf { it > 0 }?.div(MICROS_PER_MILLI)?.milliseconds?.toJavaDuration(),
    )
}

internal fun positionMs(position: Any?): Long? = (position as? Long)?.takeIf { it >= 0 }?.div(MICROS_PER_MILLI)

private fun mediaKind(player: String, meta: TrackMeta): MediaKind {
    val url = meta.url.orEmpty().lowercase()
    return when {
        isVideoSite(url) -> MediaKind.MEDIA_KIND_VIDEO
        url.startsWith("file://") && VIDEO_EXTENSIONS.any(url::endsWith) -> MediaKind.MEDIA_KIND_VIDEO
        meta.album != null || isMprisMusicPlayer(player) -> MediaKind.MEDIA_KIND_MUSIC
        else -> MediaKind.MEDIA_KIND_UNSPECIFIED
    }
}

// playerctld re-publishes the last active player under its own name, and a phone mirror
// publishes what plays on a paired phone, which has its own card.
internal fun playerNames(all: List<String>): List<String> =
    all.filter { name -> name.startsWith(MPRIS_PREFIX) && name != PLAYERCTLD && PHONE_MIRRORS.none(name::startsWith) }

// plasma-browser-integration re-publishes the browser's playing tab with its URL and
// channel; the browser's own entry for the same process has neither.
internal fun dropMirroredBrowser(names: List<String>, browserPid: () -> Int?): List<String> {
    if (PLASMA_BROWSER !in names) return names
    val pid = browserPid()?.takeIf { it > 0 }?.toString() ?: return names
    return names.filterNot { name ->
        val instance = name.removePrefix(MPRIS_PREFIX).substringAfter(BROWSER_INSTANCE, missingDelimiterValue = "")
        DIGIT_RUNS.findAll(instance).any { it.value == pid }
    }
}

// An Electron app publishes as "chromium.instanceN" and names itself only in Identity and DesktopEntry.
internal fun mprisShown(player: String, identity: String?, desktopEntry: String?, url: String?, config: Config): Boolean {
    val name = player.replace(INSTANCE_SUFFIX, "")
    val known = isKnownPlayer(name, identity, desktopEntry, desktopEntry?.substringAfterLast('.'))
    if (known) return !config.players_off.containsAnyIgnoreCase(name, identity, desktopEntry)
    return config.players.any { playerMatches(it, player) } || isMediaSite(url)
}

// A running instance carries a ".instanceN" suffix the user does not know in advance.
internal fun playerMatches(want: String, identity: String): Boolean =
    want.equals(identity, ignoreCase = true) || want.equals(identity.replace(INSTANCE_SUFFIX, ""), ignoreCase = true)

internal data class MprisEntry(val name: String, val playing: Boolean, val muted: Boolean)

internal fun mprisCandidates(entries: List<MprisEntry>, players: List<String>): List<PlayerCandidate> = entries.mapNotNull { entry ->
    val rank = players.indexOfFirst { playerMatches(it, entry.name.removePrefix(MPRIS_PREFIX)) }.takeIf { it >= 0 }
    if (entry.muted && rank == null) null else PlayerCandidate(entry.name, entry.playing, rank)
}
