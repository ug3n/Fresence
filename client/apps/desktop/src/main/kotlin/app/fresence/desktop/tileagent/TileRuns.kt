package app.fresence.desktop.tileagent

import app.fresence.client.runtime.CoreEnv
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileTaken
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileRun
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.file.Path
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val LOOKS_EVERY = 250.milliseconds
private const val PROMPT = "Make the tile the user asked for with the fresence tools: tile_list tells what they want, " +
    "tile_guide how a tile is written, tile_put stores it. Ask nothing, nobody reads your answer. Stop when the tile is stored without problems.\n"
private const val CARD_PROMPT = "Make the card the user asked for with the fresence tools: tile_list tells what they want, " +
    "card_guide with the card id what a card is made of, tile_guide how a tile is written, tile_put with card and size stores each tile of your own, " +
    "card_put stores the card. Ask nothing, nobody reads your answer. Stop when the card is stored.\n"

private enum class Making(val prompt: String, val runsFor: Duration) {
    TILE(PROMPT, 10.minutes),
    CARD(CARD_PROMPT, 30.minutes),
}

/** What the secret of one run opens: the wish it took. Calls run in `work`, which ends with the run. */
internal class RunPass(val taken: TileTaken, val secret: String, val work: CoroutineScope) {
    @Volatile var made = false
}

/** The one agent the app runs itself, from a tap to the end of its process. */
internal class TileRuns(
    private val env: CoreEnv,
    private val bench: TileBench,
    private val config: () -> Config,
    private val editConfig: suspend ((Config) -> Config) -> Unit,
    directory: Path,
    private val search: AgentSearch = AgentSearch(),
) : AutoCloseable {
    private enum class End { EXITED, NOT_ASKED, OUT_OF_TIME }

    private val mutex = Mutex()
    private val files = RunFiles(directory)
    private val mutableState = MutableStateFlow<TileRun?>(null)
    private var job: Job? = null

    @Volatile private var words: LastWords? = null

    @Volatile private var process: AgentProcess? = null

    @Volatile private var closed = false

    /** Null as soon as a run ends, whatever still holds its secret. */
    @Volatile var pass: RunPass? = null
        private set

    val state: StateFlow<TileRun?> = mutableState.asStateFlow()

    fun said(): String = words?.text().orEmpty()

    suspend fun agents(): List<TileAgentProgram> = withContext(env.dispatchers.io) {
        val picked = config().tile_agent_program
        search.find().map { found ->
            val starts = search.starts(found)
            TileAgentProgram(found.program.id, found.program.name, starts, picked = starts && found.program.id == picked)
        }
    }

    suspend fun models(agent: String): TileAgentModels = withContext(env.dispatchers.io) {
        search.find().firstOrNull { it.program.id == agent }?.let(::chosen) ?: TileAgentModels()
    }

    /** A pick of a model that left the catalog falls back to the default. */
    private fun chosen(found: FoundAgent): TileAgentModels {
        val offered = found.program.models(found.file)
        val model = config().tile_agent_models[found.program.id]?.takeIf { id -> offered.models.any { it.id == id } } ?: offered.model
        val efforts = offered.models.firstOrNull { it.id == model }?.efforts
        val effort = config().tile_agent_efforts[found.program.id]?.takeIf { efforts == null || it in efforts } ?: offered.effort
        return offered.copy(model = model, effort = effort)
    }

    suspend fun pick(agent: String, model: String?, effort: String?) = editConfig { config ->
        config.copy(
            tile_agent_program = agent,
            tile_agent_models = if (model == null) config.tile_agent_models else config.tile_agent_models + (agent to model),
            tile_agent_efforts = if (effort == null) config.tile_agent_efforts else config.tile_agent_efforts + (agent to effort),
        )
    }

    /** Ends what the last start of the app left when it was killed. */
    suspend fun recover() = mutex.withLock {
        val left = withContext(env.dispatchers.io) { files.left()?.also { it.kill() } } ?: return@withLock
        bench.putBackOnceLoaded(left.tile)
        clearFiles()
    }

    private suspend fun clearFiles() = withContext(env.dispatchers.io) {
        try {
            files.clear()
        } catch (e: IOException) {
            env.log.warn("tile_run_files_kept", cause = e)
        }
    }

    suspend fun start(tile: String, agent: String, url: String): Boolean = mutex.withLock {
        if (closed || job?.isActive == true) return false
        val found = withContext(env.dispatchers.io) { search.find() }.firstOrNull { it.program.id == agent && search.starts(it) } ?: return false
        withContext(NonCancellable) {
            val taken = bench.take(tile, newSecret(SESSION_BYTES)) ?: return@withContext false
            editConfig { it.copy(tile_agent_program = agent) }
            // Undispatched, so a scope that is already cancelled still gets to the block that gives the wish back.
            job = env.scope.launch(start = CoroutineStart.UNDISPATCHED) { run(found, taken, url) }
            true
        }
    }

    suspend fun stop() {
        job?.cancelAndJoin()
    }

    override fun close() {
        closed = true
        pass?.work?.cancel()
        pass = null
        process?.kill()
        job?.cancel()
    }

    fun called(pass: RunPass) = mutableState.update { run ->
        if (run is TileRun.Drawing && this.pass === pass) run.copy(calledAt = env.clock.now()) else run
    }

    private suspend fun run(found: FoundAgent, taken: TileTaken, url: String) {
        val given = RunPass(taken, newSecret(TOKEN_BYTES), CoroutineScope(env.scope.coroutineContext + SupervisorJob(env.scope.coroutineContext.job)))
        var end: End? = null
        words = LastWords(given.secret)
        val startedAt = env.clock.now()
        mutableState.value = TileRun.Drawing(taken.tile, found.program.name, startedAt)
        pass = given
        env.log.info("tile_run_started", "agent" to found.program.id)
        val making = if (bench.asked(taken)?.card == null) Making.TILE else Making.CARD
        try {
            withContext(env.dispatchers.io + NonCancellable) { open(found, given, url, making.prompt) }
            end = watch(taken, until = startedAt + making.runsFor)
        } catch (e: IOException) {
            env.log.warn("tile_run_not_started", "agent" to found.program.id, cause = e)
            words?.add(e.message.orEmpty())
            end = End.EXITED
        } finally {
            withContext(NonCancellable) { finish(found, given, end) }
        }
    }

    private fun open(found: FoundAgent, given: RunPass, url: String, prompt: String) {
        val launch = checkNotNull(found.program.launch)
        files.prepare()
        val taken = chosen(found)
        val command = listOf(found.file.toString()) + launch.arguments(url, taken.model, taken.effort)
        val environment = launch.environment(url, files.settings) + (SECRET_ENV to given.secret)
        val started = AgentProcess.start(command, environment, files.work, prompt, checkNotNull(words))
        process = started
        if (closed) started.kill()
        files.keep(given.taken.tile, started.handle)
    }

    /** The deadline is a time of day, so the hours a computer slept count too. */
    private suspend fun watch(taken: TileTaken, until: Instant): End {
        while (process?.isAlive() == true) {
            if (bench.asked(taken) == null) return End.NOT_ASKED
            if (env.clock.now() >= until) return End.OUT_OF_TIME
            delay(LOOKS_EVERY)
        }
        return End.EXITED
    }

    private suspend fun finish(found: FoundAgent, given: RunPass, end: End?) {
        pass = null
        given.work.cancel()
        withContext(env.dispatchers.io) { process?.kill() }
        process = null
        given.work.coroutineContext.job.cancelAndJoin()
        bench.left(given.taken.session)
        clearFiles()
        env.log.info("tile_run_ended", "agent" to found.program.id, "reason" to (end?.name ?: "STOPPED"), "saved" to given.made)
        mutableState.value = when (end) {
            End.EXITED, End.OUT_OF_TIME ->
                TileRun.Failed(given.taken.tile, found.program.name, outOfTime = end == End.OUT_OF_TIME).takeUnless { given.made }
            End.NOT_ASKED, null -> null
        }
    }
}
