package app.fresence.desktop.doctor

import app.fresence.client.RecordingLog
import app.fresence.client.collect.CollectRequest
import app.fresence.client.store.readLocalApps
import app.fresence.desktop.CheckedScope
import app.fresence.desktop.CommandValues
import app.fresence.desktop.DesktopCollector
import app.fresence.desktop.DesktopSources
import app.fresence.desktop.ForegroundWindow
import app.fresence.desktop.GameSource
import app.fresence.desktop.MediaSource
import app.fresence.desktop.WindowSource
import app.fresence.desktop.keyring.startPrivateBus
import app.fresence.desktop.linux.Compositor
import app.fresence.desktop.linux.FakePlayer
import app.fresence.desktop.linux.MprisSource
import app.fresence.desktop.linux.UnknownCompositor
import app.fresence.desktop.linux.WindowConnection
import app.fresence.desktop.linux.WindowsNotOffered
import app.fresence.desktop.linux.appName
import app.fresence.desktop.linux.compositorWindows
import app.fresence.desktop.tempDir
import app.fresence.protocol.ApiDoctor
import app.fresence.protocol.ApiDoctorItem
import app.fresence.protocol.ApiDoctorItemNamedBy
import app.fresence.protocol.ApiDoctorLocalApps
import app.fresence.protocol.ApiDoctorLocalAppsState
import app.fresence.protocol.ApiDoctorSourceState
import fresence.content.v1.Game
import fresence.content.v1.HideSettings
import fresence.local.v1.Config
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.freedesktop.dbus.connections.impl.DBusConnection
import org.freedesktop.dbus.connections.impl.DBusConnectionBuilder
import org.freedesktop.dbus.types.Variant
import kotlin.io.path.createTempDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull

class DoctorReportTest {
    private val dir = tempDir("fresence-doctor")
    private val daemon = lazy { startPrivateBus(dir) }
    private val scope = CheckedScope(Dispatchers.IO)
    private val log = RecordingLog("doctor")
    private val seen = SeenThings()
    private val players = mutableListOf<FakePlayer>()

    @AfterTest
    fun stop() {
        scope.finish()
        players.forEach(FakePlayer::close)
        if (daemon.isInitialized()) daemon.value.first.destroy()
    }

    private fun connect(): DBusConnection = DBusConnectionBuilder.forAddress(daemon.value.second).withShared(false).build()

    private fun player(name: String, title: String, identity: String) {
        val metadata = mapOf<String, Variant<*>>("xesam:title" to Variant(title))
        players += FakePlayer(connect(), "org.mpris.MediaPlayer2.$name", "Playing", metadata, null, identity)
    }

    private var focused: ForegroundWindow? = null

    private var windows = WindowSource { focused }

    private fun collector(media: MediaSource? = null, games: List<GameSource> = emptyList()) = DesktopCollector(
        DesktopSources(window = windows, media = media, games = games),
        CommandValues(scope, log, onChanged = {}),
        log,
        seen = seen,
    )

    private suspend fun DesktopCollector.focus(window: ForegroundWindow?, hide: HideSettings? = null) {
        focused = window
        collect(CollectRequest(Config(), hide, true, setOf("app", "media", "game")))
    }

    private fun report(hide: HideSettings? = null, desktopName: (String) -> String? = { null }) =
        DoctorReport(seen, os = "Linux", desktop = "Hyprland", user = "alice", desktopName = desktopName).of(hide)

    private fun ApiDoctor.windowIds() = windows.items.orEmpty().map { it.ids }

    private fun assertNowhere(report: ApiDoctor, vararg secrets: String) {
        val text = Json.encodeToString(report)
        assertEquals(emptyList(), secrets.filter { text.contains(it, ignoreCase = true) }, text)
    }

    @Test
    fun `no window title, track title, path or user name is reported`() = runBlocking {
        player("tunes", title = "Divorce ballad", identity = "Tunes of alice")
        val game = GameSource { Game(id = "C:\\Users\\alice\\games\\chess", name = "Chess of alice") }
        val collector = collector(MprisSource(scope, ::connect, seen = seen), listOf(game))
        collector.focus(ForegroundWindow("/home/alice/payroll.txt - Notes", "Notes", appId = "/home/alice/apps/notes", windowClass = "org.example.Notes"))
        collector.focus(ForegroundWindow("diary - alice", "Editor", appId = "/home/alice/bin/alice-editor"))

        val report = report()

        assertEquals(listOf(listOf("org.example.Notes"), listOf("user-editor")), report.windowIds())
        assertEquals(listOf(listOf("tunes", "Tunes of user")), report.players.items?.map { it.ids })
        assertEquals(listOf("chess"), report.games.items?.single()?.ids)
        assertNowhere(report, "alice", "/home", "Users", "payroll", "diary", "Divorce")
    }

    @Test
    fun `what the user hides is absent, also when the rule came after it was seen`() = runBlocking {
        player("tunes", title = "Song", identity = "Tunes")
        val collector = collector(MprisSource(scope, ::connect, seen = seen), listOf(GameSource { Game(id = "77", name = "Go") }))
        collector.focus(ForegroundWindow("salary review", "Notes", windowClass = "org.example.Notes"))
        collector.focus(ForegroundWindow("main.cpp", "Code::Blocks", windowClass = "codeblocks"))
        collector.focus(ForegroundWindow("inbox", "Mail", windowClass = "org.example.Mail"))
        collector.focus(ForegroundWindow("moves", "Chess", windowClass = "org.example.Chess"))
        assertEquals(listOf(4, 1, 1), report().run { listOf(windows, players, games) }.map { it.items?.size })

        val report = report(HideSettings(rules = listOf("salary", "vs code", "tunes", "go"), apps = listOf("org.example.Mail")))

        assertEquals(listOf(listOf("org.example.Chess")), report.windowIds())
        assertEquals(emptyList(), report.players.items)
        assertEquals(emptyList(), report.games.items)
    }

    @Test
    fun `a window hidden from the start is never kept`() = runBlocking {
        collector().focus(ForegroundWindow("salary review", "Notes", windowClass = "org.example.Notes"), HideSettings(rules = listOf("salary")))

        assertEquals(emptyList(), report().windows.items)
    }

    @Test
    fun `the window of one site never shows its host or path`() = runBlocking {
        val unnamed = "chrome-mail.example.org__inbox.private-Default"
        val named = "brave-wiki__team.secret-Profile_1"
        val collector = collector()
        collector.focus(ForegroundWindow("mail", appName(unnamed) { null }, windowClass = unnamed))
        collector.focus(ForegroundWindow("wiki", "Team Wiki", windowClass = named))

        val report = report(desktopName = { "Team Wiki".takeIf { _ -> it == named } })

        assertEquals(
            listOf(
                ApiDoctorItem(ids = emptyList(), name = "Chrome", namedBy = ApiDoctorItemNamedBy.PREFIX),
                ApiDoctorItem(ids = emptyList(), name = "Team Wiki", namedBy = ApiDoctorItemNamedBy.DESKTOP_ENTRY),
            ),
            report.windows.items,
        )
        assertNowhere(report, "example.org", "inbox", "private", "secret", "__")
    }

    @Test
    fun `a source never read, one read and empty and a missing one differ`() = runBlocking {
        val collector = collector()
        assertNull(report().windows.items)

        collector.focus(null)

        assertEquals(emptyList(), report().windows.items)
        assertEquals(ApiDoctorSourceState.UNSUPPORTED, report().games.state)
    }

    @Test
    fun `a desktop that lists no windows is unsupported, not failing`() = runBlocking {
        val windowless = object : Compositor by UnknownCompositor {
            override val windows = WindowConnection { WindowSource { throw WindowsNotOffered("no protocol") } }
        }
        windows = checkNotNull(compositorWindows(listOf(windowless), scope, log))
        collector().focus(null)
        assertEquals(ApiDoctorSourceState.UNSUPPORTED, report().windows.state)

        collector()
        assertEquals(ApiDoctorSourceState.UNSUPPORTED, report().windows.state, "after the collector was rebuilt")
    }

    @Test
    fun `the apps file is reported with a reason that quotes neither it nor its path`() {
        val file = createTempDirectory(dir, "alice").resolve("apps.json")
        fun localApps(text: String?): ApiDoctorLocalApps {
            text?.let(file::writeText)
            readLocalApps(file.toFile(), log)
            return report().localApps
        }

        assertEquals(ApiDoctorLocalAppsState.ABSENT, localApps(null).state)
        val broken = localApps("""[{"id": "alice-secret",""")
        val ruled = localApps("""[{"id": "alice-secret", "name": "Mine", "window_classes": [""]}]""")
        listOf(broken, ruled).forEach { status ->
            assertEquals(ApiDoctorLocalAppsState.IGNORED, status.state)
            assertEquals(false, status.reason.orEmpty().let { "alice" in it || "apps.json" in it || "/" in it }, status.reason)
        }
        assertNotEquals(broken.reason, ruled.reason)
        val read = localApps("""[{"id": "mine", "name": "Mine", "window_classes": ["mine"]}]""")
        assertEquals(ApiDoctorLocalAppsState.READ to null, read.state to read.reason)
    }

    @Test
    fun `the system is named with its distribution id`() {
        val release = dir.resolve("os-release")
        fun named(text: String) = systemName("Linux", listOf(release.also { it.writeText(text) }.toFile()))

        assertEquals("Linux (arch)", named("NAME=\"Arch Linux\"\nID=arch\n"))
        assertEquals("Linux (opensuse-leap)", named("ID=\"opensuse-leap\"\n"))
        assertEquals("Linux", named("ID=\"/home/alice\"\n"))
        assertEquals("Linux", systemName("Linux", listOf(dir.resolve("missing").toFile())))
    }
}
