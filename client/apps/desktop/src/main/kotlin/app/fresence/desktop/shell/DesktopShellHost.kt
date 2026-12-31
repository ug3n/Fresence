package app.fresence.desktop.shell

import app.fresence.client.runtime.CoreEnv
import app.fresence.desktop.runCommand
import app.fresence.desktop.tileagent.AgentProcess
import app.fresence.desktop.tileagent.AgentSearch
import app.fresence.desktop.tileagent.AgentTurn
import app.fresence.desktop.tileagent.FolderAccess
import app.fresence.desktop.tileagent.FoundAgent
import app.fresence.desktop.tileagent.LastWords
import app.fresence.desktop.tileagent.RunFiles
import app.fresence.desktop.tileagent.RunPlace
import app.fresence.desktop.tileagent.picking
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.shell.ShellFailure
import app.fresence.model.shell.ShellHost
import app.fresence.model.shell.ShellLink
import app.fresence.model.shell.ShellRemoval
import fresence.local.v1.Config
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.moveTo
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val LOOKS_EVERY = 250.milliseconds
private val RUNS_FOR = 30.minutes
private val OPENS_WITHIN = 5.seconds

@Serializable
private class Note(val turnedOnApi: Boolean)

/** The directories of the host: `run` is the shell before a run, `link` what the last run changed, `undone` what could not be taken back whole. */
private class Kept(directory: Path) {
    val run: Path = directory.resolve("run")
    val next: Path = directory.resolve("next")
    val link: Path = directory.resolve("link")
    val undone: Path = directory.resolve("undone")
    val note: Path = directory.resolve("note.json")
}

private class Taken(val copy: ShellCopy, val found: FoundShell, val access: FolderAccess)

/** Connects the tiles to the desktop shell: one agent that writes only the shell's folder, and the way back. */
internal class DesktopShellHost(
    private val env: CoreEnv,
    private val modulePath: Path,
    configHome: Path,
    directory: Path,
    runDirectory: Path,
    /** The sizes of the tiles placed in a shell, written by the module. */
    private val placed: Path,
    private val config: () -> Config,
    private val editConfig: suspend ((Config) -> Config) -> Unit,
    private val turn: AgentTurn,
    private val agentSearch: AgentSearch = AgentSearch(),
) : ShellHost {
    private enum class End { EXITED, OUT_OF_TIME }

    private val mutex = Mutex()
    private val kept = Kept(directory)
    private val runFiles = RunFiles(runDirectory, env.log)
    private val shells = ShellSearch(modulePath, configHome) { file, e -> env.log.warn("shell_unreadable", "file" to file.fileName, cause = e) }
    private val mutableLink = MutableStateFlow<ShellLink>(ShellLink.Looking)
    private var job: Job? = null

    @Volatile private var found = FoundShell(ready = null, folder = null)

    @Volatile private var process: AgentProcess? = null

    override val link: StateFlow<ShellLink> = mutableLink.asStateFlow()

    /** Gives back what a killed app left half done, then looks. */
    suspend fun start() = mutex.withLock {
        val restored = onDisk {
            runFiles.left()?.kill()
            runFiles.clear()
            ShellCopy.left(kept.run)?.let(::restore)
        }
        if (restored != null) endApi()
        show(ShellFailure.NotRestored.takeIf { restored == false })
    }

    private val atWork get() = mutableLink.value is ShellLink.Connecting && job?.isActive == true

    override suspend fun look() = mutex.withLock {
        if (!atWork) show((mutableLink.value as? ShellLink.Ready)?.failed)
    }

    private suspend fun show(failed: ShellFailure? = null) {
        found = withContext(env.dispatchers.io) { shells.find() }
        val ready = found.ready
        val difference = standing()
        mutableLink.value = when {
            difference != null -> ShellLink.Connected(ready?.shown, opensList = opens(), byHand = false)
            ready != null && wiredByHand(ready) -> ShellLink.Connected(ready.shown, opensList = opens(), byHand = true)
            else -> ShellLink.Ready(ready?.shown, folder = found.folder != null, failed)
        }
    }

    private fun opens() = found.ready?.description?.open.orEmpty().isNotEmpty()

    private suspend fun standing(): ShellDifference? = onDisk { ShellDifference.left(kept.link)?.takeIf { it.stands() } }

    private suspend fun wiredByHand(ready: ReadyShell): Boolean = onDisk { hasAll(ready) } == true

    private fun hasAll(ready: ReadyShell): Boolean {
        val folder = found.folder ?: return false
        return ready.files().let { files -> files.isNotEmpty() && files.all { folder.resolve(it).exists() } }
    }

    override suspend fun agents(): List<TileAgentProgram> = withContext(env.dispatchers.io) {
        val picked = config().tile_agent_program
        agentSearch.find().map { agent ->
            val starts = agentSearch.startsInFolder(agent)
            TileAgentProgram(agent.program.id, agent.program.name, starts, picked = starts && agent.program.id == picked)
        }
    }

    override suspend fun models(agent: String): TileAgentModels = withContext(env.dispatchers.io) {
        agentSearch.find().firstOrNull { it.program.id == agent }?.models(config()) ?: TileAgentModels()
    }

    override suspend fun pick(agent: String, model: String?, effort: String?) = editConfig { it.picking(agent, model, effort) }

    override suspend fun connect(agent: String, match: Boolean): Boolean {
        val copied = CompletableDeferred<Boolean>()
        mutex.withLock {
            if (atWork) return false
            show((mutableLink.value as? ShellLink.Ready)?.failed)
            if (mutableLink.value !is ShellLink.Ready) return false
            val folder = found.folder ?: return false
            val program = withContext(env.dispatchers.io) { agentSearch.find() }
                .firstOrNull { it.program.id == agent && agentSearch.startsInFolder(it) } ?: return false
            if (!turn.take()) return false
            // Undispatched, so a scope that is already cancelled still gets to the block that gives the files back.
            job = env.scope.launch(start = CoroutineStart.UNDISPATCHED) { run(program, folder, match, copied) }
                // A stop during the copy is a connect that started; a copy that threw is not.
                .apply { invokeOnCompletion { copied.complete(it == null || it is CancellationException) } }
        }
        return copied.await()
    }

    private fun take(program: FoundAgent, folder: Path, check: () -> Unit): Taken {
        runFiles.prepare()
        val before = ShellCopy.take(folder, kept.run, check)
        keep(kept.note, Note(turnedOnApi = !config().local_api))
        return Taken(before.copy, found, FolderAccess(program.file, folder, modulePath, before.gits))
    }

    override suspend fun handOut(match: Boolean): String {
        editConfig { it.copy(local_api = true) }
        return handedPrompt(found, modulePath, match)
    }

    override suspend fun stop() {
        mutex.withLock { job }?.cancelAndJoin()
    }

    override suspend fun dismiss() = mutex.withLock {
        if (!atWork) show()
    }

    /** The link says it is connecting before the folder is copied: a large shell takes seconds. */
    private suspend fun run(program: FoundAgent, folder: Path, match: Boolean, copied: CompletableDeferred<Boolean>) {
        var end: End? = null
        val startedAt = env.clock.now()
        mutableLink.value = ShellLink.Connecting(found.ready?.shown, program.program.name, startedAt)
        val taken = copy(program, folder)
        copied.complete(taken != null)
        if (taken == null) return
        env.log.info("shell_run_started", "agent" to program.program.id, "known" to (taken.found.ready != null))
        try {
            currentCoroutineContext().ensureActive()
            editConfig { it.copy(tile_agent_program = program.program.id, local_api = true) }
            withContext(env.dispatchers.io + NonCancellable) { open(program, taken, match) }
            end = watch(until = startedAt + RUNS_FOR)
        } catch (e: IOException) {
            env.log.warn("shell_run_not_started", "agent" to program.program.id, cause = e)
            end = End.EXITED
        } finally {
            withContext(NonCancellable) { finish(program, taken, end) }
        }
    }

    private suspend fun copy(program: FoundAgent, folder: Path): Taken? {
        val running = currentCoroutineContext().job
        var taken: Taken? = null
        try {
            taken = onDisk { take(program, folder, running::ensureActive) }
        } finally {
            if (taken == null) withContext(NonCancellable) { drop() }
        }
        return taken
    }

    private suspend fun drop() {
        try {
            onDisk {
                clear(kept.run)
                runFiles.clear()
            }
        } finally {
            turn.give()
            show()
        }
    }

    private fun open(program: FoundAgent, taken: Taken, match: Boolean) {
        val launch = checkNotNull(program.program.folderLaunch)
        val chosen = program.models(config())
        val command = listOf(program.file.toString()) + launch.arguments(taken.access, chosen.model, chosen.effort)
        val prompt = runPrompt(taken.access.folder, modulePath, taken.found.ready, match)
        val environment = launch.environment(RunPlace(program.file, runFiles.settings, env.log))
        val started = AgentProcess.start(command, environment, taken.access.folder, prompt, LastWords())
        process = started
        runFiles.keep(taken.access.folder.toString(), started.handle)
    }

    /** The deadline is a time of day, so the hours a computer slept count too. */
    private suspend fun watch(until: Instant): End {
        while (process?.isAlive() == true) {
            if (env.clock.now() >= until) return End.OUT_OF_TIME
            delay(LOOKS_EVERY)
        }
        return End.EXITED
    }

    private suspend fun finish(program: FoundAgent, taken: Taken, end: End?) {
        val succeeded = end == End.EXITED && process?.exitCode() == 0
        withContext(env.dispatchers.io) { process?.kill() }
        process = null
        val connected = succeeded && onDisk { keepLink(taken) } == true
        val restored = connected || onDisk { restore(taken.copy) } == true
        onDisk { runFiles.clear() }
        try {
            if (!connected) endApi()
        } finally {
            turn.give()
            env.log.info(
                "shell_run_ended",
                "agent" to program.program.id,
                "reason" to (end?.name ?: "STOPPED"),
                "connected" to connected,
                "restored" to restored,
            )
            show(
                when {
                    connected -> null
                    !restored -> ShellFailure.NotRestored
                    end == End.OUT_OF_TIME -> ShellFailure.OutOfTime(program.program.name)
                    end == End.EXITED -> ShellFailure.AgentLeft(program.program.name)
                    else -> null
                },
            )
        }
    }

    /** False when the run did not wire the module or changed what cannot be taken back. */
    private fun keepLink(taken: Taken): Boolean {
        val difference = taken.copy.difference(kept.next)
        val wired = difference.texts().any { "$modulePath" in it } && taken.found.ready?.let(::hasAll) != false
        if (!wired || difference.stuck().isNotEmpty()) return false
        clear(kept.link)
        kept.next.moveTo(kept.link)
        taken.copy.forget()
        return true
    }

    private fun restore(copy: ShellCopy): Boolean {
        val left = copy.difference(kept.next).takeOut()
        clear(kept.undone)
        if (left.isEmpty()) clear(kept.next) else kept.next.moveTo(kept.undone)
        copy.forget()
        return left.isEmpty()
    }

    override suspend fun remove(): ShellRemoval = mutex.withLock {
        if (atWork) return ShellRemoval.Failed
        val difference = standing() ?: return if (found.ready == null) ShellRemoval.Failed else needsAgent(emptyList())
        val stuck = onDisk { difference.stuck() } ?: return ShellRemoval.Failed
        if (stuck.isNotEmpty()) return needsAgent(stuck)
        withContext(NonCancellable) {
            val left = onDisk { difference.takeOut() } ?: return@withContext ShellRemoval.Failed
            onDisk {
                clear(kept.link)
                placed.deleteIfExists()
            }
            try {
                endApi()
            } finally {
                env.log.info("shell_removed", "left" to left.size)
                show()
            }
            ShellRemoval.Done
        }
    }

    private fun needsAgent(files: List<String>) = ShellRemoval.NeedsAgent(files, removalPrompt(found, modulePath, files))

    /** The API was off before the shell needed it. */
    private suspend fun endApi() {
        val turnedOn = onDisk { readKept<Note>(kept.note) }?.turnedOnApi == true
        if (turnedOn && onDisk { editConfig { it.copy(local_api = false) } } == null) return
        onDisk { kept.note.deleteIfExists() }
    }

    override suspend fun openList(): Boolean {
        val command = found.ready?.description?.open.orEmpty()
        if (command.isEmpty()) return false
        return withContext(env.dispatchers.io) { runCommand(*command.toTypedArray(), timeout = OPENS_WITHIN)?.succeeded == true }
    }

    private suspend fun <T> onDisk(work: suspend () -> T): T? = withContext(env.dispatchers.io) {
        try {
            work()
        } catch (e: IOException) {
            env.log.warn("shell_files_failed", cause = e)
            null
        } catch (e: SerializationException) {
            env.log.warn("shell_files_unreadable", cause = e)
            null
        }
    }
}
