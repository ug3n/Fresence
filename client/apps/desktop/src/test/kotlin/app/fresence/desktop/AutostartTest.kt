package app.fresence.desktop

import app.fresence.desktop.linux.Hyprland
import app.fresence.desktop.start.Launchers
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.DeviceId
import app.fresence.model.Me
import app.fresence.model.SessionState
import fresence.local.v1.Config
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutostartTest {
    private val dir: Path = tempDir("autostart").resolve("autostart")
    private val file = dir.resolve("fresence.desktop")
    private val launcher = "/home/a/.local/share/Fresence/bin/Fresence"

    private val units: Path = dir.resolveSibling("systemd").resolve("user")
    private val link = units.resolve("graphical-session.target.wants").resolve("app-fresence@autostart.service")
    private val retry = units.resolve("app-fresence@autostart.service.d").resolve("fresence.conf")

    private fun autostart(vararg active: String = arrayOf("xdg-desktop-autostart.target"), launcher: String = this.launcher) =
        Autostart(dir, Launchers(Path.of(launcher)), Hyprland(env = { "abc" }, unitActive = { it in active })::arrangeAutostart)

    @Test
    fun withoutFileTheChoiceIsUndecided() {
        assertEquals(AutostartState.ABSENT, autostart().state.value)
    }

    @Test
    fun anImageWithoutATrayLauncherAutostartsTheWindowOneInTheTray() {
        autostart().setEnabled(true)
        assertEquals(
            "[Desktop Entry]\nType=Application\nName=Fresence\nExec=$launcher --tray\nTerminal=false\n",
            Files.readString(file),
        )
    }

    @Test
    fun disabledEntryCarriesHidden() {
        val autostart = autostart()
        autostart.setEnabled(true)
        autostart.setEnabled(false)
        assertTrue("Hidden=true" in Files.readAllLines(file))
        assertEquals(AutostartState.DISABLED, autostart.state.value)
        autostart.setEnabled(true)
        assertFalse("Hidden=true" in Files.readAllLines(file))
        assertEquals(AutostartState.ENABLED, autostart.state.value)
    }

    @Test
    fun hiddenEntryWrittenByTheUserIsRespected() {
        Files.createDirectories(dir)
        Files.writeString(file, "[Desktop Entry]\nExec=/other\nHidden=true\n")
        val autostart = autostart()
        assertEquals(AutostartState.DISABLED, autostart.state.value)
        autostart.enableIfUndecided()
        assertEquals("[Desktop Entry]\nExec=/other\nHidden=true\n", Files.readString(file))
    }

    @Test
    fun entryWithoutHiddenCountsAsEnabledAndStaysAsIs() {
        Files.createDirectories(dir)
        Files.writeString(file, "[Desktop Entry]\nExec=/other\nHidden=false\n")
        val autostart = autostart()
        assertEquals(AutostartState.ENABLED, autostart.state.value)
        autostart.enableIfUndecided()
        assertEquals("[Desktop Entry]\nExec=/other\nHidden=false\n", Files.readString(file))
    }

    @Test
    fun entryIsWrittenOnTheFirstLinkOnly() = runTest {
        val autostart = autostart()
        val signedOut = AppModel.initial(Config())
        val model = MutableStateFlow(signedOut)
        val waiting = launch { autostart.start(model) }
        model.value = signedOut.copy(session = SessionState.Starting)
        runCurrent()
        assertFalse(Files.exists(file))
        model.value = signedOut.copy(me = me())
        waiting.join()
        assertEquals(AutostartState.ENABLED, autostart.state.value)
        assertTrue(Files.exists(file))
    }

    private fun me() = Me(AccountId(ByteString.EMPTY), DeviceId(ByteString.EMPTY), emptyList(), AccountContent(), 0, null)

    @Test
    fun entryEnabledEarlierStartsAfterRebootOnHyprlandWithoutUwsm() = runTest {
        autostart().setEnabled(true)
        val model = MutableStateFlow(AppModel.initial(Config()).copy(me = me()))
        autostart("graphical-session.target").start(model)
        assertEquals(Path.of("..", "app-fresence@autostart.service"), Files.readSymbolicLink(link))
        assertTrue("Restart=on-failure" in Files.readAllLines(retry))
    }

    @Test
    fun switchingOffStopsTheSessionFromWantingTheEntry() = runBlocking {
        val autostart = autostart("graphical-session.target")
        autostart.setEnabled(true)
        autostart.setEnabled(false)
        assertFalse(Files.exists(link, LinkOption.NOFOLLOW_LINKS))
        assertFalse(Files.exists(retry))
        assertNull(autostart.arranged())
    }

    @Test
    fun sessionThatRunsEntriesItselfIsLeftAlone() = runBlocking {
        val autostart = autostart("xdg-desktop-autostart.target", "graphical-session.target")
        autostart.setEnabled(true)
        assertNull(autostart.arranged())
        assertFalse(Files.exists(units))
    }

    @Test
    fun sessionWithoutATargetAsksForALineByHand() = runBlocking {
        assertEquals("exec-once = $launcher --tray", autostart(active = arrayOf()).arranged()?.line)
        assertFalse(Files.exists(units))
    }

    @Test
    fun luaConfigGetsALuaLine() = runBlocking {
        val hypr = Files.createDirectories(dir.resolveSibling("hypr"))
        Files.writeString(hypr.resolve("hyprland.lua"), "")
        val line = autostart(active = arrayOf(), launcher = "/home/a b/Fresence").arranged()?.line
        assertEquals("hl.on(\"hyprland.start\", function() hl.exec_cmd(\"'/home/a b/Fresence' --tray\") end)", line)
    }

    @Test
    fun manualLineQuotesPathsForTheShell() = runBlocking {
        val line = autostart(active = arrayOf(), launcher = "/home/a b/it's/Fresence").arranged()?.line
        assertEquals("exec-once = '/home/a b/it'\\''s/Fresence' --tray", line)
    }

    @Test
    fun execQuotesAPathWithSpacesPerDesktopEntrySpec() {
        assertTrue("Exec=\"/home/a b/Fresence/bin/Fresence\" --tray\n" in entry("/home/a b/Fresence/bin/Fresence", enabled = true))
    }

    @Test
    fun execEscapesReservedCharactersAndPercent() {
        assertEquals("/opt/fresence/bin/Fresence", execArgument("/opt/fresence/bin/Fresence"))
        assertEquals("\"/a/100%%/\\\"x\\\"/\\`y\\`/\\\$z\"", execArgument("/a/100%/\"x\"/`y`/\$z"))
        assertEquals("\"/a/\\\\b\"", execArgument("/a/\\b"))
        assertEquals("Exec=\"/a/\\\\\\\\b\" --tray\n", entry("/a/\\b", enabled = true).lines().first { it.startsWith("Exec=") } + "\n")
    }
}
