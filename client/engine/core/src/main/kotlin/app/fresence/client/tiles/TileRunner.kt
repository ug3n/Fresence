package app.fresence.client.tiles

import app.fresence.client.store.bundledText
import app.fresence.model.PER_DEVICE
import app.fresence.model.SceneBound
import app.fresence.model.brokenBound
import app.fresence.model.toWire
import fresence.content.v1.Scene
import fresence.content.v1.TileArt
import fresence.content.v1.TileState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal val LOAD_BUDGET = 2.seconds
private const val MAX_OUTPUT_CHARS = 128 * 1024
private const val MAX_DATA_CHARS = 32 * 1024
internal const val TILE_FILE = "tile.js"
internal const val SOURCE_FILE = "source.js"

/** A program that declares `api` runs in a development build only. The build is a fact of the whole process, unset is closed. */
internal object TileApi {
    private val development = MutableStateFlow(false)
    val open get() = development.value

    fun builtAs(version: String) = development.update { it || version.substringBefore('+').endsWith("-dev") }

    /** For a test of a release build: the process of the tests runs builds of both kinds. */
    fun closeAgain() = development.update { false }
}

class TileInput(
    val cols: Int,
    val rows: Int,
    val now: Long,
    /** Null shows the sample, which is also all that a program with no source has. */
    val data: JsonObject? = null,
    val knobs: JsonObject = JsonObject(emptyMap()),
    val zoneMinutes: Int = 0,
    val living: Boolean? = null,
    /** Null shows the sample instead of what the tile remembers. */
    val remembered: TileState? = null,
    val tone: String = "",
    /** The names of the people of a room by the id an act gets as `who`; empty outside a room. */
    val people: Map<String, String> = emptyMap(),
    /** `{at, stale, failed}` of each address and line, by input name. */
    val inputs: JsonObject = JsonObject(emptyMap()),
    /** As [TileDeclaration.drawnSettings]; one left out has the program's value. */
    val settings: JsonObject = JsonObject(emptyMap()),
    /** The next start of the owner's day; null takes it from [zoneMinutes], an hour off across a change of the clocks. */
    val nextDay: Long? = null,
    /** As [TileDeclaration.recordEntries]; null shows the records of the sample. */
    val records: JsonArray? = null,
    /** The start of the owner's present day; null is their midnight. */
    val dayStart: Long? = null,
    /** What share() gave on the owner's device; null computes it from the rest, as only that device can. */
    val shared: JsonObject? = null,
    /** The entries friends added that are not in [shared] yet. */
    val waiting: JsonArray? = null,
)

/** A tap on a node or a tile that names an act; `who` is empty for the owner. */
class TileAct(
    val name: String,
    val now: Long,
    val value: JsonPrimitive? = null,
    val who: String = "",
    val zoneMinutes: Int = 0,
    val records: JsonArray? = null,
    val dayStart: Long? = null,
    val nextDay: Long? = null,
    /** As [TileInput.settings]. */
    val settings: JsonObject = JsonObject(emptyMap()),
    val knobs: JsonObject = JsonObject(emptyMap()),
    /** As [TileInput.shared], [TileInput.waiting] and [TileInput.people], for an act open to friends. */
    val shared: JsonObject? = null,
    val waiting: JsonArray? = null,
    val people: Map<String, String> = emptyMap(),
)

/** What an act did; `before` is what the tile showed under the finger, so an undo writes it back. */
class TileTurn(val before: TileState, val after: TileState, val touch: TileTapped? = null)

@Serializable
class TileActLabel(val label: String, val friends: Boolean, val ask: String? = null, val add: Boolean = false)

/**
 * A named input of a program: exactly one of `app`, `shell` and `url`. A tile is drawn without an `optional` one. `many`
 * gives the reading of each chosen device as a row, `accessories` lets the user choose theirs too. `label` names it in the
 * tile's settings. `url` is empty when a function makes the address; `asks` marks an address that only
 * [TileRunner.address] can make, `uses` the settings it gets. `any` marks a line every computer with the approval may run.
 */
@Serializable
data class TileNeed(
    val app: String? = null,
    val shell: String? = null,
    val any: Boolean = false,
    val url: String? = null,
    val uses: List<String> = emptyList(),
    val asks: Boolean = false,
    val every: Long? = null,
    val optional: Boolean = false,
    val many: Boolean = false,
    val accessories: Boolean = false,
    val label: String? = null,
)

/**
 * What a program says about itself; `every` is in seconds, `app` names readings, `flat` asks for one without its name
 * and `keys` are those of the view's sample, `partKeys` those of each object in it. With `needs`, `shell` and `url` are
 * null and `app` holds the readings the tile is not drawn without.
 */
@Serializable
class TileDeclaration(
    val name: String,
    val every: Long? = null,
    val shell: String? = null,
    val url: String? = null,
    val app: List<String> = emptyList(),
    val flat: Boolean = false,
    val keys: List<String>,
    val stateful: Boolean,
    val daily: Boolean,
    val acts: Map<String, TileActLabel>,
    val knobs: JsonObject,
    /** The user named the style, so the composition is theirs. */
    val own: Boolean = false,
    val moves: Boolean = false,
    val holdsRequest: Boolean = false,
    val needs: Map<String, TileNeed> = emptyMap(),
    val settings: Map<String, TileSetting> = emptyMap(),
    val record: Map<String, TileSetting> = emptyMap(),
    val partKeys: Map<String, List<String>> = emptyMap(),
    /** The built-in tile the program is drawn over; it reads the rows of that tile and nothing else. */
    val lookOf: String? = null,
    val api: Int? = null,
    /** It has share(), so friends' devices and its own renders get what that returns and no records. */
    val shares: Boolean = false,
) {
    /** Its addresses and lines are read as all devices of the account read them, and its days are the account's. */
    val readsAcrossDevices: Boolean get() = api != null

    /** Every reading the program may draw, the optional ones too. */
    val readings: Set<String> get() = app.toSet() + needs.values.mapNotNull { it.app }

    /** Every shell line of the program, each once. */
    val lines: List<String> get() = (listOfNotNull(shell) + needs.values.mapNotNull { it.shell }).distinct()

    /** The inputs from outside Fresence. */
    val outsideNeeds: Set<String> get() = needs.filterValues { it.app == null }.keys

    /** A source part that asks for nothing is stored as none. */
    fun kept(source: String) = if (asksNothing) "" else source

    private val asksNothing get() = listOfNotNull(every, shell, url, lookOf).isEmpty() && app.isEmpty() && needs.isEmpty()

    fun keysOf(need: String?): List<String> = if (need == null) keys else partKeys[need].orEmpty()

    /** Whether data collected for one draws the other. */
    fun readsLike(other: TileDeclaration) = reads == other.reads

    private val reads get() = listOf(readsAcrossDevices, shell, app, lookOf, needs.mapValues { Triple(it.value.app, it.value.shell, it.value.many) })
}

sealed interface TileProblem {
    data class Syntax(val message: String, val line: Int?, val file: String = TILE_FILE) : TileProblem

    data class Thrown(val message: String, val line: Int?, val file: String = TILE_FILE) : TileProblem

    data object Timeout : TileProblem

    data object Memory : TileProblem

    /** The engine itself stopped, most often on calls that go too deep. */
    data class Crashed(val message: String) : TileProblem

    data object StateTooLarge : TileProblem

    data object DataTooLarge : TileProblem

    /** `bound` is null when the output is too large to read at all. */
    data class OverBound(val bound: SceneBound?) : TileProblem

    /** `cost` is in drawings of the reference program. */
    data class OverBudget(val cost: Double) : TileProblem

    /** An engine that has already run the act gives another state than a new one. */
    data class Unrepeatable(val act: String) : TileProblem
}

sealed interface TileResult<out T> {
    data class Ok<T>(val value: T) : TileResult<T>

    data class Failed(val problem: TileProblem) : TileResult<Nothing>
}

/**
 * Runs one owner's tile program: the view `code` and the `source` part, empty when there is none. Each is a program of its
 * own in the shared engine, so neither sees a name of the other. The caller keeps the last good scene on a failure.
 */
class TileRunner(
    internal val tileId: String,
    val code: String,
    private val source: String = "",
    private val thread: CoroutineDispatcher = engineThread,
    private val loadBudget: Duration = LOAD_BUDGET,
    private val newApi: Boolean = TileApi.open,
    private val runBudget: Duration = RunTimeout,
) {
    private val view = TileEngine(tileId, code, thread = thread, newApi = newApi)
    private val reader = TileEngine(tileId, source, thread = thread, file = SOURCE_FILE)

    suspend fun describe(now: Long): TileResult<TileDeclaration> {
        var declared = when (val view = decoded<JsonObject>(load(now, "describe"))) {
            is TileResult.Failed -> return view
            is TileResult.Ok -> view.value
        }
        if (source.isNotEmpty()) {
            if ("every" in declared) {
                return TileResult.Failed(TileProblem.Thrown("every: with a source.js the pace goes there, inside source({ ... })", null))
            }
            when (val part = decoded<JsonObject>(load(now, "describeSource", engine = reader))) {
                is TileResult.Failed -> return part
                is TileResult.Ok -> declared = JsonObject(declared + part.value)
            }
        }
        val whole = Json.decodeFromJsonElement<TileDeclaration>(declared)
        val unknown = whole.readings - TILE_READINGS
        if (unknown.isNotEmpty()) {
            return TileResult.Failed(TileProblem.Thrown("source.app: no ${unknown.joinToString()}, there is ${TILE_READINGS.joinToString()}", null))
        }
        whole.settingsFault()?.let { return TileResult.Failed(TileProblem.Thrown(it, null, SOURCE_FILE)) }
        val (name, need) = whole.needs.entries.firstOrNull { (_, need) -> need.many && need.app !in PER_DEVICE } ?: return TileResult.Ok(whole)
        return TileResult.Failed(TileProblem.Thrown("needs.$name.from: ${need.app} is the same on every device", null, SOURCE_FILE))
    }

    /** The data of a render from what the source printed; of the view only the names of the sample's keys reach the source part. */
    suspend fun read(printed: String, keys: List<String>, now: Long, need: String? = null): TileResult<JsonObject> {
        val input = JsonArray(listOf(JsonPrimitive(printed), JsonArray(keys.map(::JsonPrimitive)), JsonPrimitive(need.orEmpty())))
        val output = run(now, "read", input.toString(), reader)
        if (output is TileResult.Ok && output.value.length > MAX_DATA_CHARS) return TileResult.Failed(TileProblem.DataTooLarge)
        return decoded(output)
    }

    /**
     * The address of an input, made from the settings it uses and no other. A fresh engine makes it, so no setting is left
     * in the one that reads the answers.
     */
    internal suspend fun address(need: String, settings: Map<String, JsonElement>, now: Long): TileResult<MadeAddress> =
        TileEngine(tileId, source, thread = thread, file = SOURCE_FILE).use { fresh ->
            val input = JsonArray(listOf(JsonPrimitive(need), JsonObject(settings)))
            decoded(run(now, "address", input.toString(), fresh))
        }

    /** What the program makes of the printed output of its one line, or of its one address, as it stands in the data. */
    suspend fun readPrinted(printed: String, declared: TileDeclaration, now: Long): TileResult<JsonObject> {
        if (declared.needs.isEmpty()) return read(printed, declared.keys, now)
        val outside = declared.outsideNeeds
        val need = outside.filter { declared.needs.getValue(it).shell != null }.ifEmpty { outside }.singleOrNull()
            ?: return TileResult.Failed(TileProblem.Thrown("printed: the program has not exactly one shell line or one address", null, SOURCE_FILE))
        return readInputs(printed, declared, listOf(need), now)
    }

    /** What the program makes of the printed output of `line`, one of its lines, as it stands in the data. */
    suspend fun readLine(printed: String, line: String, declared: TileDeclaration, now: Long): TileResult<JsonObject> {
        if (declared.needs.isEmpty()) return read(printed, declared.keys, now)
        return readInputs(printed, declared, declared.needs.filterValues { it.shell == line }.keys, now)
    }

    private suspend fun readInputs(printed: String, declared: TileDeclaration, needs: Collection<String>, now: Long): TileResult<JsonObject> {
        val data = needs.associateWith { need ->
            when (val read = read(printed, declared.keysOf(need), now, need)) {
                is TileResult.Failed -> return read
                is TileResult.Ok -> read.value
            }
        }
        return TileResult.Ok(JsonObject(data))
    }

    suspend fun sample(now: Long): TileResult<JsonObject> = decoded(run(now, "sample"))

    /** What share() gives friends' devices of the owner's [input]; [input] has the records of the room it is for. */
    suspend fun share(input: TileInput): TileResult<JsonObject> = decoded(run(input.now, "share", renderInput(input)))

    suspend fun render(input: TileInput): TileResult<Scene> = when (val output = run(input.now, "render", renderInput(input))) {
        is TileResult.Failed -> output
        is TileResult.Ok -> sceneOf(output.value)
    }

    /** [render] with what the program drew on its canvases: one size of a tile and the outlines its commands name. */
    suspend fun draw(input: TileInput): TileResult<TileArt> = when (val output = run(input.now, "render", renderInput(input))) {
        is TileResult.Failed -> output
        is TileResult.Ok -> tileArt(output.value, input.cols, input.rows, input.inputs)
    }

    /** When the drawing of [input] changes with no new data, after its `now`, in order; none for a program with no `api`. */
    suspend fun moments(input: TileInput): TileResult<List<Long>> = decoded(run(input.now, "moments", renderInput(input)))

    /** The moments as the program gave them, null for one that is not a finite number. */
    internal suspend fun namedMoments(input: TileInput): TileResult<List<Long?>> {
        val request = renderInput(input) { put("raw", true) }
        return when (val output = decoded<JsonArray>(run(input.now, "moments", request))) {
            is TileResult.Failed -> output
            is TileResult.Ok -> TileResult.Ok(output.value.map { (it as? JsonPrimitive)?.takeUnless { time -> time.isString }?.doubleOrNull?.toLong() })
        }
    }

    /** What `render` of [input] printed. */
    internal suspend fun printed(input: TileInput): TileResult<JsonObject> = decoded(run(input.now, "render", renderInput(input)))

    /** Whether a render of the sample asks for `tones`. */
    suspend fun toned(now: Long): TileResult<Boolean> {
        val request = buildJsonObject {
            put("cols", 2)
            put("rows", 2)
            put("knobs", JsonObject(emptyMap()))
            put("now", now)
        }
        return decoded(load(now, "toned", request.toString()))
    }

    suspend fun act(state: TileState, act: TileAct): TileResult<TileTurn> = actEngine().use { it.act(state, act) }

    internal fun actEngine() = TileEngine(tileId, code, newApi = newApi)

    /** The named sample states the program declares. */
    suspend fun states(now: Long): TileResult<Map<String, JsonObject>> = decoded(load(now, "states"))

    /** What a program declares is asked once and kept, so it gets the time of a busy device and not that of a frame. */
    private suspend fun load(now: Long, call: String, input: String = "", engine: TileEngine = view) = engine.call(call, now, input, loadBudget)

    // A pause of the device can take one run over its time.
    private suspend fun run(now: Long, call: String, input: String = "", engine: TileEngine = view): TileResult<String> {
        val first = engine.call(call, now, input, runBudget)
        return if (first == TileResult.Failed(TileProblem.Timeout)) engine.call(call, now, input, maxOf(runBudget, SecondTimeout)) else first
    }

    internal fun budget(now: Long) = TileBudget(this, thread, now)

    /** The time of its thread the view has taken so far. */
    internal val used: Duration get() = view.used

    internal companion object {
        val engineThread = TileEngine.wasmThread
    }
}

internal fun resource(name: String): String = bundledText("tiles/$name")

internal inline fun <reified T> decoded(output: TileResult<String>): TileResult<T> = when (output) {
    is TileResult.Failed -> output

    is TileResult.Ok -> try {
        TileResult.Ok(Json.decodeFromString<T>(output.value))
    } catch (e: SerializationException) {
        TileResult.Failed(TileProblem.Thrown(e.message.orEmpty(), null))
    }
}

internal fun renderInput(input: TileInput, more: JsonObjectBuilder.() -> Unit = {}) = buildJsonObject {
    more()
    put("cols", input.cols)
    put("rows", input.rows)
    input.data?.let { put("data", it) }
    put("knobs", input.knobs)
    put("now", input.now)
    put("zone", input.zoneMinutes)
    input.nextDay?.let { put("nextDay", it) }
    input.living?.let { put("living", it) }
    input.records?.let { put("records", it) }
    input.dayStart?.let { put("dayStart", it) }
    input.shared?.let { put("shared", it) }
    input.waiting?.let { put("waiting", it) }
    put("tone", input.tone)
    put("people", JsonObject(input.people.mapValues { JsonPrimitive(it.value) }).sortedByKey())
    put("inputs", input.inputs.sortedByKey())
    put("settings", input.settings.sortedByKey())
    input.remembered?.let { put("memory", memory(it)) }
}.toString()

internal fun actInput(state: TileState, act: TileAct) = buildJsonObject {
    put("act", act.name)
    act.value?.let { put("value", it) }
    put("who", act.who)
    put("memory", memory(state))
    put("now", act.now)
    put("zone", act.zoneMinutes)
    act.records?.let { put("records", it) }
    act.dayStart?.let { put("dayStart", it) }
    act.nextDay?.let { put("nextDay", it) }
    put("settings", act.settings.sortedByKey())
    put("knobs", act.knobs.sortedByKey())
    act.shared?.let { put("shared", it) }
    act.waiting?.let { put("waiting", it) }
    put("people", JsonObject(act.people.mapValues { JsonPrimitive(it.value) }).sortedByKey())
}.toString()

private fun memory(state: TileState) = buildJsonObject {
    put("keys", state.keys.toJson().sortedByKey())
    state.acted_at?.let { put("actedAt", it.toEpochMilli()) }
}

internal fun sceneOf(output: String): TileResult<Scene> {
    if (output.length > MAX_OUTPUT_CHARS) return TileResult.Failed(TileProblem.OverBound(null))
    val scene = wireScene(output) ?: return TileResult.Failed(TileProblem.Thrown("render returned no scene", null))
    scene.refusedLink()?.let { return TileResult.Failed(TileProblem.Thrown(refusedLinkMessage(it), null)) }
    val broken = scene.brokenBound() ?: return TileResult.Ok(scene)
    return TileResult.Failed(TileProblem.OverBound(broken))
}

internal fun tileTurn(output: String, now: Long, maxStateBytes: Int): TileResult<TileTurn> {
    if (output.length > MAX_OUTPUT_CHARS) return TileResult.Failed(TileProblem.StateTooLarge)
    val states = try {
        val turn = Json.decodeFromString<Map<String, JsonObject>>(output)
        listOf("before", "after").map { TileState(keys = turn.getValue(it).sortedByKey().toStruct(), acted_at = wireMillis(now)) }
    } catch (e: SerializationException) {
        return TileResult.Failed(TileProblem.Thrown(e.message.orEmpty(), null))
    } catch (e: NoSuchElementException) {
        return TileResult.Failed(TileProblem.Thrown(e.message.orEmpty(), null))
    }
    val (before, after) = states
    if (TileState.ADAPTER.encodedSize(after) > maxStateBytes) return TileResult.Failed(TileProblem.StateTooLarge)
    return TileResult.Ok(TileTurn(before, after))
}

private fun wireMillis(millis: Long) = Instant.fromEpochMilliseconds(millis).toWire()
