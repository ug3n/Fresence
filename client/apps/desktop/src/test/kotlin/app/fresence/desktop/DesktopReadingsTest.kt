package app.fresence.desktop

import app.fresence.client.RecordingLog
import app.fresence.client.collect.CollectRequest
import fresence.content.v1.Battery
import fresence.content.v1.Element
import fresence.content.v1.Game
import fresence.content.v1.HideSettings
import fresence.content.v1.Load
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.local.v1.Command
import fresence.local.v1.Config
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import java.time.ZoneOffset
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val noon = Instant.parse("2026-10-05T12:00:00Z")

private class NoonClock : Clock {
    override fun now() = noon
}

private class CountingSystem : SystemSource {
    val reads = mutableListOf<String>()

    override suspend fun reading(id: String): Element? {
        reads += id
        return when (id) {
            "cpu" -> Element(id = id, load = Load(fraction = 0.25f))
            "battery" -> Element(id = id, battery = Battery(level = 0.5f))
            else -> null
        }
    }
}

class DesktopReadingsTest {
    private val scope = CheckedScope()
    private val http = HttpClient(OkHttp)
    private val log = RecordingLog("readings")

    @AfterTest
    fun stop() {
        scope.finish()
        http.close()
    }

    private fun collector(sources: DesktopSources, commands: CommandValues = CommandValues(scope, log, onChanged = {})) = DesktopCollector(
        sources = sources,
        commands = commands,
        covers = null,
        log = log,
        clock = NoonClock(),
        zone = { ZoneOffset.ofHours(5) },
    )

    private fun request(vararg wanted: String, present: Boolean = true, hide: HideSettings? = null, config: Config = Config()) =
        CollectRequest(config, hide, present, wanted.toSet())

    @Test
    fun realSourcesAndACommandFillTypedReadings() = runBlocking<Unit> {
        val refreshed = AtomicInteger()
        val collector = collector(
            desktopSources(http, scope, log, tempDir("steam-art"), helper = null),
            CommandValues(scope, log, onChanged = { refreshed.incrementAndGet() }),
        )
        val config = Config(commands = listOf(Command(id = "mood", command = "echo fine", interval_s = 30)))

        collector.collect(request("uptime", "cmd_mood", "time_zone", config = config))
        withTimeout(10.seconds) {
            while (refreshed.get() == 0) delay(20)
        }
        val readings = collector.collect(request("uptime", "cmd_mood", "time_zone", config = config))

        assertNotNull(readings["uptime"]?.uptime?.since)
        assertEquals("fine", readings["cmd_mood"]?.value_?.text?.text)
        assertNotNull(readings["time_zone"]?.time_zone)
    }

    @Test
    fun `a reading no card references is not collected`() = runBlocking<Unit> {
        val system = CountingSystem()
        var windowReads = 0
        var mediaReads = 0
        var gameReads = 0
        val sources = DesktopSources(
            system = system,
            window = {
                windowReads++
                ForegroundWindow("Inbox", "Firefox")
            },
            media = { _, _, _ ->
                mediaReads++
                null
            },
            games = listOf(
                GameSource {
                    gameReads++
                    null
                },
            ),
        )

        val readings = collector(sources).collect(request("cpu"))

        assertEquals(listOf("cpu"), system.reads)
        assertEquals(setOf("cpu"), readings.bodies.keys.map { it.value }.toSet())
        assertEquals(0.25f, readings["cpu"]?.load?.fraction)
        assertEquals(listOf(0, 0, 0), listOf(windowReads, mediaReads, gameReads))
    }

    @Test
    fun `media game and app come back as typed bodies and hide rules drop them`() = runBlocking<Unit> {
        val sources = DesktopSources(
            window = { ForegroundWindow("payroll.xlsx - Calc", "Calc") },
            media = { _, _, _ ->
                Media(
                    kind = MediaKind.MEDIA_KIND_MUSIC,
                    playing = true,
                    title = "Song",
                    artist = "Band",
                    position = java.time.Duration.ofSeconds(5),
                    position_at = java.time.Instant.parse(noon.toString()),
                )
            },
            games = listOf(GameSource { Game(name = "Secret Game", started_at = java.time.Instant.parse(noon.toString())) }),
        )

        val all = collector(sources).collect(request("app", "media", "game"))
        assertEquals("Calc", all["app"]?.app?.name)
        assertEquals("Song", all["media"]?.media?.title)
        assertEquals(5_000L, all["media"]?.media?.position?.toMillis())
        assertEquals("Secret Game", all["game"]?.game?.name)

        val hidden = collector(sources).collect(request("app", "media", "game", hide = HideSettings(rules = listOf("payroll", "secret"))))
        assertNull(hidden["app"])
        assertNull(hidden["game"])
        assertNotNull(hidden["media"])
    }

    @Test
    fun `a finished track is recent once nothing plays`() = runBlocking<Unit> {
        var playing: Media? = Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "One", artist = "Band")
        val collector = collector(DesktopSources(media = { _, _, _ -> playing }))

        collector.collect(request("media"))
        playing = null
        val readings = collector.collect(request("media"))

        assertEquals(listOf("One"), readings["media"]?.media?.recent?.map { it.title })
        assertEquals("", readings["media"]?.media?.title)
    }

    @Test
    fun `the time zone is read only while the user is present`() = runBlocking<Unit> {
        val collector = collector(DesktopSources())

        assertEquals(5 * 3600, collector.collect(request("time_zone", present = true))["time_zone"]?.time_zone?.utc_offset_s)
        assertNull(collector.collect(request("time_zone", present = false))["time_zone"])
    }

    @Test
    fun `a command of config pb is an element named cmd with its id`() = runTest {
        val commands = CommandValues(backgroundScope, log, onChanged = {}, run = { _, _ -> CommandValue(text = "42", subtext = "files") })
        val config = Config(commands = listOf(Command(id = "files", command = "echo 42", interval_s = 30)))
        val collector = collector(DesktopSources(), commands)

        collector.collect(request("cmd_files", config = config))
        runCurrent()
        val element = assertNotNull(collector.collect(request("cmd_files", config = config))["cmd_files"])

        assertEquals("42", element.value_?.text?.text)
        assertEquals("files", element.value_?.text?.subtext)
        assertNull(collector.collect(request("battery", config = config))["cmd_files"])
    }
}
