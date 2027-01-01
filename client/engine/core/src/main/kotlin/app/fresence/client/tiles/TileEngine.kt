package app.fresence.client.tiles

import app.fresence.client.runtime.SystemClock
import app.fresence.client.store.afterRealTime
import app.fresence.client.store.deepStackThread
import app.fresence.model.tiles.OrderedTouch
import app.fresence.model.tiles.TileReplay
import app.fresence.protocol.TILE_DRAWING_STATE_MAX_BYTES
import app.fresence.protocol.TILE_STATE_MAX_BYTES
import app.fresence.protocol.TILE_STROKE_MAX_BYTES
import app.fresence.protocol.TILE_VALUE_MAX_BYTES
import fresence.content.v1.Scene
import fresence.content.v1.TileArt
import fresence.content.v1.TileState
import fresence.content.v1.TileTouch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.job
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val THREAD_STACK_BYTES = 8L * 1024 * 1024
internal val RunTimeout = 250.milliseconds

// A good program that a busy device stopped gets this once; the budget keeps it far below on a free one.
internal val SecondTimeout = 1.seconds

// Every device loads the program of an act at this time, so a clock read outside of `on` gives all of them one state.
private const val ACT_LOAD_TIME = 0L

/** The bound of the value a touch carries. */
internal fun valueFits(number: Double?, text: String?, drag: Boolean = false): Boolean {
    val bytes = text?.encodeUtf8()?.size ?: 0
    return bytes <= (if (drag) TILE_STROKE_MAX_BYTES else TILE_VALUE_MAX_BYTES) && number?.isFinite() != false
}

/**
 * One program in the engine all programs share. Every run starts from what the engine held right after the program was
 * loaded, so nothing one run changes reaches the next one or another program.
 */
internal class TileEngine(
    private val tileId: String,
    private val code: String,
    private val drag: Boolean = false,
    private val thread: CoroutineDispatcher = wasmThread,
    private val atOwner: Boolean = false,
    private val clock: () -> Duration = SystemClock::monotonic,
    private val file: String = TILE_FILE,
    private val newApi: Boolean = TileApi.open,
) : TileReplay,
    AutoCloseable {
    private val kept = MutableStateFlow<LoadedProgram?>(null)
    internal val loaded: Boolean get() = kept.value != null

    private data class Start(val state: TileState, val owner: ByteString, val zoneMinutes: Int)

    private data class Input(val author: ByteString, val device: ByteString, val touch: TileTouch)

    private class Ran(val input: Input, val after: TileState)

    private class Replayed(val start: Start, val ran: List<Ran>)

    private val replayed = MutableStateFlow<Replayed?>(null)

    private val ranSoFar = MutableStateFlow(0)
    internal val runs = ranSoFar.asStateFlow()

    private val tookSoFar = MutableStateFlow(Duration.ZERO)

    /**
     * What the program took on its thread. Neither the wait for the thread nor the first engine of the process is in it:
     * that one loads the engine's own classes, most of a second on a slow device.
     */
    val took: Duration get() = tookSoFar.value

    private val usedSoFar = MutableStateFlow(Duration.ZERO)

    /** As `took`, without what the thread spent waiting for a processor. */
    val used: Duration get() = usedSoFar.value

    suspend fun act(state: TileState, act: TileAct): TileResult<TileTurn> {
        val request = request("act", seed(0, ByteString.EMPTY, act.now), act.now, actInput(state, act), loadedAt = ACT_LOAD_TIME)
        return when (val output = patiently(request).flat()) {
            is TileResult.Failed -> output
            is TileResult.Ok -> turnOf(output.value, act.now)
        }
    }

    suspend fun added(state: TileState, act: TileAct): TileResult<JsonObject> =
        decoded(patiently(request("add", seed(0, ByteString.EMPTY, act.now), act.now, actInput(state, act), loadedAt = ACT_LOAD_TIME)).flat())

    /**
     * The state after all the touches in their order. A touch that fails the same way on every device has no effect. Where
     * the failure depends on the device, the owner goes on too, their state is the truth, and a viewer gets the failure.
     * The runs of the last call are kept, so only what follows an equal beginning runs again. `mayRun` is asked before
     * each run; false ends the replay, and the result is then the state after only the touches run so far.
     */
    suspend fun replay(
        state: TileState,
        touches: List<OrderedTouch>,
        owner: ByteString,
        zoneMinutes: Int,
        mayRun: () -> Boolean = { true },
    ): TileResult<TileState> {
        val start = Start(state, owner, zoneMinutes)
        // The place a touch got in the log is not part of its run.
        val inputs = touches.filter { valueFits(it.touch.number, it.touch.text, drag) }.map { Input(it.author, it.device, it.touch.copy(seq = 0)) }
        val before = replayed.value?.takeIf { it.start == start }?.ran.orEmpty()
        val ran = before.zip(inputs).takeWhile { (ran, input) -> ran.input == input }.mapTo(ArrayList()) { it.first }
        var held = ran.lastOrNull()?.after ?: state
        try {
            for (input in inputs.drop(ran.size)) {
                if (!mayRun()) break
                val turn = when (val started = touched(held, input, owner, zoneMinutes)) {
                    is TileResult.Failed -> return started
                    is TileResult.Ok -> started.value
                }
                when (turn) {
                    is TileResult.Failed -> if (!atOwner && turn.problem.dependsOnDevice()) return turn
                    is TileResult.Ok -> held = turn.value
                }
                ran += Ran(input, held)
            }
        } finally {
            replayed.value = Replayed(start, ran)
        }
        return TileResult.Ok(held)
    }

    /** The outer result is the start of the program, the inner one the state after the touch. */
    private suspend fun touched(held: TileState, input: Input, owner: ByteString, zoneMinutes: Int): TileResult<TileResult<TileState>> {
        val touch = input.touch
        // The clock never goes back.
        val at = maxOf(held.acted_at?.toEpochMilli() ?: 0L, touch.at?.toEpochMilli() ?: 0L)
        val friend = input.author != owner
        val value = touch.number?.let(::JsonPrimitive) ?: touch.text?.let(::JsonPrimitive)
        val act = TileAct(touch.act, at, value, if (friend) input.author.hex() else "", zoneMinutes)
        val seed = seed(touch.round, input.device, touch.n)
        val output = when (val started = patiently(request("act", seed, at, actInput(held, act), friend, ACT_LOAD_TIME))) {
            is TileResult.Failed -> return started
            is TileResult.Ok -> started.value
        }
        return TileResult.Ok(
            when (output) {
                is TileResult.Failed -> output

                // Nothing comes back for an act that is closed to the author.
                is TileResult.Ok -> if (output.value.isEmpty()) TileResult.Ok(held) else turnOf(output.value, at).map { it.after }
            },
        )
    }

    private fun <T, R> TileResult<T>.map(change: (T) -> R): TileResult<R> = when (this) {
        is TileResult.Failed -> this
        is TileResult.Ok -> TileResult.Ok(change(value))
    }

    override suspend fun stateAfter(state: TileState, touches: List<OrderedTouch>, owner: ByteString, zoneMinutes: Int): TileState? =
        (replay(state, touches, owner, zoneMinutes) as? TileResult.Ok)?.value

    /** What a view declares. */
    suspend fun describe(now: Long): TileResult<TileDeclaration> = decoded(patiently(request("describe", tileId.hashCode(), now, "")).flat())

    suspend fun render(input: TileInput): TileResult<Scene> =
        when (val output = patiently(request("render", tileId.hashCode(), input.now, renderInput(input))).flat()) {
            is TileResult.Failed -> output
            is TileResult.Ok -> sceneOf(output.value)
        }

    suspend fun draw(input: TileInput): TileResult<TileArt> =
        when (val output = patiently(request("render", tileId.hashCode(), input.now, renderInput(input))).flat()) {
            is TileResult.Failed -> output
            is TileResult.Ok -> tileArt(output.value, input.cols, input.rows)
        }

    /** Any call of the glue but an act, once and within `limit`. */
    suspend fun call(name: String, now: Long, input: String = "", limit: Duration = RunTimeout): TileResult<String> =
        run(request(name, tileId.hashCode(), now, input), limit).flat()

    override fun close() {
        kept.value = null
        replayed.value = null
    }

    private fun turnOf(output: String, now: Long): TileResult<TileTurn> =
        tileTurn(output, now, if (drag) TILE_DRAWING_STATE_MAX_BYTES else TILE_STATE_MAX_BYTES)

    private class Request(val text: String, val loadedAt: Long)

    private fun request(call: String, seed: Int, now: Long, input: String, friend: Boolean? = null, loadedAt: Long = now): Request {
        val text = buildJsonObject {
            put("call", call)
            put("seed", seed)
            put("now", now)
            friend?.let { put("friend", it) }
            put("input", input)
        }.toString()
        return Request(text, loadedAt)
    }

    private fun seed(round: Int, device: ByteString, n: Long): Int =
        Buffer().writeUtf8(tileId).writeByte(0).writeInt(round).write(device).writeLong(n).sha256().let { hash ->
            Buffer().write(hash).readInt()
        }

    // A pause of the device can take one run over its time.
    private suspend fun patiently(request: Request): TileResult<TileResult<String>> {
        val first = run(request)
        return if (first.flat() == TileResult.Failed(TileProblem.Timeout)) run(request, SecondTimeout) else first
    }

    /** The outer result is the start of the program, the inner one this call. */
    private suspend fun run(request: Request, limit: Duration = RunTimeout): TileResult<TileResult<String>> = withContext(thread) {
        SharedEngine.boot()
        val from = clock()
        val usedBefore = ThreadTime.now()
        try {
            val program = kept.value?.takeIf { it.standsAt(request.loadedAt) } ?: when (val loaded = load(request.loadedAt, limit)) {
                is TileResult.Failed -> return@withContext loaded
                is TileResult.Ok -> loaded.value.also { kept.value = it }
            }
            ranSoFar.update { it + 1 }
            TileResult.Ok(SharedEngine.borrowed { engine -> inTime(limit) { engine.run(program, request.text) } })
        } finally {
            val ran = clock() - from
            tookSoFar.update { it + ran }
            val used = ThreadTime.now() - usedBefore
            usedSoFar.update { it + used }
        }
    }

    private suspend fun load(at: Long, limit: Duration): TileResult<LoadedProgram> =
        SharedEngine.borrowed { engine -> inTime(limit) { engine.load(code, file, tileId.hashCode(), at, newApi) } }

    // The limit starts on the engine's thread, so waiting for it takes nothing from the run. It is real time whatever the
    // dispatcher counts: a program that never ends holds the thread a virtual clock would move on.
    private suspend fun <T> inTime(limit: Duration, run: () -> TileResult<T>): TileResult<T> {
        val running = Job(currentCoroutineContext().job)
        val stop = afterRealTime(limit) { running.cancel() }
        return try {
            withContext(running) { runInterruptible { run() } }
        } catch (_: CancellationException) {
            currentCoroutineContext().ensureActive()
            TileResult.Failed(TileProblem.Timeout)
        } finally {
            stop.close()
            running.complete()
        }
    }

    private fun <T> TileResult<TileResult<T>>.flat(): TileResult<T> = when (this) {
        is TileResult.Failed -> this
        is TileResult.Ok -> value
    }

    private fun TileProblem.dependsOnDevice() = this == TileProblem.Timeout || this == TileProblem.Memory || this is TileProblem.Crashed

    internal companion object {
        val wasmThread = deepStackThread("tile-wasm", THREAD_STACK_BYTES)
    }
}
