package app.fresence.client.tiles

import app.fresence.model.fits
import app.fresence.model.tiles.JournalAdded
import app.fresence.model.tiles.JournalRefusal
import app.fresence.model.tiles.TileAnswered
import app.fresence.model.tiles.TileAsk
import app.fresence.model.tiles.TileAskChoice
import app.fresence.model.tiles.TileAskType
import app.fresence.model.tiles.TileJournal
import app.fresence.protocol.TILE_RECORD_TEXT_MAX_CHARS
import fresence.content.v1.Date
import fresence.content.v1.FieldValue
import fresence.content.v1.TilePlace
import fresence.content.v1.TileRecord
import fresence.content.v1.TileState
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okio.ByteString
import kotlin.math.roundToInt
import kotlin.time.Instant

private const val LAST_MINUTE = 24 * 60 - 1
private const val E4 = 10_000

/** What an own tap did on this device. */
internal sealed interface OwnAct {
    class Turned(val turn: TileTurn) : OwnAct

    class Added(val record: ByteString) : OwnAct

    class Refused(val why: JournalRefusal) : OwnAct

    data object Failed : OwnAct
}

internal class TileAsks(
    private val code: (tile: String) -> String?,
    private val remembered: suspend (tile: String) -> TileState?,
    private val journal: TileJournal,
    private val now: () -> Instant,
    private val zone: () -> TimeZone,
    private val thread: CoroutineDispatcher = TileRunner.engineThread,
    private val newApi: Boolean = TileApi.open,
    private val dayStarts: (tile: String) -> Int = { 0 },
    private val tapAdds: (tile: String) -> Double? = { null },
    private val settings: (tile: String) -> Map<String, FieldValue> = { emptyMap() },
    private val knobs: (tile: String) -> JsonObject = { JsonObject(emptyMap()) },
) {
    private val declarations = MutableStateFlow(emptyMap<String, TileDeclaration>())

    suspend fun ask(tile: String, act: String): TileAsk? = program(tile) { engine, declared -> declared.asked(act) }

    /** Runs a tapped `add` that asks for nothing; null for any other act. */
    suspend fun tap(tile: String, act: String, value: JsonPrimitive?): OwnAct? {
        if (!newApi || !addsAtOnce(tile, act)) return null
        val added = program(tile) { engine, declared -> recorded(tile, engine, declared, act, value, asked = "", entered = emptyMap()) }
        return when (added) {
            is JournalAdded.Added -> OwnAct.Added(added.id)
            is JournalAdded.Refused -> OwnAct.Refused(added.why)
            null -> OwnAct.Failed
        }
    }

    private suspend fun addsAtOnce(tile: String, act: String): Boolean {
        val declared = declaration(tile) ?: return false
        return !declared.sendsData() && declared.acts[act]?.let { it.add && it.ask == null } == true
    }

    /** What the program of [tile] says about itself, read once for each code. */
    suspend fun declaration(tile: String): TileDeclaration? {
        val code = code(tile) ?: return null
        return declarations.value[code]
            ?: program(tile) { _, read -> read }?.also { read -> declarations.update { it + (code to read) } }
    }

    suspend fun answer(tile: String, act: String, typed: FieldValue, value: JsonPrimitive?, made: (record: ByteString) -> Unit = {}): TileAnswered =
        program(tile) { engine, declared ->
            val field = declared.acts[act]?.ask ?: return@program null
            val asked = declared.asked(act) ?: return@program null
            val entered = when (val checked = asked.checked(typed)) {
                is Checked.Refused -> return@program checked.why
                is Checked.Value -> checked.value
            }
            when (val added = recorded(tile, engine, declared, act, value, asked = field, entered = mapOf(field to entered))) {
                is JournalAdded.Added -> TileAnswered.Added.also { made(added.id) }
                is JournalAdded.Refused -> TileAnswered.Refused(added.why)
                null -> null
            }
        } ?: TileAnswered.Unavailable

    private suspend fun recorded(
        tile: String,
        engine: TileEngine,
        declared: TileDeclaration,
        act: String,
        value: JsonPrimitive?,
        asked: String,
        entered: Map<String, FieldValue>,
    ): JournalAdded? {
        val at = now()
        val zone = zone()
        val starts = dayStarts(tile)
        val tap = TileAct(
            act,
            at.toEpochMilliseconds(),
            value,
            zoneMinutes = zoneMinutes(at, zone),
            records = declared.recordEntries(journal.records(tile).first()),
            dayStart = dayStart(at, zone, starts).toEpochMilliseconds(),
            nextDay = nextDayStart(at, zone, starts).toEpochMilliseconds(),
            settings = declared.drawnSettings(settings(tile)),
            knobs = knobs(tile),
        )
        val returned = engine.added(remembered(tile) ?: TileState(), tap) as? TileResult.Ok ?: return null
        val fields = declared.recordFields(returned.value, asked, tapAdds(tile)) ?: return null
        return journal.add(tile, at, zone, fields + entered)
    }

    private suspend fun <T> program(tile: String, use: suspend (TileEngine, TileDeclaration) -> T?): T? {
        val code = code(tile) ?: return null
        return TileEngine(tile, code, thread = thread, newApi = newApi).use { engine ->
            val declared = engine.describe(now().toEpochMilliseconds()) as? TileResult.Ok ?: return@use null
            use(engine, declared.value)
        }
    }
}

private fun TileDeclaration.asked(act: String): TileAsk? {
    val name = acts[act]?.ask ?: return null
    val field = record[name] ?: return null
    val type = TileAskType.entries.firstOrNull { it.name.equals(field.type, ignoreCase = true) } ?: return null
    return TileAsk(
        type = type,
        label = field.label ?: name,
        hint = field.hint,
        unit = field.unit,
        min = field.min,
        max = field.max,
        choices = field.choices.mapIndexed { i, key -> TileAskChoice(key, field.titles.getOrElse(i) { key }) },
        maxChars = if (type == TileAskType.TEXT) TILE_RECORD_TEXT_MAX_CHARS else 0,
    )
}

private sealed interface Checked {
    class Value(val value: FieldValue) : Checked

    class Refused(val why: TileAnswered) : Checked
}

private fun TileAsk.checked(typed: FieldValue): Checked {
    val value = typed.text?.let { FieldValue(text = it.trim()) } ?: typed
    return when {
        value.isBlank() -> Checked.Refused(TileAnswered.Empty)
        !takes(value) -> Checked.Refused(TileAnswered.Invalid)
        !TileRecord(fields = mapOf("" to value)).fits() -> Checked.Refused(TileAnswered.TooLong)
        else -> Checked.Value(value)
    }
}

private fun FieldValue.isBlank() = this == FieldValue() || text == "" || place?.name?.isBlank() == true

private fun TileAsk.takes(value: FieldValue): Boolean = when (type) {
    TileAskType.TEXT -> value.text != null
    TileAskType.NUMBER -> value.number?.let(::inBounds) == true
    TileAskType.CHOICE -> choices.any { it.key == value.choice }
    TileAskType.TIME -> value.time?.let { it in 0..LAST_MINUTE } == true
    TileAskType.DATE -> value.date?.exists() == true
    TileAskType.PLACE -> value.place != null
}

private fun TileAsk.inBounds(number: Double) = number.isFinite() && number >= (min ?: number) && number <= (max ?: number)

private fun Date.exists() = try {
    LocalDate(year, month, day)
    true
} catch (_: IllegalArgumentException) {
    false
}

internal fun TileDeclaration.recordFields(returned: JsonObject, asked: String, tapAdds: Double?): Map<String, FieldValue>? {
    val declared = record.mapNotNull { (name, field) -> field.value?.let { fieldValue(field.type, it)?.let { value -> name to value } } }.toMap()
    val set = tapAdds?.let { amount -> firstNumber()?.let { mapOf(it.key to FieldValue(number = amount)) } }.orEmpty()
    val given = (returned - asked).mapValues { (name, json) -> record[name]?.let { fieldValue(it.type, json) } ?: return null }
    return declared + set + given
}

internal fun fieldValue(type: String, json: JsonElement): FieldValue? = try {
    when (type) {
        "number" -> json.jsonPrimitive.doubleOrNull?.let { FieldValue(number = it) }

        "time" -> json.jsonPrimitive.intOrNull?.let { FieldValue(time = it) }

        "choice" -> FieldValue(choice = json.jsonPrimitive.content)

        "date" -> json.jsonObject.let { date ->
            FieldValue(date = Date(date.getValue("year").jsonPrimitive.int, date.getValue("month").jsonPrimitive.int, date.getValue("day").jsonPrimitive.int))
        }

        "place" -> json.jsonObject.let { place ->
            fun e4(key: String) = (place.getValue(key).jsonPrimitive.content.toDouble() * E4).roundToInt()
            FieldValue(place = TilePlace(name = place.getValue("name").jsonPrimitive.content, lat_e4 = e4("lat"), lon_e4 = e4("lon")))
        }

        else -> FieldValue(text = json.jsonPrimitive.content)
    }
} catch (_: IllegalArgumentException) {
    null
} catch (_: NoSuchElementException) {
    null
}
