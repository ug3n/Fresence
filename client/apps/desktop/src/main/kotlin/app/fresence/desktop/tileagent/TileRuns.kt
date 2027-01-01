package app.fresence.desktop.tileagent

import app.fresence.client.runtime.CoreEnv
import app.fresence.client.tiles.TileBench
import app.fresence.client.tiles.TileTaken
import app.fresence.client.tiles.TileWishHeld
import app.fresence.model.ClientError
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileLineLeft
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
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val LOOKS_EVERY = 250.milliseconds
private const val ASKING = "Call ask, once and before anything is made, only when the answers would make different tiles: first what " +
    "the tile says, then where the data comes from, then the look. Offer only data the sources of a tile can give, and never put " +
    "entering it by hand first when there is another way. An exact request gets no questions. When a call says it is still waiting, stop."
private const val PROMPT = "Make the tile the user asked for with the fresence tools: tile_list tells what they want, " +
    "tile_guide how a tile is written, tile_put stores it. $ASKING Stop when the tile is stored without problems " +
    "and the answer asks for no fix.\n"
private const val CARD_PROMPT = "Make the card the user asked for with the fresence tools: tile_list tells what they want, " +
    "card_guide with the card id what a card is made of, tile_guide how a tile is written, tile_put with card and size stores each tile of your own, " +
    "card_put stores the card. A new card whose plan the user has not drawn yet gets its main tile first, then plan_put, then the rest. " +
    "$ASKING Stop when the card is stored and the answer asks for no fix.\n"

private const val OPEN_PROMPT = "Do what the user asked for with the fresence tools. The request has no kind yet: tile_list tells what they want, " +
    "then call request_kind once, with tile for a new tile, card for a new card or change for a change of the card they were looking at. " +
    "Words that do not say which mean the kind of the place they were typed at, a tile when the place says nothing. " +
    "Then go on as its answer says: tile_guide before writing a tile, card_guide before making a card, tile_put stores a tile, card_put a card. " +
    "Before card_put, a new card whose plan the user has not drawn yet gets its main tile and then plan_put. " +
    "$ASKING Stop when it is stored without problems and the answer asks for no fix.\n"

private val TILE_RUNS_FOR = 10.minutes
internal val CARD_RUNS_FOR = 30.minutes

private fun TileWishHeld.prompt() = when {
    open -> OPEN_PROMPT
    card != null -> CARD_PROMPT
    else -> PROMPT
}

/** What the secret of one run opens: the wish it took. Calls run in `work`, which ends with the run. */
internal class RunPass(
    val taken: TileTaken,
    val secret: String,
    val work: CoroutineScope,
    val agent: FoundAgent? = null,
    /** Started again by the app after a quit; such a run is not started a third time. */
    val resumed: Boolean = false,
) {
    @Volatile var made = false

    @Volatile var cardMade = false

    @Volatile var forCard = false

    private val asking = AtomicInteger()

    val waitsForUser get() = asking.get() > 0

    suspend fun <T> askingUser(call: suspend () -> T): T {
        asking.incrementAndGet()
        return try {
            call()
        } finally {
            asking.decrementAndGet()
        }
    }

    private val lines = ConcurrentHashMap<String, TileLineLeft>()

    /** What the shell line of a put program was left at, the unallowed one first when a card has several. */
    val left get() = lines.values.minOrNull()

    fun leftAt(tile: String, line: TileLineLeft?) {
        if (line == null) lines.remove(tile) else lines[tile] = line
    }

    /** The id the wish stood at when last seen: a change moves it, and it is gone once stored. */
    @Volatile var tile = taken.tile
}

internal suspend fun <T> RunPass?.whileAsking(call: suspend () -> T): T = if (this == null) call() else askingUser(call)

/** The one agent the app runs itself, from a tap to the end of its process. */
internal class TileRuns(
    private val env: CoreEnv,
    private val bench: TileBench,
    private val config: () -> Config,
    private val editConfig: suspend ((Config) -> Config) -> Unit,
    directory: Path,
    private val search: AgentSearch = AgentSearch(),
    private val turn: AgentTurn = AgentTurn(),
    private val fresh: FreshLook = FreshLook(env.log, env.dispatchers.io),
) : AutoCloseable {
    private enum class End { EXITED, NOT_ASKED, OUT_OF_TIME }

    private val mutex = Mutex()
    private val notes = Mutex()
    private val files = RunFiles(directory, env.log)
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
        search.find().firstOrNull { it.program.id == agent }?.models(config()) ?: TileAgentModels()
    }

    suspend fun pick(agent: String, model: String?, effort: String?) = editConfig { it.picking(agent, model, effort) }

    /** Ends what the last start of the app left, and tells the run it cut short, once, while its request is the same. */
    suspend fun recover(): RunFiles.Cut? = mutex.withLock {
        if (mutableState.value is TileRun.Drawing) return@withLock null
        val left = withContext(env.dispatchers.io) { files.left()?.also { it.kill() } }
        if (left != null) bench.putBackOnceLoaded(left.tile)
        val cut = withContext(env.dispatchers.io) { files.cut() }
        clearFiles()
        clearFiles(files::forgetCut)
        cut?.takeIf { bench.madeAtOnceLoaded(it.tile) == it.madeAt }
    }

    private suspend fun clearFiles(clear: () -> Unit = files::clear) = withContext(env.dispatchers.io) {
        try {
            clear()
        } catch (e: IOException) {
            env.log.warn("tile_run_files_kept", cause = e)
        }
    }

    suspend fun start(tile: String, agent: String, url: String, resumed: Boolean = false): Boolean = mutex.withLock {
        if (closed || mutableState.value is TileRun.Drawing) return false
        val found = withContext(env.dispatchers.io) { search.find().firstOrNull { it.program.id == agent && search.starts(it) } } ?: return false
        if (!turn.take()) return false
        withContext(NonCancellable) {
            var started: Job? = null
            try {
                val taken = bench.take(tile, newSecret(SESSION_BYTES)) ?: return@withContext false
                // Undispatched, so a scope that is already cancelled still gets to the block that gives the wish back.
                started = env.scope.launch(start = CoroutineStart.UNDISPATCHED) { run(found, taken, url, resumed) }
            } finally {
                if (started == null) turn.give()
            }
            job = started
            editConfig { it.copy(tile_agent_program = agent) }
            true
        }
    }

    suspend fun stop() {
        job?.cancelAndJoin()
    }

    /** Starts anew a run that was left at the person, once they have answered here or on another device. */
    suspend fun goOn(start: suspend (tile: String, agent: String) -> Boolean) {
        for (left in editWaiting { runs -> runs.filter { bench.standing(it.tile, it.madeAt) != null } }) {
            val free = bench.standing(left.tile, left.madeAt)?.takeIf { it.free } ?: continue
            if (start(free.tile, config().tile_agent_program.ifEmpty { left.agent })) return
        }
    }

    suspend fun forgetWaiting() {
        editWaiting { emptyList() }
    }

    private suspend fun leftAtPerson(given: RunPass, agent: FoundAgent, left: Boolean) {
        editWaiting { runs ->
            val others = runs.filterNot { it.madeAt == given.taken.madeAt }
            if (left) others + RunFiles.Waiting(given.tile, agent.program.id, given.taken.madeAt) else others
        }
    }

    private suspend fun editWaiting(change: (List<RunFiles.Waiting>) -> List<RunFiles.Waiting>) = notes.withLock {
        withContext(env.dispatchers.io) {
            try {
                val held = files.waiting()
                change(held).also { if (it != held) files.keepWaiting(it) }
            } catch (e: IOException) {
                env.log.warn("tile_run_files_kept", cause = e)
                emptyList()
            }
        }
    }

    /** Stops the run for an app that quits: the next start of the app takes it up again. */
    suspend fun quit() {
        closed = true
        stop()
    }

    override fun close() {
        closed = true
        pass?.work?.cancel()
        pass = null
        process?.kill()
        fresh.close()
        job?.cancel()
    }

    fun called(pass: RunPass) = mutableState.update { run ->
        if (run is TileRun.Drawing && this.pass === pass) run.copy(tile = pass.tile, calledAt = env.clock.now()) else run
    }

    /** What bothers somebody new to the picture, asked of the program that draws; null when nobody looks or nothing does. */
    suspend fun look(shown: Shown, run: RunPass?, client: String?): String? {
        val agent = (run?.agent ?: agentOf(client))?.takeIf(search::looks) ?: return null
        if (!fresh.isFirst(shown.request)) return null
        looking(run, true)
        try {
            return fresh.at(shown, agent)
        } finally {
            looking(run, false)
        }
    }

    private suspend fun agentOf(client: String?): FoundAgent? = withContext(env.dispatchers.io) {
        search.find().firstOrNull { client != null && it.program.look?.client == client }
    }

    private fun looking(pass: RunPass?, on: Boolean) = mutableState.update { run ->
        if (run is TileRun.Drawing && pass != null && this.pass === pass) run.copy(looking = on) else run
    }

    private suspend fun run(found: FoundAgent, taken: TileTaken, url: String, resumed: Boolean) {
        val work = CoroutineScope(env.scope.coroutineContext + SupervisorJob(env.scope.coroutineContext.job))
        val given = RunPass(taken, newSecret(TOKEN_BYTES), work, found, resumed)
        var end: End? = null
        words = LastWords(given.secret, said = checkNotNull(found.program.launch).said)
        val startedAt = env.clock.now()
        mutableState.value = TileRun.Drawing(taken.tile, found.program.name, startedAt)
        pass = given
        env.log.info("tile_run_started", "agent" to found.program.id)
        val wish = bench.asked(taken)
        given.forCard = wish?.card != null
        val prompt = wish?.prompt() ?: PROMPT
        try {
            withContext(env.dispatchers.io + NonCancellable) { open(found, given, url, prompt) }
            end = watch(given, startedAt)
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
        files.write(launch.files(url, given.secret, runToolNames))
        val taken = found.models(config())
        val command = listOf(found.file.toString()) + launch.arguments(url, taken.model, taken.effort)
        val environment = launch.environment(url, RunPlace(found.file, files.settings, env.log)) + (SECRET_ENV to given.secret)
        val started = AgentProcess.start(command, environment, files.work, launch.input(prompt), checkNotNull(words))
        process = started
        if (closed) started.kill()
        files.keep(given.taken.tile, started.handle)
        if (!given.resumed) files.cutBy(given.tile, found.program.id, given.taken.madeAt)
    }

    /** The deadline is a time of day, so the hours a computer slept count too. */
    private suspend fun watch(given: RunPass, startedAt: Instant): End {
        var waited = Duration.ZERO
        var looked = startedAt
        var noted = given.tile
        var asked = false
        while (process?.isAlive() == true) {
            val wish = bench.asked(given.taken) ?: return End.NOT_ASKED
            given.forCard = wish.card != null
            // Noted at once: an app that dies while the agent waits for the answers still goes on with them.
            if (wish.waits && !asked) {
                asked = true
                given.agent?.let { leftAtPerson(given, it, true) }
            }
            if (!given.resumed && given.tile != noted) {
                noted = given.tile
                given.agent?.let { withContext(env.dispatchers.io) { files.cutBy(noted, it.program.id, given.taken.madeAt) } }
            }
            val runsFor = if (wish.card == null) TILE_RUNS_FOR else CARD_RUNS_FOR
            val now = env.clock.now()
            if (given.waitsForUser) waited += now - looked
            looked = now
            if (now >= startedAt + runsFor + waited) return End.OUT_OF_TIME
            delay(LOOKS_EVERY)
        }
        return End.EXITED
    }

    private suspend fun finish(found: FoundAgent, given: RunPass, end: End?) {
        pass = null
        given.work.cancel()
        withContext(env.dispatchers.io) { process?.kill() }
        val signedOut = end == End.EXITED && process?.exitCode() != 0 && found.program.signedOut?.let { it in said() } == true
        process = null
        given.work.coroutineContext.job.cancelAndJoin()
        val wish = bench.asked(given.taken)
        val waits = wish?.waits == true
        leftAtPerson(given, found, waits || wish?.unread == true)
        if (leaves(given)) clearFiles() else clearFiles(files::clearAgent)
        if (!closed) clearFiles(files::forgetCut)
        turn.give()
        env.log.info("tile_run_ended", "agent" to found.program.id, "reason" to (end?.name ?: "STOPPED"), "saved" to given.made)
        val stored = given.cardMade || given.made && !given.forCard
        val done = TileRun.Made(given.tile, found.program.name, card = given.cardMade, line = given.left).takeIf { stored }
        mutableState.value = when (end) {
            End.EXITED, End.OUT_OF_TIME -> done ?: if (waits) {
                TileRun.Waits(given.tile, found.program.name)
            } else {
                TileRun.Failed(given.tile, found.program.name, outOfTime = end == End.OUT_OF_TIME, signedOut = signedOut)
            }
            End.NOT_ASKED -> done
            null -> null
        }
    }

    /** False when the account kept the wish as taken: the files stay, so the next start of the app gives it back. */
    private suspend fun leaves(given: RunPass): Boolean = try {
        bench.left(given.taken.session)
        true
    } catch (e: ClientError) {
        env.log.warn("tile_run_wish_kept", cause = e)
        false
    }
}
