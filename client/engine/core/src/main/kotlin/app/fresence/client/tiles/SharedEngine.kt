package app.fresence.client.tiles

import io.roastedroot.quickjs4j.core.Builtins
import io.roastedroot.quickjs4j.core.Engine
import io.roastedroot.quickjs4j.core.GuestException
import io.roastedroot.quickjs4j.core.HostFunction
import io.roastedroot.quickjs4j.core.JsonCodec
import io.roastedroot.quickjs4j.core.ScriptCache
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import run.endive.log.Logger
import run.endive.runtime.ByteBufferMemory
import run.endive.runtime.Instance
import run.endive.wasm.types.MemoryLimits
import app.fresence.client.runtime.Logger as CoreLogger

private const val PAGE_BYTES = 64 * 1024
private const val MAX_PAGES = 32 * 1024 * 1024 / PAGE_BYTES
private const val PIECE_BYTES = 1024

// Taken and dropped before the base is copied, so that a program seldom has to grow the memory.
private const val SPARE_BYTES = 3 * 1024 * 1024

// Lines of the program start above every line of the sandbox, so a stack tells them apart.
private const val PROGRAM_LINE = 10_000

// What __load in engine.js answers.
private const val CLOCK_READ = "c"
private const val STYLE_MARK = '+'

/** A program as the engine held it right after the load: the pieces of memory that differ from the base, and the globals. */
internal class LoadedProgram(val file: String, val pages: Int, val pieces: Map<Int, ByteArray>, val globals: LongArray, private val readClockAt: Long?) {
    val bytes: Int get() = pieces.size * PIECE_BYTES

    /** A program that read the clock while it loaded stands only for that time. */
    fun standsAt(now: Long) = readClockAt == null || readClockAt == now
}

/**
 * QuickJS compiled to JVM bytecode, one for all programs. All it knows is in its memory and globals, and both are written
 * anew before every load and every run. Whoever borrows it has it alone; one that failed, was stopped or grew its memory is
 * dropped, and the next starts from the same base.
 */
internal class SharedEngine private constructor() {
    private class Base(val memory: ByteArray, val globals: LongArray, val loader: Int, val wearer: Int, val runner: Int) {
        val pages get() = memory.size / PAGE_BYTES
    }

    private var asked = ""
    private var told: String? = null
    private var failure: TileResult.Failed? = null
    private var sound = true

    private val engine: Engine = Engine.builder()
        .withJsonCodec(Texts)
        .addBuiltins(host())
        .withMemoryFactory { ByteBufferMemory(MemoryLimits(it.initialPages(), MAX_PAGES)) }
        .withCache(NoCache)
        .withLogger(Silent)
        .build()
    private val instance = instanceField.get(engine) as Instance
    private val memory get() = instance.memory()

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

    private fun makeBase(): Base {
        engine.exec(engine.compile("(0,eval)(${JsonPrimitive("$bootstrap\n$glue")});\nnew ArrayBuffer($SPARE_BYTES);"))
        val loader = engine.compile("__load();")
        val wearer = engine.compile("__wear();")
        val runner = engine.compile("__run();")
        engine.clearOutput()
        return Base(memory.readBytes(0, memory.pages() * PAGE_BYTES), globals(), loader, wearer, runner)
    }

    private fun globals() = LongArray(instance.globalCount()) { instance.global(it).value }

    fun load(code: String, file: String, seed: Int, now: Long, newApi: Boolean = false): TileResult<LoadedProgram> {
        restore(null)
        val request = buildJsonObject {
            put("code", "\n".repeat(PROGRAM_LINE) + "(() => {$code\n})()")
            put("seed", seed)
            put("now", now)
            put("source", file != TILE_FILE)
            put("newApi", newApi)
        }
        val loaded = when (val started = exec(base.loader, request.toString())) {
            is TileResult.Failed -> return TileResult.Failed(started.problem.inFile(file))
            is TileResult.Ok -> started.value
        }
        val style = loaded.substringAfter(STYLE_MARK, missingDelimiterValue = "").takeIf { STYLE_MARK in loaded }
        if (style != null) {
            val worn = wear(style)
            if (worn is TileResult.Failed) return TileResult.Failed(worn.problem.inFile(file))
        }
        return TileResult.Ok(LoadedProgram(file, memory.pages(), changed(), globals(), now.takeIf { loaded.startsWith(CLOCK_READ) }))
    }

    /** The kit goes only into the memory of the program that names it, and the program has no function that gives one. */
    private fun wear(style: String): TileResult<String> {
        val kit = TileStyles.kit(style)
            ?: return TileResult.Failed(TileProblem.Thrown("Error: style: no \"$style\", there is ${TileStyles.ids.joinToString()}", null))
        return exec(base.wearer, kit)
    }

    fun run(program: LoadedProgram, request: String): TileResult<String> {
        restore(program)
        return when (val ran = exec(base.runner, request)) {
            is TileResult.Failed -> TileResult.Failed(ran.problem.inFile(program.file))
            is TileResult.Ok -> ran
        }
    }

    private fun restore(program: LoadedProgram?) {
        val missing = (program?.pages ?: base.pages) - memory.pages()
        check(missing >= 0) { "the engine has more memory than the program was loaded with" }
        if (missing > 0) check(memory.grow(missing) >= 0) { "the engine has no memory for the program" }
        memory.write(0, base.memory, 0, base.memory.size)
        program?.pieces?.forEach { (at, bytes) -> memory.write(at, bytes, 0, bytes.size) }
        (program?.globals ?: base.globals).forEachIndexed { at, value -> instance.global(at).value = value }
    }

    private fun changed(): Map<Int, ByteArray> {
        val held = memory.readBytes(0, memory.pages() * PAGE_BYTES)
        return (held.indices step PIECE_BYTES).filter { differs(held, it) }.associateWith { held.copyOfRange(it, it + PIECE_BYTES) }
    }

    private fun differs(held: ByteArray, piece: Int): Boolean {
        val before = base.memory
        for (at in piece until piece + PIECE_BYTES) if (held[at] != (if (at < before.size) before[at] else 0)) return true
        return false
    }

    private fun exec(script: Int, request: String): TileResult<String> {
        asked = request
        told = null
        failure = null
        return try {
            engine.exec(script)
            failure?.also { if (it.problem == TileProblem.Memory) sound = false }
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

    private fun broke(problem: TileProblem): TileResult.Failed {
        sound = false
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

    private fun TileProblem.inFile(file: String) = when (this) {
        is TileProblem.Syntax -> copy(file = file)
        is TileProblem.Thrown -> copy(file = file)
        else -> this
    }

    internal object Texts : JsonCodec {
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
        private val instanceField by lazy { Engine::class.java.getDeclaredField("instance").apply { isAccessible = true } }
        private val frame = Regex(""":(\d+):\d+""")
        private val bootstrap by lazy {
            "delete globalThis.Javy; delete globalThis.console;\n" +
                "globalThis.__measure = (text, face) => host.measure(text, face);\n" +
                resource("sandbox.js") + "\n" + resource("lib.js") + "\n" + resource("recorder.js")
        }
        private val glue by lazy { resource("engine.js") }

        private val free = MutableStateFlow<SharedEngine?>(null)
        private val base by lazy {
            val first = SharedEngine()
            first.makeBase().also { free.value = first }
        }
        val baseBytes: Int get() = base.memory.size

        /** The first engine of a process loads the engine's own classes, most of a second on a slow device. */
        fun boot() {
            base
        }

        inline fun <T> borrowed(use: (SharedEngine) -> T): T {
            val engine = free.getAndUpdate { null } ?: SharedEngine()
            val result = use(engine)
            giveBack(engine)
            return result
        }

        private fun giveBack(engine: SharedEngine) {
            if (engine.sound && engine.memory.pages() == base.pages) free.value = engine
        }

        fun reportUnreadable(log: CoreLogger) {
            try {
                instanceField
            } catch (e: NoSuchFieldException) {
                log.error("tile_engine_unreadable", cause = e)
            }
        }
    }
}
