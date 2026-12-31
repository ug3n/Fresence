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
import app.fresence.desktop.tileagent.codexHome
import fresence.local.v1.Config
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestCoroutineScheduler
import org.junit.Assume.assumeTrue
import java.io.IOException
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.io.path.createDirectories
import kotlin.io.path.createParentDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.assertEquals
import kotlin.test.assertFalse

internal const val HELPER_NAME = "Helper"
internal const val STAND_LIST = "import a\nlist: [one]\n"

/** Keeps the disk work it is given until released. */
internal class HeldDispatcher : CoroutineDispatcher() {
    private val waiting = mutableListOf<Runnable>()
    private var holds = false
    val reached = CompletableDeferred<Unit>()

    @Synchronized
    fun hold() {
        holds = true
    }

    @Synchronized
    fun release() {
        holds = false
        waiting.forEach { Dispatchers.Default.dispatch(EmptyCoroutineContext, it) }
        waiting.clear()
    }

    @Synchronized
    override fun dispatch(context: CoroutineContext, block: Runnable) {
        if (!holds) return Dispatchers.Default.dispatch(context, block)
        waiting.add(block)
        reached.complete(Unit)
    }
}

/** A computer with a shell the app knows and an agent that is a script, in a folder of its own. */
internal open class ShellStand {
    val dir = tempDir("fresence-shell-host").toRealPath()
    private val bin = dir.resolve("bin").createDirectories()
    val module = dir.resolve("module").createDirectories()
    val configHome = dir.resolve("config").createDirectories()
    val state = dir.resolve("state")
    val placed = state.resolve("shell.json")
    val folder = configHome.resolve("known/shell")
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val scheduler = TestCoroutineScheduler()
    val log = Lines()
    val io = HeldDispatcher()
    private val env = CoreEnv(scope, CoreDispatchers(Dispatchers.Default, io), TestClock(scheduler), log)
    val config = MutableStateFlow(Config())
    var coreClosed = false
    var diskFull = false
    val turn = AgentTurn()
    private val codexAccount = dir.resolve("codex-account")
    val signIn = codexAccount.resolve("auth.json")
    private val folderLaunch = FolderLaunch(
        setOf(HostOs.current),
        { access, _, _ -> listOf("${access.folder}", "${access.readOnly}") },
        environment = { codexHome(it, mapOf("CODEX_HOME" to "$codexAccount"), dir) },
    )
    private val programs = listOf(
        AgentProgram("helper", HELPER_NAME, folderLaunch = folderLaunch),
        AgentProgram("talker", "Talker"),
    )
    val host = newHost()

    fun newHost() = DesktopShellHost(
        env, module, configHome, state.resolve("shell"), dir.resolve("run"), placed, { config.value }, ::editConfig, turn,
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
        put(folder.resolve("list.qml"), STAND_LIST)
    }

    @AfterTest
    fun close() {
        runBlocking { host.stop() }
        scope.cancel()
    }

    fun put(file: Path, text: String) = file.createParentDirectories().writeText(text)

    fun helper(script: String) {
        val file = bin.resolve("helper")
        file.writeText("#!/bin/sh\nprintf '%s\\n' \"$@\" > '$dir/arguments'\ncat > '$dir/prompt'\n$script\n")
        file.toFile().setExecutable(true)
        bin.resolve("talker").apply { writeText("#!/bin/sh\n") }.toFile().setExecutable(true)
    }

    val wires = "mkdir tiles; echo 'import \"file://$module\"' > tiles/tile.qml; echo 'join' >> list.qml"

    private fun editConfig(change: (Config) -> Config) {
        if (coreClosed) throw CancellationException("ConfigStore is closed")
        if (diskFull) throw IOException("No space left on device")
        config.update(change)
    }

    fun helperThatWaits(first: String = wires) {
        check(ProcessBuilder("mkfifo", dir.resolve("ready").toString()).start().waitFor() == 0)
        helper("$first\necho up > '$dir/ready'\nsleep 60")
    }

    fun up() = CompletableFuture.supplyAsync { dir.resolve("ready").readText() }.get(10, TimeUnit.SECONDS)

    fun helperThatFinishesWhenTold() {
        check(ProcessBuilder("mkfifo", dir.resolve("finish").toString()).start().waitFor() == 0)
        helper("$wires\nread told < '$dir/finish'")
    }

    fun tellTheHelperToFinish() {
        CompletableFuture.runAsync { dir.resolve("finish").writeText("now\n") }.get(10, TimeUnit.SECONDS)
    }

    fun assertUntouched() {
        assertEquals(STAND_LIST, folder.resolve("list.qml").readText())
        assertFalse(folder.resolve("tiles").exists())
    }
}
