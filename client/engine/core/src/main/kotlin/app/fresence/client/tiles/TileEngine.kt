package app.fresence.client.tiles

import app.fresence.client.runtime.SystemClock
import app.fresence.client.store.deepStackThread
import app.fresence.model.tiles.OrderedTouch
import app.fresence.model.tiles.TileReplay
import app.fresence.protocol.TILE_DRAWING_STATE_MAX_BYTES
import app.fresence.protocol.TILE_STATE_MAX_BYTES
import app.fresence.protocol.TILE_STROKE_MAX_BYTES
import app.fresence.protocol.TILE_VALUE_MAX_BYTES
import fresence.content.v1.Scene
import fresence.content.v1.TileState
import fresence.content.v1.TileTouch
import io.roastedroot.quickjs4j.core.Builtins
import io.roastedroot.quickjs4j.core.Engine
import io.roastedroot.quickjs4j.core.GuestException
import io.roastedroot.quickjs4j.core.HostFunction
import io.roastedroot.quickjs4j.core.JsonCodec
import io.roastedroot.quickjs4j.core.ScriptCache
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import run.endive.log.Logger
import run.endive.runtime.ByteBufferMemory
import run.endive.runtime.Instance
import run.endive.wasm.types.MemoryLimits
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import app.fresence.client.runtime.Logger as CoreLogger

private const val PAGE_BYTES = 64 * 1024
private const val MAX_PAGES = 32 * 1024 * 1024 / PAGE_BYTES
private const val THREAD_STACK_BYTES = 8L * 1024 * 1024
private val RunTimeout = 250.milliseconds

// Lines of the program start above every line of the sandbox, so a stack tells them apart.
private const val PROGRAM_LINE = 10_000

/** The bound of the value a touch carries. */
internal fun valueFits(number: Double?, text: String?, drag: Boolean = false): Boolean {
    val bytes = text?.encodeUtf8()?.size ?: 0
    return bytes <= (if (drag) TILE_STROKE_MAX_BYTES else TILE_VALUE_MAX_BYTES) && number?.isFinite() != false
}

/**
 * One program in QuickJS compiled to JVM bytecode, the engine of `on` on every device and of a friend's `render`. Every
 * run starts from a copy of the engine taken right after the program was loaded, so nothing one run changes reaches the
 * next. `thread` runs one task at a time and is all that guards the engine.
 */
internal class TileEngine(
    private val tileId: String,
    private val code: String,
    private val drag: Boolean = false,
    private val thread: CoroutineDispatcher = wasmThread,
    private val atOwner: Boolean = false,
    private val clock: () -> Duration = SystemClock::monotonic,
) : TileReplay,
    AutoCloseable {
    private val kept = MutableStateFlow<Loaded?>(null)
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

    suspend fun act(state: TileState, act: TileAct): TileResult<TileTurn> {
        val request = request("act", seed(0, ByteString.EMPTY, act.now), act.now, actInput(state, act))
        return when (val output = patiently(request).flat()) {
            is TileResult.Failed -> output
            is TileResult.Ok -> turnOf(output.value, act.now)
        }
    }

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
        val output = when (val started = patiently(request("act", seed, at, actInput(held, act), friend))) {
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

    /** What a view declares; another person's program is read here and never on the native engine. */
    suspend fun describe(now: Long): TileResult<TileDeclaration> = decoded(patiently(request("describe", tileId.hashCode(), now, "")).flat())

    suspend fun render(input: TileInput): TileResult<Scene> =
        when (val output = run(request("render", tileId.hashCode(), input.now, renderInput(input))).flat()) {
            is TileResult.Failed -> output
            is TileResult.Ok -> sceneOf(output.value)
        }

    override fun close() {
        kept.value = null
        replayed.value = null
    }

    private fun turnOf(output: String, now: Long): TileResult<TileTurn> =
        tileTurn(output, now, if (drag) TILE_DRAWING_STATE_MAX_BYTES else TILE_STATE_MAX_BYTES)

    private fun request(call: String, seed: Int, now: Long, input: String, friend: Boolean? = null) = buildJsonObject {
        put("call", call)
        put("seed", seed)
        put("now", now)
        friend?.let { put("friend", it) }
        put("input", input)
    }.toString()

    private fun seed(round: Int, device: ByteString, n: Long): Int =
        Buffer().writeUtf8(tileId).writeByte(0).writeInt(round).write(device).writeLong(n).sha256().let { hash ->
            Buffer().write(hash).readInt()
        }

    // A pause of the device can take one run over its time.
    private suspend fun patiently(request: String): TileResult<TileResult<String>> {
        val first = run(request)
        return if (first.flat() == TileResult.Failed(TileProblem.Timeout)) run(request) else first
    }

    /** The outer result is the start of the program, the inner one this call. */
    private suspend fun run(request: String): TileResult<TileResult<String>> = withContext(thread) {
        classesLoaded
        val from = clock()
        try {
            val loaded = kept.value ?: Loaded(tileId.hashCode()).let { fresh ->
                val started = inTime { fresh.load(code) }
                if (started is TileResult.Failed) return@withContext started
                kept.value = fresh
                fresh
            }
            ranSoFar.update { it + 1 }
            try {
                TileResult.Ok(inTime { loaded.run(request) })
            } finally {
                if (!loaded.reusable) kept.value = null
            }
        } finally {
            val ran = clock() - from
            tookSoFar.update { it + ran }
        }
    }

    // The clock starts on the engine's thread, so waiting for it takes nothing from the run.
    private suspend fun inTime(run: () -> TileResult<String>): TileResult<String> =
        withTimeoutOrNull(RunTimeout) { runInterruptible { run() } } ?: TileResult.Failed(TileProblem.Timeout)

    private fun <T> TileResult<TileResult<T>>.flat(): TileResult<T> = when (this) {
        is TileResult.Failed -> this
        is TileResult.Ok -> value
    }

    private fun TileProblem.dependsOnDevice() = this == TileProblem.Timeout || this == TileProblem.Memory || this is TileProblem.Crashed

    private class Loaded(seed: Int) {
        private var asked = ""
        private var told: String? = null
        private var failure: TileResult.Failed? = null

        private val engine: Engine = Engine.builder()
            .withJsonCodec(Texts)
            .addBuiltins(host())
            .withMemoryFactory { ByteBufferMemory(MemoryLimits(it.initialPages(), MAX_PAGES)) }
            .withCache(NoCache)
            .withLogger(Silent)
            .build()
        private val instance = instanceField.get(engine) as Instance
        private val loader: Int
        private val runner: Int
        private var memory = ByteArray(0)
        private var globals = LongArray(0)

        var reusable = true
            private set

        init {
            engine.exec(engine.compile("(0,eval)(${JsonPrimitive("$bootstrap\n__start($seed, 0);\n$glue")});"))
            loader = engine.compile("__load();")
            runner = engine.compile("__run();")
        }

        private fun host() = Builtins.builder("host")
            .add(HostFunction("ask", emptyList(), String::class.java) { asked })
            .addStringToVoid("put") { told = it }
            .add(
                HostFunction("fail", List(3) { String::class.java }, Void::class.java) { (name, message, stack) ->
                    failure = TileResult.Failed(problemOf(name as String, message as String, stack as String))
                    null
                },
            )
            .add(
                HostFunction("measure", List(2) { String::class.java }, Double::class.javaObjectType) { (text, face) ->
                    TileTextWidths.widthOf(text as String, face as String).toDouble()
                },
            )
            .build()

        fun load(code: String): TileResult<String> {
            val loaded = exec(loader, "\n".repeat(PROGRAM_LINE) + "(() => {$code\n})()")
            if (loaded is TileResult.Ok) {
                memory = instance.memory().readBytes(0, instance.memory().pages() * PAGE_BYTES)
                globals = LongArray(instance.globalCount()) { instance.global(it).value }
            }
            return loaded
        }

        fun run(request: String): TileResult<String> {
            instance.memory().write(0, memory, 0, memory.size)
            globals.forEachIndexed { at, value -> instance.global(at).value = value }
            val result = exec(runner, request)
            // Memory cannot shrink, and a run must not find more of it than the copy was taken with.
            if (instance.memory().pages() * PAGE_BYTES != memory.size) reusable = false
            return result
        }

        private fun exec(script: Int, request: String): TileResult<String> {
            asked = request
            told = null
            failure = null
            return try {
                engine.exec(script)
                failure?.also { if (it.problem == TileProblem.Memory) reusable = false }
                    ?: told?.let { TileResult.Ok(it) }
                    ?: broke(TileProblem.Thrown("the program gave no answer", null))
            } catch (e: GuestException) {
                val message = e.message.orEmpty()
                broke(if ("out of memory" in message) TileProblem.Memory else TileProblem.Thrown(message.substringAfter("value: "), null))
            } catch (e: RuntimeException) {
                val stopped = broke(TileProblem.Crashed(e.message.orEmpty()))
                if (Thread.currentThread().isInterrupted) throw InterruptedException()
                stopped
            } catch (e: StackOverflowError) {
                broke(TileProblem.Crashed("stack overflow"))
            } finally {
                engine.clearOutput()
            }
        }

        private fun broke(problem: TileProblem): TileResult<String> {
            reusable = false
            return TileResult.Failed(problem)
        }

        private fun problemOf(name: String, message: String, stack: String): TileProblem {
            val line = frame.findAll(stack).map { it.groupValues[1].toInt() }.firstOrNull { it > PROGRAM_LINE }?.minus(PROGRAM_LINE)
            val told = if (name.isEmpty()) message else "$name: $message"
            return when {
                "out of memory" in message -> TileProblem.Memory
                name == "SyntaxError" -> TileProblem.Syntax(told, line)
                else -> TileProblem.Thrown(told, line)
            }
        }
    }

    private object Texts : JsonCodec {
        override fun toJson(value: Any?, type: Class<*>?): String = if (value is String) JsonPrimitive(value).toString() else value.toString()

        override fun fromJsonArray(json: String, types: List<Class<*>>): List<Any> = Json.parseToJsonElement(json).jsonArray.map { it.jsonPrimitive.content }
    }

    private object NoCache : ScriptCache {
        override fun exists(code: ByteArray) = false

        override fun set(code: ByteArray, compiled: ByteArray) = Unit

        override fun get(code: ByteArray): ByteArray? = null
    }

    private object Silent : Logger {
        override fun log(level: Logger.Level?, message: String?, thrown: Throwable?) = Unit

        override fun isLoggable(level: Logger.Level?) = false
    }

    internal companion object {
        val wasmThread = deepStackThread("tile-wasm", THREAD_STACK_BYTES)
        private val classesLoaded by lazy<Unit> { Loaded(0) }
        private val instanceField by lazy { Engine::class.java.getDeclaredField("instance").apply { isAccessible = true } }

        fun reportUnreadableEngine(log: CoreLogger) {
            try {
                instanceField
            } catch (e: NoSuchFieldException) {
                log.error("tile_engine_unreadable", cause = e)
            }
        }

        private val bootstrap by lazy {
            "delete globalThis.Javy; delete globalThis.console;\n" +
                "globalThis.__measure = (text, face) => host.measure(text, face);\n" +
                resource("sandbox.js") + "\n" + resource("lib.js")
        }
        private val glue by lazy { resource("engine.js") }
        private val frame = Regex(""":(\d+):\d+""")
    }
}
