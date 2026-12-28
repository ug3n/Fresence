package app.fresence.platform.collect

import app.fresence.client.RecordingLog
import app.fresence.client.collect.BatteryReading
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.SleepReading
import app.fresence.client.collect.StepsReading
import app.fresence.platform.perf.SourceMeter
import fresence.content.v1.Accessory
import fresence.content.v1.Dnd
import fresence.content.v1.Element
import fresence.content.v1.Game
import fresence.content.v1.GameSource
import fresence.content.v1.HideSettings
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.local.v1.Config
import kotlinx.coroutines.test.runTest
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private val noon = Instant.parse("2026-10-05T12:00:00Z")

private class NoonClock : Clock {
    override fun now() = noon
}

private const val FIREFOX = "org.mozilla.firefox"

private class Calls : SourceMeter {
    val measured = mutableListOf<String>()

    override fun cpuNanos() = 0L

    override fun spent(source: String, cpuNanos: Long) {
        measured += source
    }

    val read = mutableListOf<String>()
    var stoppedSteps = 0
    var foreground = Foreground(app = "Firefox", packageName = FIREFOX, game = null)
    var dnd: Dnd? = Dnd()
    var media: Media? = Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "Song", artist = "Band", player = "com.spotify.music")

    fun sources() = AndroidSources(
        battery = {
            read += "battery"
            BatteryReading(80, charging = true)
        },
        stopSteps = { stoppedSteps++ },
        steps = {
            read += "steps"
            StepsReading(4_000, listOf(0, 1_000, 3_000))
        },
        stopSleep = {},
        sleep = {
            read += "sleep"
            SleepReading(450, listOf(0, 420))
        },
        dnd = {
            read += "dnd"
            dnd
        },
        foreground = {
            read += "foreground"
            foreground
        },
        gameArt = { null },
        accessories = { ids ->
            read += ids
            ids.map { Element(id = it, accessory = Accessory(name = "Studio")) }
        },
        music = { _, hidden ->
            read += "music"
            media?.takeUnless { hidden.hidesMedia(it) }
        },
    )
}

class AndroidReadingsTest {
    private val calls = Calls()
    private val readings = AndroidReadings(calls.sources(), RecordingLog("android"), calls, NoonClock()) { TimeZone.of("Asia/Yekaterinburg") }

    private fun request(vararg wanted: String, present: Boolean = true, hide: HideSettings? = null, config: Config = Config(shown_apps = listOf(FIREFOX))) =
        CollectRequest(config, hide, present, wanted.toSet())

    @Test
    fun `a reading no card references is not collected`() = runTest {
        val result = readings.collect(request("battery"))

        assertEquals(listOf("battery"), calls.read)
        assertEquals(setOf("battery"), result.bodies.keys.map { it.value }.toSet())
        assertEquals(1, calls.stoppedSteps, "the step counter stays off while no card shows steps")
    }

    @Test
    fun `only the accessories a card lists are read`() = runTest {
        val listed = "accessory:a1:battery"

        assertEquals(setOf(listed), readings.collect(request(listed)).bodies.keys.map { it.value }.toSet())
        assertEquals(listOf(listed), calls.read)

        readings.collect(request("dnd"))
        assertEquals(listOf(listed, "dnd"), calls.read)
    }

    @Test
    fun `numbers are raw and typed`() = runTest {
        val result = readings.collect(request("battery", "steps", "sleep", "dnd"))

        assertEquals(0.8f, result["battery"]?.battery?.level)
        assertEquals(true, result["battery"]?.battery?.charging)
        assertEquals(4_000, result["steps"]?.steps?.count)
        assertEquals(10_000, result["steps"]?.steps?.goal)
        assertEquals(listOf(0, 1_000, 3_000), result["steps"]?.steps?.per_hour)
        assertEquals(450 * 60L, result["sleep"]?.sleep?.duration?.seconds)
        assertEquals(listOf(0, 420), result["sleep"]?.sleep?.past_minutes)
        assertEquals(true, result["dnd"] != null)
        assertEquals(0, calls.stoppedSteps)
    }

    @Test
    fun `the time zone is read only while the user is present`() = runTest {
        val away = readings.collect(request("time_zone", present = false))

        assertEquals(emptyList(), calls.read)
        assertEquals(0, away.bodies.size)
        val here = readings.collect(request("app", "time_zone"))
        assertEquals("Firefox", here["app"]?.app?.name)
        assertEquals(5 * 3600, here["time_zone"]?.time_zone?.utc_offset_s)
    }

    @Test
    fun `hide rules drop an app and a player`() = runTest {
        val result = readings.collect(request("app", "media", hide = HideSettings(rules = listOf("firefox"), apps = listOf("com.spotify.music"))))

        assertNull(result["app"])
        assertEquals("", result["media"]?.media?.title)
    }

    @Test
    fun `nothing playing is an empty media element, not a missing one`() = runTest {
        calls.media = null

        val media = readings.collect(request("media"))["media"]?.media

        assertNotNull(media)
        assertEquals("", media.title)
    }

    @Test
    fun `dnd is an element only while it is on`() = runTest {
        calls.dnd = null
        assertNull(readings.collect(request("dnd"))["dnd"])

        calls.dnd = Dnd()
        assertNotNull(readings.collect(request("dnd"))["dnd"]?.dnd)
    }

    @Test
    fun `a finished track is a media element with only recent`() = runTest {
        readings.collect(request("media"))
        calls.media = null

        val media = readings.collect(request("media"))["media"]?.media

        assertEquals(listOf("Song"), media?.recent?.map { it.title })
        assertEquals("", media?.title)
    }

    @Test
    fun `a game on screen becomes a game element with its session`() = runTest {
        calls.foreground = Foreground(
            app = "Chess",
            packageName = "com.chess",
            game = Game(name = "Chess", source = GameSource.GAME_SOURCE_ANDROID, id = "com.chess", started_at = noon.toJavaInstant()),
        )

        val result = readings.collect(request("game"))

        assertEquals("Chess", result["game"]?.game?.name)
        assertEquals("com.chess", result["game"]?.game?.id)
    }

    @Test
    fun `an open app goes out only once the owner chose it and a game needs no choice`() = runTest {
        calls.foreground = Foreground(
            app = "Chess",
            packageName = "com.chess",
            game = Game(name = "Chess", source = GameSource.GAME_SOURCE_ANDROID, id = "com.chess", started_at = noon.toJavaInstant()),
        )

        val unchosen = readings.collect(request("app", "game", config = Config()))
        val chosen = readings.collect(request("app", config = Config(shown_apps = listOf("com.chess"))))

        assertNull(unchosen["app"])
        assertEquals("Chess", unchosen["game"]?.game?.name)
        assertEquals("Chess", chosen["app"]?.app?.name)
    }
}
