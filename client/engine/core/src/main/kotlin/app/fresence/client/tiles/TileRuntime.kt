package app.fresence.client.tiles

import app.fresence.client.collect.Elements
import app.fresence.client.identity.IdentityState
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.catchNonCancel
import app.fresence.model.RoomId
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileSize
import fresence.content.v1.Element
import fresence.content.v1.Scene
import fresence.content.v1.TileProgram
import fresence.content.v1.TileState
import fresence.local.v1.Config
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.offsetAt
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonObject
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal val SHELL_TIMEOUT = 15.seconds
private val DEFAULT_EVERY = 5.minutes
private val LEAST_EVERY = 10.seconds
private val LEAST_FETCH = 30.seconds
private val AWAY_EVERY = 5.minutes
private val FIRST_RETRY = 1.minutes
private val LONGEST_RETRY = 1.hours
private val MIDNIGHT_CHECK = 10.minutes

internal enum class TileAttention { PRESENT, AWAY, INCOGNITO }

/** A program this device draws: in the sizes its cards have, with the shell line the user approved here. */
internal data class OwnTile(val program: TileProgram, val sizes: Set<TileSize>, val approvedLine: String?)

internal fun ownTiles(id: IdentityState, config: Config): Map<String, OwnTile> {
    val ready = id as? IdentityState.Ready ?: return emptyMap()
    val content = ready.content
    val sizes = (listOfNotNull(content.main_card) + content.room_cards.values)
        .flatMap { Elements.sceneSizes(it, ready.device).entries }
        .groupBy({ it.key.removePrefix(TILE_PREFIX) }, { it.value })
    return content.tiles.filterKeys { it in sizes }.mapValues { (tile, program) ->
        OwnTile(program, sizes.getValue(tile).flatten().toSet(), config.tile_shells[tile])
    }
}

sealed interface TileStatus {
    data object Drawn : TileStatus

    /** The program names a shell line the user has not approved on this device. */
    data class AwaitsApproval(val line: String) : TileStatus

    /** The program names a shell line and this device runs none: another device of the account draws the tile. */
    data object Elsewhere : TileStatus

    /** The source gives nothing; the last drawing stays. */
    data class NoData(val message: String) : TileStatus

    /** The program fails; the last drawing stays. */
    data class Failed(val problem: TileProblem) : TileStatus
}

private val TileStatus.logName get() = when (this) {
    TileStatus.Drawn -> "drawn"
    is TileStatus.AwaitsApproval -> "awaits_approval"
    TileStatus.Elsewhere -> "elsewhere"
    is TileStatus.NoData -> "no_data"
    is TileStatus.Failed -> "failed"
}

// Draws the owner's tiles that are on a card of this device: runs a source at the program's pace, and draws again when
// the data, the program, a knob, the size, what the tile remembers or the day changes. With the user away a source runs
// at most once in five minutes and an address is not asked at all. In incognito no source runs and no reading comes in,
// so nothing seen then is in the drawing that goes out after it. A failure keeps the last drawing.
internal class TileRuntime(
    private val env: CoreEnv,
    private val tiles: Flow<Map<String, OwnTile>>,
    private val states: Flow<Map<String, TileState>>,
    private val readings: Flow<Map<String, Element>?>,
    private val attention: StateFlow<TileAttention>,
    private val shell: TileShell?,
    private val fetch: suspend (String) -> String,
    private val draw: (tile: String, scenes: Map<TileSize, Scene>, settle: Duration, room: RoomId?, state: Long) -> Unit,
    private val random: Random = Random.Default,
    private val engine: CoroutineDispatcher = TileRunner.engineThread,
    private val sharing: TileSharing? = null,
) {
    private val statuses = MutableStateFlow<Map<String, TileStatus>>(emptyMap())
    private val named = MutableStateFlow<Map<String, Set<String>>>(emptyMap())
    private val held = MutableStateFlow<Map<String, JsonObject>>(emptyMap())
    private val previewed = MutableStateFlow<List<Set<String>>>(emptyList())

    val status: StateFlow<Map<String, TileStatus>> = statuses.asStateFlow()

    /** The data the running programs drew last. */
    val data: StateFlow<Map<String, JsonObject>> = held.asStateFlow()

    /** The readings the programs ask for. */
    val reads: Flow<Set<String>> = combine(named, previewed) { placed, seen -> (placed.values + seen).flatten().toSet() }.distinctUntilChanged()

    /** This device's readings for a program drawn off the card, collected for as long as someone looks. */
    fun readingsFor(names: Set<String>): Flow<Map<String, Element>> = flow {
        previewed.update { it.plusElement(names) }
        try {
            emitAll(readings.filterNotNull())
        } finally {
            previewed.update { it.minusElement(names) }
        }
    }

    suspend fun run(): Unit = coroutineScope {
        val running = mutableMapOf<String, Pair<Live, Job>>()
        tiles.distinctUntilChanged().collect { next ->
            (running.keys - next.keys).forEach { id ->
                running.remove(id)?.second?.cancel()
                statuses.update { it - id }
                named.update { it - id }
                held.update { it - id }
                sharing?.drop(id)
            }
            next.forEach { (id, tile) ->
                val live = running[id]?.first
                if (live != null) live.tile.value = tile else running[id] = Live(id, tile).let { it to launch { it.run() } }
            }
        }
    }

    private class Look(val knobs: JsonObject, val living: Boolean?, val tone: String, val sizes: Set<TileSize>)

    private data class Picture(val scenes: Map<TileSize, Scene>, val state: Long)

    /** `rooms` holds one entry per room of a shared tile, under no room that of any other tile. */
    private class Frame(val look: Look, val rooms: Map<RoomId?, RoomTile>, val inside: Reading?, val outside: Reading?)

    /** The data one source gave; two equal ones differ, since a render may read the clock. */
    private class Reading(val data: JsonObject)

    private inner class Live(private val id: String, first: OwnTile) {
        val tile = MutableStateFlow(first)
        private var drawn = emptyMap<RoomId?, Picture>()
        private var shown: Frame? = null
        private var sourceFailure: String? = null
        private var fitting: JsonObject? = null

        private val texts get() = tile.map { Triple(it.program.code, it.program.source, it.approvedLine) }.distinctUntilChanged()

        suspend fun run() = texts.collectLatest { (code, part, line) ->
            held.update { it - id }
            val runner = TileRunner(id, code, part, engine)
            when (val described = runner.describe(env.clock.now().toEpochMilliseconds())) {
                is TileResult.Failed -> failed(described.problem)
                is TileResult.Ok -> start(runner, described.value, line)
            }
        }

        private suspend fun start(runner: TileRunner, declared: TileDeclaration, line: String?) {
            named.update { it + (id to declared.app.toSet()) }
            sourceFailure = null
            if (!declared.isShared()) sharing?.offer(id, null)
            when {
                declared.shell == null || declared.shell == line && shell != null -> {
                    statuses.update { it - id }
                    play(runner, declared)
                }

                shell == null -> report(TileStatus.Elsewhere)
                else -> report(TileStatus.AwaitsApproval(declared.shell))
            }
        }

        private suspend fun play(runner: TileRunner, declared: TileDeclaration) = coroutineScope {
            val outside = MutableStateFlow<Reading?>(null)
            val beat = MutableStateFlow(0)
            keepTime(declared, beat)
            sourceOf(declared)?.let { source -> launch { follow(runner, declared, source, outside) } }
            val looks = tile.map { listOf(it.program.knobs, it.program.living, it.program.tone) to it }
                .distinctUntilChanged { old, new -> old.first == new.first && old.second.sizes == new.second.sizes }
                .map { (_, own) -> Look(own.program.knobs.toJson(), own.program.living, own.program.tone, own.sizes) }
            combine(looks, memories(declared), insides(declared), outside, beat) { look, states, inside, outer, _ -> Frame(look, states, inside, outer) }
                .conflate()
                .collect { frame -> render(runner, declared, frame) }
        }

        private fun memories(declared: TileDeclaration): Flow<Map<RoomId?, RoomTile>> {
            val own = states.map { RoomTile(it[id]) }.distinctUntilChanged()
            val rooms = sharing?.takeIf { declared.isShared() }?.states(id) ?: return own.map { mapOf(null to it) }
            return combine(own, rooms) { mine, held -> buildMap<RoomId?, RoomTile> { if (held.isEmpty()) put(null, mine) else putAll(held) } }
                .distinctUntilChanged()
        }

        private fun CoroutineScope.keepTime(declared: TileDeclaration, beat: MutableStateFlow<Int>) {
            launch { attention.drop(1).collect { if (it == TileAttention.PRESENT) beat.update(Int::inc) } }
            launch { midnights().drop(1).collect { beat.update(Int::inc) } }
            if (declared.every == null || sourceOf(declared) != null) return
            launch {
                while (true) {
                    pause(declared.pace(LEAST_EVERY), env.clock.now())
                    beat.update(Int::inc)
                }
            }
        }

        private fun insides(declared: TileDeclaration): Flow<Reading?> {
            if (declared.app.isEmpty()) return flowOf(null)
            return readings.filterNotNull()
                .mapNotNull { tileData(declared, it, env.clock.now().toEpochMilliseconds()) }
                .distinctUntilChanged()
                .conflate()
                .transform<JsonObject, Reading?> { data ->
                    emit(Reading(data))
                    if (declared.every != null) pause(declared.pace(LEAST_EVERY), env.clock.now())
                }
                .onStart { emit(null) }
        }

        private suspend fun follow(runner: TileRunner, declared: TileDeclaration, source: Source, outside: MutableStateFlow<Reading?>) {
            val backoff = Backoff(FIRST_RETRY, LONGEST_RETRY, random)
            while (true) {
                attention.first { source.runsAt(it) }
                val since = env.clock.now()
                val read = outsideIncognito {
                    catchNonCancel({ e -> TileResult.Failed(TileProblem.Thrown(e.message ?: e::class.simpleName.orEmpty(), null)) }) {
                        runner.read(source.read(), declared.keys, since.toEpochMilliseconds())
                    }
                } ?: continue
                val pace = declared.pace(source.least)
                when (read) {
                    is TileResult.Ok -> {
                        sourceFailure = null
                        outside.value = Reading(read.value)
                        backoff.reset()
                        pause(pace, since, source)
                    }

                    is TileResult.Failed -> {
                        val message = (read.problem as? TileProblem.Thrown)?.message ?: read.problem.toString()
                        sourceFailure = message
                        report(TileStatus.NoData(message))
                        pause(maxOf(pace, backoff.next()), since, source)
                    }
                }
            }
        }

        private suspend fun render(runner: TileRunner, declared: TileDeclaration, frame: Frame) {
            val sourced = declared.shell != null || declared.url != null
            if (sourced && frame.outside == null || declared.app.isNotEmpty() && frame.inside == null) return
            var data = if (sourced || frame.inside != null) JsonObject(frame.inside?.data.orEmpty() + frame.outside?.data.orEmpty()) else null
            val share = sharing?.takeIf { declared.isShared() }
            if (data != null && share != null) data = fitting(data) ?: return
            if (data != null) held.update { it + (id to data) }
            share?.offer(id, SharedProgram(runner.code, frame.look.knobs, data, frame.look.living, frame.look.tone))
            val now = env.clock.now()
            val results = frame.rooms.values.distinct().associateWith { room ->
                val remembered = if (declared.stateful) room.state ?: TileState() else null
                frame.look.sizes.associateWith { size -> runner.render(input(size, frame.look, data, now, remembered, room.people)) }
            }
            show(frame, results, shared = share != null)
        }

        // Data over the bound of a shared state is not drawn; the last that fit stays.
        private fun fitting(data: JsonObject): JsonObject? {
            if (dataFits(data)) fitting = data else env.log.warn("tile_data_too_large", "tile" to id)
            return fitting
        }

        private fun input(size: TileSize, look: Look, data: JsonObject?, now: Instant, remembered: TileState?, people: Map<String, String>) = TileInput(
            cols = size.cols,
            rows = size.rows,
            now = now.toEpochMilliseconds(),
            data = data,
            knobs = look.knobs,
            zoneMinutes = zoneMinutes(now),
            living = look.living,
            tone = look.tone,
            remembered = remembered,
            people = people,
        )

        private fun show(frame: Frame, results: Map<RoomTile, Map<TileSize, TileResult<Scene>>>, shared: Boolean) {
            val problem = results.values.firstNotNullOfOrNull { sizes -> sizes.values.firstNotNullOfOrNull { (it as? TileResult.Failed)?.problem } }
            if (problem == null) report(sourceFailure?.let(TileStatus::NoData) ?: TileStatus.Drawn) else failed(problem)
            val last = shown
            shown = frame
            drawn = frame.rooms.mapValues { (room, tile) ->
                val before = drawn[room] ?: Picture(emptyMap(), 0)
                val made = results.getValue(tile)
                val scenes = made.mapNotNull { (size, result) ->
                    ((result as? TileResult.Ok)?.value ?: before.scenes[size])?.let { size to it }
                }.toMap()
                // A size that failed keeps its old scene, which this state did not render.
                val state = if (shared && made.values.all { it is TileResult.Ok }) (tile.state ?: TileState()).stateHash() else 0L
                val next = Picture(scenes, state)
                if (scenes.isEmpty() || next == before) return@mapValues before
                val byHand = last != null && (last.look !== frame.look || room in last.rooms && last.rooms[room]?.state != tile.state)
                draw(id, scenes, if (byHand) TAPS_SETTLE else Duration.ZERO, room, state)
                next
            }
        }

        private fun failed(problem: TileProblem) = report(TileStatus.Failed(problem))

        private fun report(status: TileStatus) {
            if (statuses.value[id] == status) return
            statuses.update { it + (id to status) }
            if (status != TileStatus.Drawn) env.log.info("tile_not_drawn", "tile" to id, "status" to status.logName)
        }
    }

    private class Source(val least: Duration, val asksNetwork: Boolean, val read: suspend () -> String) {
        fun runsAt(attention: TileAttention) = when (attention) {
            TileAttention.PRESENT -> true
            TileAttention.AWAY -> !asksNetwork
            TileAttention.INCOGNITO -> false
        }
    }

    private fun sourceOf(declared: TileDeclaration): Source? {
        val line = declared.shell
        val url = declared.url
        return when {
            line != null -> Source(LEAST_EVERY, asksNetwork = false) { shell?.run(line, SHELL_TIMEOUT) ?: awaitCancellation() }
            url != null -> Source(LEAST_FETCH, asksNetwork = true) { fetch(url) }
            else -> null
        }
    }

    // Null when incognito began before the block ended; the block is cancelled then.
    private suspend fun <T : Any> outsideIncognito(block: suspend () -> T): T? = coroutineScope {
        val work = async { block() }
        val watch = launch {
            attention.first { it == TileAttention.INCOGNITO }
            work.cancel()
        }
        work.join()
        watch.cancel()
        if (work.isCancelled || attention.value == TileAttention.INCOGNITO) null else work.await()
    }

    // The midnight ahead, each once. A delay does not count the time the machine slept, hence the short steps.
    private fun midnights(): Flow<Instant> = flow {
        while (true) {
            val now = env.clock.now()
            val ahead = nextMidnight(now)
            emit(ahead)
            delay(minOf(ahead - now, MIDNIGHT_CHECK))
        }
    }.distinctUntilChanged()

    private fun TileDeclaration.pace(least: Duration): Duration = maxOf(every?.seconds ?: DEFAULT_EVERY, least)

    private suspend fun pause(gap: Duration, since: Instant, source: Source? = null) {
        attention.transformLatest { at ->
            val runs = source?.runsAt(at) ?: (at != TileAttention.INCOGNITO)
            if (!runs) awaitCancellation()
            delay(since + (if (at == TileAttention.AWAY) maxOf(gap, AWAY_EVERY) else gap) - env.clock.now())
            emit(Unit)
        }.first()
    }
}

internal fun zoneMinutes(at: Instant, zone: TimeZone = TimeZone.currentSystemDefault()): Int = zone.offsetAt(at).totalSeconds.seconds.inWholeMinutes.toInt()

internal fun nextMidnight(after: Instant, zone: TimeZone = TimeZone.currentSystemDefault()): Instant =
    after.toLocalDateTime(zone).date.plus(1, DateTimeUnit.DAY).atStartOfDayIn(zone)
