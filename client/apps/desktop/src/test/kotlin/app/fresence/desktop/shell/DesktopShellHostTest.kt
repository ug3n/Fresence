package app.fresence.desktop.shell

import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.shell.ShellFailure
import app.fresence.model.shell.ShellLink
import app.fresence.model.shell.ShellPlace
import app.fresence.model.shell.ShellRemoval
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.exists
import kotlin.io.path.isSymbolicLink
import kotlin.io.path.readText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

internal class DesktopShellHostTest : ShellStand() {
    private fun connect(match: Boolean = false) = runBlocking {
        host.start()
        host.connect("helper", match)
    }

    private fun ended(): ShellLink = runBlocking { withTimeout(10.seconds) { host.link.first { it !is ShellLink.Connecting } } }

    private fun looked(): ShellLink = runBlocking {
        host.look()
        host.link.value
    }

    @Test
    fun aKnownShellIsFoundByItsFiles() {
        val ready = assertIs<ShellLink.Ready>(looked())
        assertEquals("Known Shell" to "Ann", ready.known?.name to ready.known?.author)
        assertEquals(listOf(ShellPlace(mapOf("en" to "Here"), "$module/ready/known/here.png")), ready.known?.find)
        assertTrue(ready.folder)
    }

    @Test
    fun aShellWithAMissingFileIsNotKnown() {
        folder.resolve("list.qml").toFile().delete()
        assertEquals(ShellLink.Ready(known = null, folder = false), looked())
    }

    @Test
    fun anUnknownShellHasAFolderOnlyWhenItIsTheOnlyOne() {
        folder.resolve("list.qml").toFile().delete()
        put(configHome.resolve("one/main.qml"), "")
        assertEquals(ShellLink.Ready(known = null, folder = true), looked())
        put(configHome.resolve("two/main.qml"), "")
        assertEquals(ShellLink.Ready(known = null, folder = false), looked())
    }

    @Test
    fun aFolderThatLeadsToTheWholeConfigurationIsNotAShell() {
        folder.resolve("list.qml").toFile().delete()
        configHome.resolve("one").createSymbolicLinkPointingTo(dir)
        assertEquals(ShellLink.Ready(known = null, folder = false), looked())
    }

    @Test
    fun aLinkedFolderIsWrittenWhereItIs() {
        val real = dir.resolve("dotfiles/shell")
        put(real.resolve("list.qml"), STAND_LIST)
        folder.toFile().deleteRecursively()
        folder.createSymbolicLinkPointingTo(real)
        helper(wires)
        assertTrue(connect())
        assertIs<ShellLink.Connected>(ended())
        assertEquals("$real", dir.resolve("arguments").readText().lines().first())
        assertTrue(real.resolve("tiles/tile.qml").exists())
    }

    @Test
    fun onlyAnAgentWithAProvenLimitIsStarted() {
        helper(wires)
        val agents = runBlocking { host.agents() }
        assertEquals(listOf(TileAgentProgram("helper", "Helper", starts = true, picked = false), TileAgentProgram("talker", "Talker", false, false)), agents)
        assertFalse(runBlocking { host.connect("talker", match = false) })
        assertUntouched()
    }

    @Test
    fun aConnectedShellIsKeptAndRemovedWhole() {
        put(folder.resolve(".git/config"), "")
        helper(wires)
        assertTrue(connect())
        val connected = assertIs<ShellLink.Connected>(ended())
        assertTrue(connected.opensList)
        assertFalse(connected.byHand)
        assertEquals("[$folder/.git]", dir.resolve("arguments").readText().lines()[1])
        assertTrue(dir.resolve("prompt").readText().contains("$module/ready/known/ready.md"))
        assertTrue(config.value.local_api)
        assertEquals("helper", config.value.tile_agent_program)

        put(placed, "{}")
        assertIs<ShellLink.Connected>(runBlocking { newHost().also { it.start() }.link.value })
        assertEquals(ShellRemoval.Done, runBlocking { host.remove() })
        assertUntouched()
        assertFalse(placed.exists())
        assertFalse(config.value.local_api)
        assertIs<ShellLink.Ready>(host.link.value)
    }

    @Test
    fun aShellRunWithAHomeOfItsOwnLeavesTheSignIn() {
        put(signIn, "planted")
        helper("readlink \"\$CODEX_HOME/auth.json\" > '$dir/link'\n$wires")

        assertTrue(connect())
        ended()

        assertEquals("$signIn\n", dir.resolve("link").readText())
        assertEquals("planted", signIn.readText())
        assertFalse(dir.resolve("run").exists())
    }

    @Test
    fun aSignInRenewedDuringAShellRunStaysInItsHome() {
        put(signIn, "planted")
        val ownHome = "[ \"\$(readlink \"\$CODEX_HOME/auth.json\")\" = '$signIn' ]"
        val renew = "$ownHome && printf renewed > \"\$CODEX_HOME/new\" && mv \"\$CODEX_HOME/new\" \"\$CODEX_HOME/auth.json\""
        helper("[ -e '$dir/renewed' ] || { $renew; : > '$dir/renewed'; }\necho \"\$CODEX_HOME\" > '$dir/home'\n$wires")
        val kept = dir.resolve("run/settings/auth.json")

        assertTrue(connect())
        ended()

        assertFalse(kept.isSymbolicLink())
        assertEquals("renewed", kept.readText())
        assertEquals("planted", signIn.readText())
        assertTrue("codex_home_kept [] null" in log.all, "${log.all}")

        runBlocking { newHost().start() }
        assertEquals("renewed", kept.readText())

        assertEquals(ShellRemoval.Done, runBlocking { host.remove() })
        assertTrue(connect())
        ended()

        assertEquals("${dir.resolve("run/settings-2")}\n", dir.resolve("home").readText())
        assertFalse(dir.resolve("run/settings-2").exists())
        assertEquals("renewed", kept.readText())
        assertEquals("planted", signIn.readText())
    }

    @Test
    fun aRemovalOnAFullDiskIsDone() {
        helper(wires)
        connect()
        assertIs<ShellLink.Connected>(ended())
        diskFull = true
        assertEquals(ShellRemoval.Done, runBlocking { host.remove() })
        assertIs<ShellLink.Ready>(host.link.value)
        assertUntouched()
    }

    @Test
    fun aRemovalAsSoonAsTheShellShowsConnectedIsDone() = runBlocking {
        helperThatFinishesWhenTold()
        host.start()
        val removal = async(Dispatchers.Unconfined) {
            host.link.first { it is ShellLink.Connected }
            host.remove()
        }
        host.connect("helper", match = false)
        tellTheHelperToFinish()
        assertEquals(ShellRemoval.Done, withTimeout(10.seconds) { removal.await() })
        assertUntouched()
    }

    @Test
    fun aRemovalWhileTheAccountStartsOverShowsTheShellFree() {
        helper(wires)
        connect()
        assertIs<ShellLink.Connected>(ended())
        coreClosed = true
        runCatching { runBlocking { host.remove() } }
        assertIs<ShellLink.Ready>(host.link.value)
        assertUntouched()
    }

    @Test
    fun anApiThatWasOnStaysOnAfterRemoval() {
        config.value = Config(local_api = true)
        helper(wires)
        connect()
        ended()
        assertEquals(ShellRemoval.Done, runBlocking { host.remove() })
        assertTrue(config.value.local_api)
    }

    @Test
    fun aRemovalThatWouldBreakTheShellRemovesNothing() {
        helper(wires)
        connect()
        ended()
        put(folder.resolve("list.qml"), STAND_LIST + "join // mine\n")
        assertEquals(listOf("list.qml"), assertIs<ShellRemoval.NeedsAgent>(runBlocking { host.remove() }).files)
        assertTrue(folder.resolve("tiles/tile.qml").exists())
        assertIs<ShellLink.Connected>(host.link.value)
        assertTrue(config.value.local_api)
    }

    @Test
    fun aShellConnectedByHandIsTakenOutByAnAgent() {
        val prompt = runBlocking {
            host.start()
            host.handOut(match = false)
        }
        assertTrue(config.value.local_api)
        assertTrue("$module/ready/known/ready.md" in prompt && "$folder" in prompt, prompt)

        put(folder.resolve("tiles/tile.qml"), "tile")
        assertTrue(assertIs<ShellLink.Connected>(looked()).byHand)
        val removal = assertIs<ShellRemoval.NeedsAgent>(runBlocking { host.remove() })
        assertEquals(emptyList(), removal.files)
        assertTrue("$module/ready/known/ready.md" in removal.prompt, removal.prompt)
        assertTrue(folder.resolve("tiles/tile.qml").exists())
    }

    @Test
    fun anAgentThatFailedLeavesNothing() {
        helper("$wires; echo 'I gave up'; exit 3")
        connect()
        assertEquals(ShellFailure.AgentLeft("Helper"), assertIs<ShellLink.Ready>(ended()).failed)
        assertUntouched()
        assertFalse(config.value.local_api)
    }

    @Test
    fun tryingAgainDoesNotFlashTheOfferWithoutItsFailure() {
        helper("exit 3")
        connect()
        ended()
        val seen = mutableListOf<ShellLink>()
        runBlocking {
            val watching = launch(Dispatchers.Unconfined, CoroutineStart.UNDISPATCHED) { host.link.collect { seen += it } }
            host.connect("helper", false)
            watching.cancel()
        }
        ended()
        assertTrue(seen.none { it is ShellLink.Ready && it.failed == null }, "$seen")

        runBlocking { host.dismiss() }
        assertNull(assertIs<ShellLink.Ready>(host.link.value).failed)
    }

    @Test
    fun anAgentThatDidNotWireTheModuleIsAFailure() {
        helper("echo '// looked around' >> list.qml")
        connect()
        assertEquals(ShellFailure.AgentLeft("Helper"), assertIs<ShellLink.Ready>(ended()).failed)
        assertUntouched()
    }

    @Test
    fun stoppingGivesTheFilesBack() {
        helperThatWaits()
        connect()
        up()
        assertIs<ShellLink.Connecting>(host.link.value)
        assertFalse(turn.take())
        runBlocking { host.stop() }
        assertNull(assertIs<ShellLink.Ready>(host.link.value).failed)
        assertUntouched()
        assertFalse(config.value.local_api)
        assertTrue(turn.take())
    }

    @Test
    fun connectShowsAtOnceWhileTheFolderIsStillCopied() {
        helper(wires)
        var copied: Boolean? = null
        scope.launch(Dispatchers.Unconfined) {
            host.link.first { it is ShellLink.Connecting }
            copied = state.resolve("shell/run/entries.json").exists()
        }
        assertTrue(connect())
        ended()
        assertEquals(false, copied)
    }

    @Test
    fun aStopWhileTheFolderIsCopiedStartsNoAgent() = runBlocking {
        helper(wires)
        host.start()
        scope.launch(Dispatchers.Unconfined) {
            host.link.first { it is ShellLink.Connecting }
            io.hold()
        }
        val connected = scope.async { host.connect("helper", match = false) }
        withTimeout(10.seconds) { io.reached.await() }
        // Returns once connect has let go of the lock, so the stop below cancels before the copy is released.
        withTimeout(10.seconds) { host.look() }
        val stopped = scope.launch(start = CoroutineStart.UNDISPATCHED) { host.stop() }
        io.release()
        withTimeout(10.seconds) { stopped.join() }
        assertTrue(connected.await())
        assertFalse(dir.resolve("arguments").exists())
        assertFalse(state.resolve("shell/run").exists())
        assertFalse(log.all.any { it.startsWith("shell_run_started") })
        assertUntouched()
        assertFalse(config.value.local_api)
        assertTrue(turn.take())
    }

    @Test
    fun aFolderThatCannotBeCopiedStartsNoAgent() {
        helper(wires)
        put(folder.resolve("locked"), "")
        folder.resolve("locked").toFile().setReadable(false)
        assumeTrue(!folder.resolve("locked").toFile().canRead())
        assertFalse(connect())
        assertIs<ShellLink.Ready>(host.link.value)
        assertFalse(dir.resolve("arguments").exists())
        assertFalse(config.value.local_api)
        assertTrue(turn.take())
    }

    @Test
    fun aRunThatEndsWhileTheAccountStartsOverLeavesTheAgentsFree() {
        helperThatWaits()
        connect()
        up()
        coreClosed = true
        runBlocking { host.stop() }
        assertIs<ShellLink.Ready>(host.link.value)
        assertUntouched()
        assertTrue(turn.take())
    }

    @Test
    fun aConnectWhileTheAccountStartsOverGivesTheFilesBackAndLeavesTheAgentsFree() {
        helper(wires)
        coreClosed = true
        runCatching { connect() }
        assertIs<ShellLink.Ready>(ended())
        assertUntouched()
        assertTrue(turn.take())
    }

    @Test
    fun aRunOutOfTimeGivesTheFilesBack() {
        helperThatWaits()
        connect()
        up()
        scheduler.advanceTimeBy(31.minutes)
        assertEquals(ShellFailure.OutOfTime("Helper"), assertIs<ShellLink.Ready>(ended()).failed)
        assertUntouched()
    }

    @Test
    fun aKilledAppGivesTheFilesBackAtTheNextStart() {
        ShellCopy.take(folder, state.resolve("shell/run"))
        put(state.resolve("shell/note.json"), """{"turnedOnApi":true}""")
        config.value = Config(local_api = true)
        put(folder.resolve("list.qml"), "half")
        put(folder.resolve("tiles/tile.qml"), "half")
        runBlocking { host.start() }
        assertUntouched()
        assertFalse(config.value.local_api)
        assertNull(assertIs<ShellLink.Ready>(host.link.value).failed)
    }

    @Test
    fun anotherAgentAtWorkKeepsTheShellAsItIs() {
        helper(wires)
        turn.take()
        assertFalse(connect())
        assertUntouched()
        assertFalse(config.value.local_api)
    }
}
