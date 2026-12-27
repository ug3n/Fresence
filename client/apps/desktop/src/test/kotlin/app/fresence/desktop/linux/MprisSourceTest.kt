package app.fresence.desktop.linux

import app.fresence.client.RecordingLog
import app.fresence.client.catalog.CoverResolver
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.HideRules
import app.fresence.client.collect.PlayerPick
import app.fresence.client.readVectors
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.SystemClock
import app.fresence.desktop.CheckedScope
import app.fresence.desktop.CommandValues
import app.fresence.desktop.DesktopCollector
import app.fresence.desktop.DesktopSources
import app.fresence.desktop.HiddenApps
import app.fresence.desktop.MediaVector
import app.fresence.desktop.forVector
import app.fresence.desktop.keyring.startPrivateBus
import app.fresence.desktop.tempDir
import fresence.content.v1.MediaKind
import fresence.local.v1.Config
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okhttp3.OkHttpClient
import org.freedesktop.dbus.DBusPath
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.exceptions.AddressResolvingException
import org.freedesktop.dbus.exceptions.DBusExecutionException
import org.freedesktop.dbus.interfaces.Properties
import org.freedesktop.dbus.types.UInt64
import org.freedesktop.dbus.types.Variant
import java.util.Collections
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant

@Serializable
private class BusctlValue(val type: String, val data: JsonElement) {
    fun variant(): Variant<*> = when (type) {
        "s" -> Variant(data.jsonPrimitive.content)
        "as" -> Variant(data.jsonArray.map { it.jsonPrimitive.content }, "as")
        "x" -> Variant(data.jsonPrimitive.long)
        "t" -> Variant(UInt64(data.jsonPrimitive.long))
        "i" -> Variant(data.jsonPrimitive.int)
        "o" -> Variant(DBusPath(data.jsonPrimitive.content))
        else -> error("vector value type $type is not mapped")
    }
}

@Serializable
private class TrackVector(
    val name: String,
    val player: String,
    val status: String,
    val metadata: Map<String, BusctlValue>,
    val position: BusctlValue? = null,
    @SerialName("hidden_by") val hiddenBy: String? = null,
    val media: MediaVector? = null,
) {
    val hidden get() = HideRules(listOfNotNull(hiddenBy))
    fun variants() = metadata.mapValues { it.value.variant() }
    fun values() = metadata.mapValues { it.value.variant().value }
}

@Serializable
private class BusPlayer(val name: String, val status: String? = null, val volume: Double? = null, val hidden: Boolean = false)

@Serializable
private class SelectionVector(
    val name: String,
    val bus: List<BusPlayer>,
    @SerialName("browser_pid") val browserPid: Int? = null,
    val players: List<String> = emptyList(),
    val chosen: String? = null,
)

@Serializable
private class MprisVectors(val tracks: List<TrackVector>, val selections: List<SelectionVector>)

private val vectors = readVectors<MprisVectors>("collect_mpris")
private val noon = Instant.parse("2026-10-05T12:00:00Z")

private class SteppingClock(var now: Instant = noon) : Clock {
    override fun now() = now
}

class MprisSourceTest {
    private val dir = tempDir("fresence-mpris")
    private val daemon = lazy { startPrivateBus(dir) }
    private val players = mutableListOf<FakePlayer>()
    private val busScope = CheckedScope(Dispatchers.IO)

    @AfterTest
    fun stopBus() {
        busScope.finish()
        players.forEach(FakePlayer::close)
        if (daemon.isInitialized()) daemon.value.first.destroy()
    }

    private fun connect(): DBusConnection = DBusConnectionBuilder.forAddress(daemon.value.second).withShared(false).build()

    private fun player(name: String, status: String, metadata: Map<String, Variant<*>>, positionUs: Long? = null, identity: String? = null) =
        FakePlayer(connect(), MPRIS_PREFIX + name, status, metadata, positionUs, identity).also { players += it }

    private suspend fun FakePlayer.pauseUntilSeen(signals: Channel<Unit>) = withTimeout(10.seconds) {
        while (signals.tryReceive().isFailure) {
            changed(mapOf("PlaybackStatus" to Variant("Paused")))
            delay(50)
        }
    }

    @Test
    fun `metadata becomes media as in Go`() {
        val differing = vectors.tracks.filter { v ->
            val media = mprisMedia(v.player, v.status, trackMeta(v.values()), v.hidden)
            media?.copy(position = positionMs(v.position?.variant()?.value)?.let(java.time.Duration::ofMillis)) != v.media?.forVector()
        }
        assertEquals(emptyList(), differing.map { it.name }, "vectors where the Kotlin port disagrees with Go")
    }

    @Test
    fun `a twitch or kick page is video and a live stream keeps no length`() {
        fun media(url: String, length: Long?) =
            mprisMedia("plasma-browser-integration", "Playing", TrackMeta(title = "Stream", url = url, lengthUs = length), HideRules(emptyList()))
        assertEquals(MediaKind.MEDIA_KIND_VIDEO, media("https://www.twitch.tv/jonas_runs", null)?.kind)
        assertEquals(MediaKind.MEDIA_KIND_VIDEO, media("https://kick.com/xqc", 38_407_467_000)?.kind)
        assertEquals(null, media("https://kick.com/xqc", null)?.length)
    }

    @Test
    fun `the player is chosen as the vectors say`() {
        val differing = vectors.selections.filter { v ->
            val names = dropMirroredBrowser(playerNames(v.bus.map { it.name })) { v.browserPid }
            val entries = v.bus.filter { it.name in names && it.status != null && it.status != "Stopped" && !it.hidden }
                .map { MprisEntry(it.name, it.status == "Playing", isMuted(it.volume)) }
            PlayerPick().pick(mprisCandidates(entries, v.players)) != v.chosen
        }
        assertEquals(emptyList(), differing.map { it.name }, "vectors where the choice differs")
    }

    @Test
    fun `two players keep the first choice across collects and a newcomer takes over`() = runBlocking {
        val spotify = player("spotify", "Playing", vectors.tracks.first { it.name == "spotify playing" }.variants())
        val source = MprisSource(busScope, ::connect)
        suspend fun shown() = source.media(Config(), HideRules(emptyList()), HiddenApps.NONE)?.player

        assertEquals("spotify", shown())
        val elisa = player("elisa", "Playing", spotify.metadata + mapOf("xesam:title" to Variant("Other song")), identity = "Elisa")
        assertEquals("elisa", shown())
        assertEquals("elisa", shown())
        elisa.status = "Paused"
        assertEquals("spotify", shown())
    }

    @Test
    fun `a known player turned off in players_off is not shown`() = runBlocking {
        player("spotify", "Playing", vectors.tracks.first { it.name == "spotify playing" }.variants())
        val source = MprisSource(busScope, ::connect)

        assertEquals("spotify", source.media(Config(), HideRules(emptyList()), HiddenApps.NONE)?.player)
        assertEquals(null, source.media(Config(players_off = listOf("Spotify")), HideRules(emptyList()), HiddenApps.NONE))
    }

    @Test
    fun `a player turned off in players_off is dropped by the shown rule`() {
        val off = Config(players_off = listOf("spotify"))

        assertFalse(mprisShown("spotify", "Spotify", "spotify", null, off))
        assertFalse(mprisShown("spotify.instance12", "Spotify", null, null, off))
        assertTrue(mprisShown("elisa", "Elisa", "org.kde.elisa", null, off))
        assertTrue(mprisShown("plasma-browser-integration", "Firefox", null, "https://www.youtube.com/watch?v=1", off))
    }

    @Test
    fun `a paused player stays shown until it closes`() = runBlocking {
        val spotify = player("spotify", "Playing", vectors.tracks.first { it.name == "spotify playing" }.variants())
        val source = MprisSource(busScope, ::connect)
        suspend fun shown() = source.media(Config(), HideRules(emptyList()), HiddenApps.NONE)

        assertEquals(true, shown()?.playing)
        spotify.status = "Paused"
        assertEquals(false, shown()?.playing)
        spotify.close()
        assertEquals(null, shown())
    }

    @Test
    fun `players on the bus read as in Go`() = runBlocking {
        val clock = SteppingClock()
        val differing = vectors.tracks.filter { v ->
            player(v.player, "Playing", v.variants(), v.position?.variant()?.value as? Long).use {
                val source = MprisSource(busScope, ::connect, clock)
                source.media(Config(players = listOf(v.player)), v.hidden, HiddenApps.NONE)
                it.status = v.status
                val media = source.media(Config(players = listOf(v.player)), v.hidden, HiddenApps.NONE)
                media != v.media?.forVector()?.let { it.copy(position_at = it.position?.let { clock.now.toJavaInstant() }) }
            }
        }
        assertEquals(emptyList(), differing.map { it.name }, "vectors where the bus reading disagrees with Go")
    }

    @Test
    fun `a playing position holds still between polls and only properties are read`() = runBlocking {
        val clock = SteppingClock()
        val spotify = player("spotify", "Playing", vectors.tracks.first { it.name == "spotify playing" }.variants(), positionUs = 10_000_000)
        val source = MprisSource(busScope, ::connect, clock)

        val first = source.media(Config(), HideRules(emptyList()), HiddenApps.NONE)
        clock.now = noon + 5.seconds
        spotify.positionUs = 15_400_000
        val held = source.media(Config(), HideRules(emptyList()), HiddenApps.NONE)
        clock.now = noon + 10.seconds
        spotify.positionUs = 60_000_000
        val seeked = source.media(Config(), HideRules(emptyList()), HiddenApps.NONE)

        assertEquals(10_000L to noon.toJavaInstant(), first?.position?.toMillis() to first?.position_at)
        assertEquals(first, held)
        assertEquals(60_000L to (noon + 10.seconds).toJavaInstant(), seeked?.position?.toMillis() to seeked?.position_at)
        assertEquals(setOf("Get"), spotify.methods.toSet())
    }

    @Test
    fun `a chat app plays only when asked for in players`() = runBlocking {
        player("spotify", "Playing", vectors.tracks.first { it.name == "spotify playing" }.variants())
        player("chromium.instance4827", "Playing", mapOf("xesam:title" to Variant("Смотрящая - Пачка")), identity = "Pachca")
        val source = MprisSource(busScope, ::connect)

        assertEquals("spotify", source.media(Config(), HideRules(emptyList()), HiddenApps.NONE)?.player)
        assertEquals("chromium.instance4827", source.media(Config(players = listOf("chromium")), HideRules(emptyList()), HiddenApps.NONE)?.player)
    }

    @Test
    fun `a player is shown when it is a music app, asked for in players or plays a known site`() {
        assertTrue(mprisShown("spotify", "Spotify", "spotify", null, Config()))
        assertTrue(mprisShown("chromium.instance4827", "Elisa", "org.kde.elisa", null, Config()))
        assertTrue(mprisShown("plasma-browser-integration", "Firefox", null, "https://www.youtube.com/watch?v=1", Config()))
        assertTrue(mprisShown("vlc", "VLC media player", "vlc", "file:///home/me/holiday.mkv", Config(players = listOf("vlc"))))

        assertFalse(mprisShown("vlc", "VLC media player", "vlc", "file:///home/me/holiday.mkv", Config()))
        assertFalse(mprisShown("firefox.instance_1_23", "Mozilla Firefox", "firefox", null, Config()))
        assertFalse(mprisShown("plasma-browser-integration", "Firefox", null, "https://www.example-tube.com/v/1", Config()))
    }

    @Test
    fun `a song a linked phone mirrors onto the bus is not taken for this computer's`() = runBlocking {
        val song = vectors.tracks.first { it.name == "spotify playing" }.variants()
        listOf("kdeconnect.mpris_000001", "iitools_com_spotify_music").forEach { player(it, "Playing", song, identity = "Spotify") }

        assertEquals(null, MprisSource(busScope, ::connect).media(Config(), HideRules(emptyList()), HiddenApps.NONE)?.player)
    }

    @Test
    fun `a browser tab playing twitch or kick is shown`() {
        assertTrue(mprisShown("chromium.instance4242", "Chromium", "chromium", "https://www.twitch.tv/jonas_runs", Config()))
        assertTrue(mprisShown("plasma-browser-integration", "Firefox", null, "https://kick.com/ilya_plays", Config()))
    }

    @Test
    fun `a track change or a player coming signals, a position or another interface does not`() = runBlocking {
        val spotify = player("spotify", "Playing", vectors.tracks.first { it.name == "spotify playing" }.variants())
        val signals = Channel<Unit>(Channel.UNLIMITED)
        val watching = launch(Dispatchers.IO) { MprisSource(busScope, ::connect).changes().collect { signals.send(it) } }
        try {
            spotify.pauseUntilSeen(signals)
            delay(300)
            while (signals.tryReceive().isSuccess) continue

            spotify.changed(mapOf("Rate" to Variant(1.0), "CanSeek" to Variant(true)))
            spotify.changed(mapOf("PlaybackStatus" to Variant("Playing")), interfaceName = "org.mpris.MediaPlayer2")
            spotify.changed(mapOf("Metadata" to Variant(spotify.metadata, "a{sv}")))
            withTimeout(5.seconds) { signals.receive() }
            delay(300)
            assertTrue(signals.tryReceive().isFailure, "a change outside the track signaled")

            player("vlc", "Playing", spotify.metadata)
            withTimeout(5.seconds) { signals.receive() }
        } finally {
            watching.cancel()
        }
    }

    @Test
    fun `a missing session bus is no uncaught failure and signals come once it is there`() = runBlocking {
        val log = RecordingLog("desktop")
        val missing = AtomicInteger(3)
        val source = MprisSource(
            busScope,
            { if (missing.getAndDecrement() > 0) throw AddressResolvingException("no session bus") else connect() },
            signalsRetry = Backoff(1.milliseconds, 1.milliseconds, jitter = false),
            log = log,
        )
        val spotify = player("spotify", "Playing", vectors.tracks.first { it.name == "spotify playing" }.variants())
        val signals = Channel<Unit>(Channel.UNLIMITED)
        val watching = launch(Dispatchers.IO) { source.changes().collect { signals.send(it) } }
        try {
            spotify.pauseUntilSeen(signals)
        } finally {
            watching.cancel()
        }
        assertEquals(1, log.count("desktop_mpris_signals_failed"))
    }

    @Test
    fun `media changes keep one bus connection across collects`() = runBlocking {
        player("spotify", "Playing", vectors.tracks.first { it.name == "spotify playing" }.variants())
        val connections = AtomicInteger()
        val source = MprisSource(busScope, {
            connections.incrementAndGet()
            connect()
        })

        repeat(3) {
            val watching = launch(Dispatchers.IO) { source.changes().collect {} }
            delay(200)
            watching.cancelAndJoin()
        }

        assertEquals(1, connections.get(), "every collect opened its own bus connection")
    }

    @Test
    fun `a music track without art gets a searched cover and a youtube clip its frame`() = runBlocking {
        val scope = CheckedScope()
        val log = RecordingLog("collect")
        val searches = Collections.synchronizedList(mutableListOf<String>())
        val covers = CoverResolver(
            CoreEnv(scope, CoreDispatchers.Default, SystemClock, log),
            OkHttpClient(),
            searches = listOf { _, query ->
                searches += "${query.artist} - ${query.title}"
                "https://covers.invalid/cover.jpg"
            },
            floor = Duration.ZERO,
        )
        val collector = DesktopCollector(
            sources = DesktopSources(media = MprisSource(busScope, ::connect)),
            commands = CommandValues(scope, log, onChanged = {}),
            covers = covers,
            log = log,
        )
        val config = CollectRequest(Config(), null, true, setOf("media"))
        val track = vectors.tracks.first { it.name == "spotify without an album is music" }
        val spotify = player("spotify", "Playing", track.variants() - "mpris:artUrl")
        try {
            val art = withTimeout(10.seconds) {
                var art: String? = null
                while (art == null) {
                    art = collector.collect(config)["media"]?.media?.art_url?.takeIf { it.isNotEmpty() }
                    if (art == null) delay(20)
                }
                art
            }
            assertEquals("https://covers.invalid/cover.jpg", art)
            assertEquals(listOf("Daft Punk - One More Time"), searches.toList())

            spotify.close()
            player("chromium", "Playing", vectors.tracks.first { it.name == "youtube in a browser is video" }.variants())
            assertEquals("https://i.ytimg.com/vi/9-2CSJC114k/mqdefault.jpg", collector.collect(config)["media"]?.media?.art_url?.takeIf { it.isNotEmpty() })
            assertEquals(1, searches.size)
        } finally {
            scope.finish()
        }
    }
}

internal class FakePlayer(
    private val connection: DBusConnection,
    name: String,
    @Volatile var status: String,
    @Volatile var metadata: Map<String, Variant<*>>,
    @Volatile var positionUs: Long?,
    private val identity: String? = null,
) : AutoCloseable {
    val methods: MutableList<String> = Collections.synchronizedList(mutableListOf())

    private val properties = object : Properties {
        override fun getObjectPath() = "/org/mpris/MediaPlayer2"

        @Suppress("UNCHECKED_CAST")
        override fun <A : Any?> Get(interfaceName: String, propertyName: String): A {
            methods += "Get"
            return when (propertyName) {
                "PlaybackStatus" -> Variant(status)
                "Metadata" -> Variant(metadata, "a{sv}")
                "Position" -> Variant(positionUs ?: throw DBusExecutionException("Position is not supported"))
                "Identity" -> Variant(identity ?: throw DBusExecutionException("no identity"))
                else -> throw DBusExecutionException("no property $propertyName")
            } as A
        }

        override fun <A : Any?> Set(interfaceName: String, propertyName: String, value: A) {
            methods += "Set"
        }

        override fun GetAll(interfaceName: String): Map<String, Variant<*>> {
            methods += "GetAll"
            return emptyMap()
        }
    }

    init {
        connection.exportObject(properties.objectPath, properties)
        connection.requestBusName(name)
    }

    fun changed(values: Map<String, Variant<*>>, interfaceName: String = "org.mpris.MediaPlayer2.Player") =
        connection.sendMessage(Properties.PropertiesChanged(properties.objectPath, interfaceName, values, emptyList()))

    override fun close() {
        if (connection.isConnected) connection.close()
    }
}
