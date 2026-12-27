package app.fresence.desktop

import app.fresence.client.RecordingLog
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.HideRules
import app.fresence.client.collect.PlayerPick
import app.fresence.desktop.linux.parseActiveWindow
import app.fresence.desktop.windows.smtcMedia
import app.fresence.protocol.HelperApp
import app.fresence.protocol.HelperMediaSession
import fresence.content.v1.Element
import fresence.content.v1.Game
import fresence.content.v1.HideSettings
import fresence.content.v1.Load
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.local.v1.Config
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import java.io.IOException
import java.time.ZoneOffset
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private val noon = Instant.parse("2026-10-05T12:00:00Z")

private const val FIREFOX_ID = "{6D809377-6AF0-444B-8957-A3773F02200E}\\Mozilla Firefox\\firefox.exe"
private const val FIREFOX_EXE = "C:\\Program Files\\Mozilla Firefox\\firefox.exe"

private class FixedClock(var now: Instant) : Clock {
    override fun now() = now
}

class DesktopCollectorTest {
    private val scope = CheckedScope()
    private val http = HttpClient(OkHttp)
    private val log = RecordingLog("collect")
    private val clock = FixedClock(noon)

    @AfterTest
    fun stop() {
        scope.finish()
        http.close()
    }

    private fun collector(sources: DesktopSources) = DesktopCollector(
        sources = sources,
        commands = CommandValues(scope, log, onChanged = {}),
        covers = null,
        log = log,
        clock = clock,
        zone = { ZoneOffset.ofHours(5) },
    )

    @Test
    fun `kotlin sources are hidden like go hides them`() = runTest {
        val sources = DesktopSources(
            system = { id -> Element(id = id, load = Load(fraction = 0.5f)) },
            window = { ForegroundWindow("payroll.xlsx - LibreOffice Calc", "LibreOffice Calc") },
            media = { _, hidden, _ -> Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "Song").takeUnless { hidden.hides(it.title) } },
            games = listOf(GameSource { Game(name = "Secret Game", started_at = noon.toJavaInstant()) }),
        )
        val config = CollectRequest(Config(), HideSettings(rules = listOf("libreoffice", "secret")), true, setOf("app", "cpu", "game", "media"))

        val state = collector(sources).collect(config)

        assertEquals(setOf("cpu", "media"), state.bodies.keys.map { it.value }.toSet())
        assertNull(state["game"]?.game)
        assertEquals("Song", state["media"]?.media?.title)
    }

    private fun running(name: String, since: Duration) = GameSource { Game(name = name, started_at = (noon - since).toJavaInstant()) }

    private suspend fun shownGame(vararg games: GameSource, hide: HideSettings? = null) =
        collector(DesktopSources(games = games.toList())).collect(CollectRequest(Config(), hide, true, setOf("game")))["game"]?.game?.name

    @Test
    fun `the running game with the latest start wins whichever launcher is listed first`() = runTest {
        val older = running("Older", 90.minutes)
        val newer = running("Newer", 10.minutes)

        assertEquals("Newer", shownGame(older, newer))
        assertEquals("Newer", shownGame(newer, older))
    }

    @Test
    fun `a launcher that runs nothing or fails leaves the game of another`() = runTest {
        val broken = GameSource { error("no manifest") }
        val idle = GameSource { null }

        assertEquals("Older", shownGame(broken, idle, running("Older", 90.minutes)))
        assertEquals(1, log.count("collect_source_failed"))
    }

    @Test
    fun `a hidden game does not take the place of a shown one`() = runTest {
        val shown = running("Older", 90.minutes)
        val secret = running("Secret Game", 10.minutes)

        assertEquals("Older", shownGame(shown, secret, hide = HideSettings(rules = listOf("secret"))))
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun `a media change reaches the core only while the card shows media`() = runTest {
        val changes = MutableSharedFlow<Unit>()
        val source = object : MediaSource {
            override suspend fun media(config: Config, hidden: HideRules, hiddenApps: HiddenApps) = null
            override fun changes() = changes
        }
        val collector = collector(DesktopSources(media = source))
        val seen = mutableListOf<Unit>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { collector.mediaChanges.toList(seen) }

        collector.collect(CollectRequest(Config(), null, true, setOf("cpu")))
        changes.emit(Unit)
        collector.collect(CollectRequest(Config(), null, true, setOf("media")))
        changes.emit(Unit)

        assertEquals(1, seen.size)
    }

    @Test
    fun `no focused window keeps the last one`() = runTest {
        var window = ForegroundWindow("notes.md - Visual Studio Code", "Visual Studio Code")
        val collector = collector(DesktopSources(window = { window }))
        val config = CollectRequest(Config(), null, true, setOf("app"))
        val docs = "Visual Studio Code"

        assertEquals(docs, collector.collect(config)["app"]?.app?.name)
        window = ForegroundWindow("", "")
        assertEquals(docs, collector.collect(config)["app"]?.app?.name)
    }

    @Test
    fun `a word in the window title does not hide the open app`() = runTest {
        val window = ForegroundWindow("Tinder | Dating - Google Chrome", "Google Chrome")
        val request = CollectRequest(Config(), HideSettings(rules = listOf("tinder")), true, setOf("app"))

        val state = collector(DesktopSources(window = { window })).collect(request)

        assertEquals("Google Chrome", state["app"]?.app?.name)
    }

    @Test
    fun `a rule on the old name of a window still hides it after its desktop entry renames it`() = runTest {
        suspend fun shown(windowClass: String, desktopName: String, rule: String): String? {
            val window = parseActiveWindow("""{"class": "$windowClass", "title": "notes"}""").copy(app = desktopName)
            val request = CollectRequest(Config(), HideSettings(rules = listOf(rule)), true, setOf("app"))
            return collector(DesktopSources(window = { window })).collect(request)["app"]?.app?.name
        }

        assertNull(shown("org.gnome.TextEditor", "Text Editor", rule = "TextEditor"))
        assertNull(shown("code-insiders", "Code - Insiders", rule = "VS Code"))
        assertEquals("Text Editor", shown("org.gnome.TextEditor", "Text Editor", rule = "payroll"))
    }

    @Test
    fun `kotlin media and games carry their history`() = runTest {
        var song = "first"
        val sources = DesktopSources(
            media = { _, _, _ -> Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = song, artist = "x") },
            games = listOf(GameSource { Game(name = "Doom", started_at = noon.toJavaInstant()) }),
        )
        val config = CollectRequest(Config(), null, true, setOf("media", "game"))
        val collector = collector(sources)

        collector.collect(config)
        song = "second"
        clock.now = noon + 3.minutes
        val state = collector.collect(config)

        assertEquals(listOf("first"), state["media"]?.media?.recent?.map { it.title })
        assertEquals(listOf("Doom"), state["game"]?.game?.today?.map { it.name })
    }

    @Test
    fun `a stuck source times out once per streak`() = runTest {
        var stuck = true
        val sources = DesktopSources(system = { id -> if (stuck) awaitCancellation() else Element(id = id, load = Load(fraction = 0.5f)) })
        val config = CollectRequest(Config(), null, true, setOf("cpu"))
        val collector = collector(sources)

        collector.collect(config)
        collector.collect(config)
        assertEquals(1, log.count("collect_timeout"))
        stuck = false
        assertEquals(0.5f, collector.collect(config)["cpu"]?.load?.fraction)
        stuck = true
        collector.collect(config)
        assertEquals(2, log.count("collect_timeout"))
    }

    @Test
    fun `a media read that failed once is read again on the next collect`() = runTest {
        var failing = true
        val sources = DesktopSources(
            media = { _, _, _ ->
                if (failing) throw IOException("helper MEDIA_SESSIONS: The device is not ready.")
                Media(kind = MediaKind.MEDIA_KIND_MUSIC, playing = true, title = "Song", artist = "x")
            },
        )
        val config = CollectRequest(Config(), null, true, setOf("media"))
        val collector = collector(sources)

        assertNull(collector.collect(config)["media"])
        failing = false
        assertEquals("Song", collector.collect(config)["media"]?.media?.title)
        assertEquals(1, log.count("collect_source_failed"))
    }

    @Test
    fun `a desktop with nothing playing answers with an empty media element`() = runTest {
        val collector = collector(DesktopSources(media = { _, _, _ -> null }))

        val state = collector.collect(CollectRequest(Config(), null, true, setOf("media")))

        assertEquals(Media(), state["media"]?.media)
    }

    @Test
    fun `a failing source keeps the other values and logs once`() = runTest {
        val collector = collector(DesktopSources(system = { error("no /proc") }))
        val config = CollectRequest(Config(), null, true, setOf("battery", "time_zone"))

        assertNotNull(collector.collect(config)["time_zone"])
        collector.collect(config)
        assertEquals(1, log.count("collect_source_failed"))
    }

    @Test
    fun `a hidden app drops its window and its media`() = runTest {
        var window = ForegroundWindow("Inbox", "Firefox", exe = FIREFOX_EXE)
        val handed = mutableListOf<Boolean>()
        val reads = mutableListOf<Boolean>()
        val sources = DesktopSources(
            window = { window },
            media = { _, _, hiddenApps ->
                handed += hiddenApps.hidesMedia("firefox.exe")
                null
            },
            apps = { icons ->
                reads += icons
                listOf(HelperApp(id = FIREFOX_ID, label = "Firefox", exe = FIREFOX_EXE))
            },
        )
        val config = CollectRequest(Config(), HideSettings(apps = listOf(FIREFOX_ID)), true, setOf("app", "media"))
        val collector = collector(sources)

        assertNull(collector.collect(config)["app"]?.app?.name)
        window = ForegroundWindow("Calculator", "Calculator", appId = "Microsoft.WindowsCalculator_8wekyb3d8bbwe!App")
        assertEquals("Calculator", collector.collect(config)["app"]?.app?.name)
        assertEquals(listOf(true, true), handed)
        assertEquals(listOf(false), reads, "the Start menu is read once per hide_apps, without icons")
    }

    @Test
    fun `hiding a player afterwards drops its tracks from today`() = runTest {
        val spotify = "SpotifyAB.SpotifyMusic_zpdnekdrzrea0!Spotify"
        var playing: String? = "first"
        val sources = DesktopSources(
            media = { config, hidden, hiddenApps ->
                val sessions = listOfNotNull(playing?.let { HelperMediaSession(appId = spotify, title = it, artist = "x", playing = true) })
                smtcMedia(sessions, null, config, PlayerPick(), { hidden.hides(*it.toTypedArray()) }, hiddenApps::hidesMedia)
            },
            apps = { listOf(HelperApp(id = spotify, label = "Spotify")) },
        )
        val config = CollectRequest(Config(), null, true, setOf("media"))
        val collector = collector(sources)

        collector.collect(config)
        playing = null
        clock.now = noon + 3.minutes
        assertEquals(listOf("first"), collector.collect(config)["media"]?.media?.recent?.map { it.title })

        assertEquals(Media(), collector.collect(CollectRequest(Config(), HideSettings(apps = listOf(spotify)), true, setOf("media")))["media"]?.media)
    }

    @Test
    fun `a failed start menu read hides by id and is retried`() = runTest {
        var failing = true
        var reads = 0
        val sources = DesktopSources(
            window = { ForegroundWindow("Inbox", "Firefox", exe = FIREFOX_EXE) },
            apps = {
                reads++
                if (failing) error("start menu is gone")
                listOf(HelperApp(id = FIREFOX_ID, label = "Firefox", exe = FIREFOX_EXE))
            },
        )
        val config = CollectRequest(Config(), HideSettings(apps = listOf(FIREFOX_ID)), true, setOf("app"))
        val collector = collector(sources)

        assertNotNull(collector.collect(config)["app"]?.app?.name)
        failing = false
        assertNull(collector.collect(config)["app"]?.app?.name)
        collector.collect(config)
        assertEquals(2, reads)
    }
}
