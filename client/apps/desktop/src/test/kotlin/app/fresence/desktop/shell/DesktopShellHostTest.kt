package app.fresence.desktop.shell

import app.fresence.client.TestClock
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.desktop.os.HostOs
import app.fresence.desktop.tempDir
import app.fresence.desktop.tileagent.AgentProgram
import app.fresence.desktop.tileagent.AgentSearch
import app.fresence.desktop.tileagent.AgentTurn
import app.fresence.desktop.tileagent.FolderLaunch
import app.fresence.desktop.tileagent.Lines
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.shell.ShellFailure
import app.fresence.model.shell.ShellLink
import app.fresence.model.shell.ShellPlace
import app.fresence.model.shell.ShellRemoval
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.createSymbolicLinkPointingTo
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val LIST = "import a\nlist: [one]\n"

class DesktopShellHostTest {
    private val dir = tempDir("fresence-shell-host").toRealPath()
    private val bin = dir.resolve("bin").createDirectories()
    private val module = dir.resolve("module").createDirectories()
    private val configHome = dir.resolve("config").createDirectories()
    private val state = dir.resolve("state")
    private val placed = state.resolve("shell.json")
    private val folder = configHome.resolve("known/shell")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val scheduler = TestCoroutineScheduler()
    private val env = CoreEnv(scope, CoreDispatchers.of(Dispatchers.Default), TestClock(scheduler), Lines())
    private val config = MutableStateFlow(Config())
    private val turn = AgentTurn()
    private val folderLaunch = FolderLaunch(setOf(HostOs.current), { access, _, _ -> listOf("${access.folder}", "${access.readOnly}") })
    private val programs = listOf(
        AgentProgram("helper", "Helper", folderLaunch = folderLaunch),
        AgentProgram("talker", "Talker"),
    )
    private val host = host()

    private fun host() = DesktopShellHost(
        env, module, configHome, state.resolve("shell"), dir.resolve("run"), placed, { config.value }, { config.update(it) }, turn,
        AgentSearch(programs, HostOs.current, dir.resolve("home"), mapOf("PATH" to bin.toString())),
    )

    @BeforeTest
    fun aKnownShell() {
        assumeTrue(HostOs.current != HostOs.WINDOWS)
        put(module.resolve("places.json"), """["one", "two"]""")
        put(
            module.resolve("ready/known/shell.json"),
            """{"name":"k","fullName":"Known Shell","author":"Ann","config":"known/shell","has":["list.qml"],"open":["true"],
                "find":[{"text":{"en":"Here"},"picture":"here.png"}],"tested":"abc"}""",
        )
        put(module.resolve("ready/known/files/tiles/tile.qml"), "tile")
        put(folder.resolve("list.qml"), LIST)
    }

    @AfterTest
    fun close() {
        runBlocking { host.stop() }
        scope.cancel()
    }

    private fun put(file: Path, text: String) = file.createParentDirectories().writeText(text)

    private fun helper(script: String) {
        val file = bin.resolve("helper")
        file.writeText("#!/bin/sh\nprintf '%s\\n' \"$@\" > '$dir/arguments'\ncat > '$dir/prompt'\n$script\n")
        file.toFile().setExecutable(true)
        bin.resolve("talker").apply { writeText("#!/bin/sh\n") }.toFile().setExecutable(true)
    }

    private val wires = "mkdir tiles; echo 'import \"file://$module\"' > tiles/tile.qml; echo 'join' >> list.qml"

    private fun helperThatWaits(first: String = wires) {
        check(ProcessBuilder("mkfifo", dir.resolve("ready").toString()).start().waitFor() == 0)
        helper("$first\necho up > '$dir/ready'\nsleep 60")
    }

    private fun up() = CompletableFuture.supplyAsync { dir.resolve("ready").readText() }.get(10, TimeUnit.SECONDS)

    private fun connect(match: Boolean = false) = runBlocking {
        host.start()
        host.connect("helper", match)
    }

    private fun ended(): ShellLink = runBlocking { withTimeout(10.seconds) { host.link.first { it !is ShellLink.Connecting } } }

    private fun assertUntouched() {
        assertEquals(LIST, folder.resolve("list.qml").readText())
        assertFalse(folder.resolve("tiles").exists())
    }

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
        put(real.resolve("list.qml"), LIST)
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
        assertIs<ShellLink.Connected>(runBlocking { host().also { it.start() }.link.value })
        assertEquals(ShellRemoval.Done, runBlocking { host.remove() })
        assertUntouched()
        assertFalse(placed.exists())
        assertFalse(config.value.local_api)
        assertIs<ShellLink.Ready>(host.link.value)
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
        put(folder.resolve("list.qml"), LIST + "join // mine\n")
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
        assertEquals(ShellFailure.AGENT_LEFT, assertIs<ShellLink.Ready>(ended()).failed)
        assertEquals("I gave up", host.said())
        assertUntouched()
        assertFalse(config.value.local_api)
    }

    @Test
    fun anAgentThatDidNotWireTheModuleIsAFailure() {
        helper("echo '// looked around' >> list.qml")
        connect()
        assertEquals(ShellFailure.AGENT_LEFT, assertIs<ShellLink.Ready>(ended()).failed)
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
    fun aRunOutOfTimeGivesTheFilesBack() {
        helperThatWaits()
        connect()
        up()
        scheduler.advanceTimeBy(31.minutes)
        assertEquals(ShellFailure.OUT_OF_TIME, assertIs<ShellLink.Ready>(ended()).failed)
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
