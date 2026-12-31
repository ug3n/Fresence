package app.fresence.desktop

import app.fresence.desktop.start.Launchers
import app.fresence.model.AppModel
import fresence.local.v1.Config
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.TimeUnit
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val VERSION = "1.0.0"

@OptIn(ExperimentalPathApi::class)
class LaunchersTest {
    private val root = tempDir("launchers")
    private val dir = root.resolve("desktop")
    private val window = dir.resolve("bin/Fresence")
    private val tray = dir.resolve("bin/FresenceTray")
    private val started = root.resolve("started")
    private val entryFile = root.resolve("autostart/fresence.desktop")

    @AfterTest
    fun cleanUp() {
        root.deleteRecursively()
    }

    private fun install(image: Path, vararg names: String) = names.forEach { name ->
        val launcher = image.resolve("bin").createDirectories().resolve(name)
        launcher.writeText("#!/bin/sh\necho \"$name $*\" > '$started'\n")
        launcher.toFile().setExecutable(true)
    }

    private fun relaunch(running: Path, intoTray: Boolean, beforeExit: () -> Unit = {}): String {
        val waiter = ProcessBuilder(relaunchCommand(AppImage(running, VERSION, ArchiveInstall), null, intoTray)).start()
        beforeExit()
        waiter.outputStream.close()
        waiter.waitFor(5, TimeUnit.SECONDS)
        return started.readText().trim()
    }

    private fun swapInAnImageWith(vararg names: String) {
        val staged = root.resolve("staged")
        install(staged, *names)
        dir.deleteRecursively()
        Files.move(staged, dir)
    }

    @Test
    fun bothLaunchersNameTheSamePair() {
        install(dir, "Fresence", "FresenceTray")
        for (running in listOf(window, tray)) {
            assertEquals(window, Launchers(running).window)
            assertEquals(tray, Launchers(running).tray)
        }
        val exe = Launchers(root.resolve("FresenceTray.exe"))
        assertEquals(root.resolve("Fresence.exe"), exe.window)
        assertEquals(root.resolve("FresenceTray.exe"), exe.trayFile)
    }

    @Test
    fun anImageWithoutTheTrayLauncherStartsTheWindowOneIntoTheTray() {
        install(dir, "Fresence")
        assertEquals(window, Launchers(window).tray)
        assertEquals("Fresence --tray", relaunch(window, intoTray = true))
    }

    @Test
    fun aRestartIntoTheTrayPicksTheTrayLauncherAndOneWithAWindowTheWindowLauncher() {
        install(dir, "Fresence", "FresenceTray")
        for (running in listOf(window, tray)) {
            assertEquals("FresenceTray --tray", relaunch(running, intoTray = true))
            assertEquals("Fresence", relaunch(running, intoTray = false))
        }
    }

    @Test
    fun theRelaunchPicksFromTheImageSwappedInWhileItWaited() {
        install(dir, "Fresence")
        assertEquals("FresenceTray --tray", relaunch(window, intoTray = true) { swapInAnImageWith("Fresence", "FresenceTray") })
        assertEquals("Fresence --tray", relaunch(tray, intoTray = true) { swapInAnImageWith("Fresence") })
    }

    @Test
    fun aWindowsRestartIntoTheTrayPicksTheTrayLauncher() {
        val exe = dir.createDirectories().resolve("Fresence.exe")
        val trayExe = dir.resolve("FresenceTray.exe")
        listOf(exe, trayExe).forEach {
            it.writeText("launcher")
            it.toFile().setExecutable(true)
        }
        val image = AppImage(trayExe, VERSION, SetupInstall)
        assertEquals(trayExe.toString(), relaunchCommand(image, null, tray = true).first())
        assertEquals(exe.toString(), relaunchCommand(image, null, tray = false).first())
    }

    @Test
    fun theInstalledVersionIsReadFromTheWindowLauncherWhicheverRuns() {
        val cfg = dir.resolve("lib/app").createDirectories().resolve("Fresence.cfg")
        cfg.writeText("[JavaOptions]\njava-options=-Dfresence.release=$VERSION\n")
        assertEquals(VERSION, AppImage(tray, "0.9.0", ArchiveInstall).installedVersion())
    }

    private fun autostart(running: Path) = Autostart(entryFile.parent, Launchers(running)) { _, _, _, _ -> null }

    private fun entryAfterAStart(running: Path, before: String): String = runBlocking {
        entryFile.parent.createDirectories()
        entryFile.writeText(before)
        val arranged = MutableStateFlow(false)
        val autostart = Autostart(entryFile.parent, Launchers(running)) { _, _, _, _ ->
            arranged.value = true
            null
        }
        val start = launch { autostart.start(MutableStateFlow(signedOut())) }
        arranged.first { it }
        start.cancelAndJoin()
        entryFile.readText()
    }

    private fun signedOut() = AppModel.initial(Config())

    @Test
    fun autostartIsWrittenForTheTrayLauncher() {
        install(dir, "Fresence", "FresenceTray")
        autostart(window).setEnabled(true)
        assertEquals(entry(tray.toString(), enabled = true), entryFile.readText())
    }

    @Test
    fun theEntryOfAnOlderReleaseMovesToTheTrayLauncherAtTheStart() {
        install(dir, "Fresence", "FresenceTray")
        val old = "[Desktop Entry]\nType=Application\nName=Fresence\nExec=$window --tray\nTerminal=false\n"
        assertEquals(old.replace("bin/Fresence", "bin/FresenceTray"), entryAfterAStart(window, old))
    }

    @Test
    fun theEntryMovesBackWhenTheImageLostItsTrayLauncher() {
        install(dir, "Fresence")
        assertEquals(entry(window.toString(), enabled = true), entryAfterAStart(window, entry(tray.toString(), enabled = true)))
    }

    @Test
    fun anEntryTheUserEditedOrSwitchedOffStaysAsItIs() {
        install(dir, "Fresence", "FresenceTray")
        val edited = entry(window.toString(), enabled = true) + "X-GNOME-Autostart-Delay=20\n"
        assertEquals(edited, entryAfterAStart(window, edited))
        val off = entry(window.toString(), enabled = false)
        assertEquals(off, entryAfterAStart(window, off))
    }
}
