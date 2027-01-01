package app.fresence.client.tiles.check

import app.fresence.client.tiles.TileDeclaration
import app.fresence.client.tiles.TileInput
import app.fresence.client.tiles.TilePlace
import app.fresence.client.tiles.TileResult
import app.fresence.client.tiles.TileRunner
import app.fresence.client.tiles.TileSetting
import app.fresence.client.tiles.drawings.Moment
import app.fresence.client.tiles.drawings.timeline
import app.fresence.client.tiles.fieldValue
import app.fresence.client.tiles.inputsReadAt
import app.fresence.client.tiles.toSettingJson
import app.fresence.model.scene.TileSize
import fresence.content.v1.Date
import fresence.content.v1.FactSet
import fresence.content.v1.FieldValue
import fresence.content.v1.TileArt
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.round
import kotlin.random.Random
import kotlin.time.Instant
import fresence.content.v1.TilePlace as Place

private const val FILLED = "with the person's own values"
private const val DAY_MINUTES = 24 * 60
private const val NOON = DAY_MINUTES / 2
private const val HOUR = 60
private const val LETTERS = "bcdfghjklmnpqrstvwxz"
private const val WORD_CHARS = 6
private const val LEAST_PIECE = 3
private const val FRACTIONS = 97
private const val FIRST_SHIFT = 3
private const val SECOND_SHIFT = 7
private const val PLACES_APART_E4 = 5_000
private const val PLACES = 150
private const val NEAR_E4 = 500
private const val E4 = 1e4
private const val SAME = 1e-6

/** What a program goes by to choose what it shows; such a field is marked alone, the rest stays as in the sample. */
private val CHOOSING = setOf("date", "time", "choice")
private val UNMARKED = setOf("switch", "key", "picture")
private val DECIMALS = listOf(1.0, 10.0, 100.0)
private val ROUNDINGS = listOf<(Double) -> Double>(::floor, ::round, ::ceil)
private val GROUPED = Regex("""(?<=\d)[ ,\u00a0\u202f](?=\d{3}(?!\d))""")
private val NUMBER = Regex("""\d+(?:[.,]\d+)?""")

/**
 * Finds the record fields and settings without `friends` whose value a fact gives. Each is drawn with two values, and it
 * counts only when one fact follows the same value both times, so a constant, a count or a sum names nothing.
 */
internal class OwnInFacts(
    private val runner: TileRunner,
    private val declared: TileDeclaration,
    private val sizes: List<TileSize>,
    private val now: Long,
    private val draw: suspend (TilePlace, TileInput) -> TileArt?,
) {
    private val own = declared.record.own(ofRecord = true) + declared.settings.own(ofRecord = false)

    /** [states] are those of the program, null for its sample, each with the records it has. */
    suspend fun labels(states: List<Pair<JsonObject?, List<JsonObject>>>): List<String> {
        val (choosing, free) = own.partition { it.spec.type in CHOOSING }
        val groups = (listOf(free) + choosing.map(::listOf)).filter { it.isNotEmpty() }
        val found = states.flatMap { (data, records) -> groups.flatMap { given(it, data, filled(records)) } }.toSet()
        return own.filter { it in found }.map { it.spec.label ?: it.name }
    }

    // Two of each record, so that a sum of them is no value of one.
    private fun filled(records: List<JsonObject>): List<JsonObject> {
        if (declared.record.isEmpty()) return emptyList()
        val some = records.ifEmpty { listOf(JsonObject(declared.record.mapValues { it.value.start() })) }
        return some.flatMap { listOf(it, it) }.mapIndexed { index, entry ->
            JsonObject(mapOf("at" to JsonPrimitive(now)) + entry + ("id" to JsonPrimitive("own$index")))
        }
    }

    private suspend fun given(fields: List<OwnField>, data: JsonObject?, records: List<JsonObject>): List<OwnField> {
        val cells = fields.flatMap { field -> if (field.ofRecord) records.indices.map { field to it } else listOf(field to null) }
        val marks = cells.mapIndexedNotNull { index, (field, entry) ->
            val before = entry?.let { records[it][field.name] } ?: field.spec.start()
            val first = field.spec.marked(before, index, again = false)
            val second = listOf(index, index + 1).map { field.spec.marked(before, it, again = true) }.firstOrNull { it != first }
            second?.let { Mark(field, entry, first, it) }
        }
        val one = following(marks, Mark::first, data, records)
        return one.intersect(following(marks, Mark::second, data, records)).map { (_, mark) -> mark.field }
    }

    private suspend fun following(marks: List<Mark>, value: (Mark) -> FieldValue, data: JsonObject?, records: List<JsonObject>): Set<Pair<Int, Mark>> {
        fun valuesOf(entry: Int?) = marks.filter { it.entry == entry }.associate { it.field.name to checkNotNull(value(it).toSettingJson()) }
        val entries = records.mapIndexed { index, entry -> JsonObject(entry + valuesOf(index)) }
        val settings = JsonObject(valuesOf(null))
        return told(data, JsonArray(entries.sortedBy { (it["at"] as? JsonPrimitive)?.longOrNull }), settings).flatMap { set ->
            set.values.flatMapIndexed { fact, said ->
                val given = said.value_ ?: return@flatMapIndexed emptyList()
                marks.filter { it.field.spec.shown(value(it), given) }.map { fact to it }
            }
        }.toSet()
    }

    /** The facts at `now` in every size and at each time ahead the app would draw. */
    private suspend fun told(data: JsonObject?, records: JsonArray, settings: JsonObject): List<FactSet> {
        val sets = mutableListOf<FactSet>()
        fun input(size: TileSize, moment: Moment) = TileInput(
            size.cols,
            size.rows,
            moment.at.toEpochMilliseconds(),
            data = data,
            living = false,
            inputs = declared.inputsReadAt(now, data),
            settings = settings,
            nextDay = moment.nextDay.toEpochMilliseconds(),
            records = records.takeIf { declared.record.isNotEmpty() },
        )
        suspend fun drawn(size: TileSize, moment: Moment) = draw(TilePlace(size, living = false, FILLED), input(size, moment))?.also { sets += it.fact_sets }
        val start = Instant.fromEpochMilliseconds(now)
        timeline(
            start,
            TimeZone.UTC,
            ends = emptyMap(),
            changes = { moment ->
                (runner.moments(input(sizes.first(), moment)) as? TileResult.Ok)?.value.orEmpty().map(Instant::fromEpochMilliseconds)
            },
        ) { moment ->
            if (moment.at == start) sizes.drop(1).forEach { drawn(it, moment) }
            drawn(sizes.first(), moment)?.let(::listOf)
        }
        return sets
    }

    private fun TileSetting.start(): JsonElement = value ?: when (type) {
        "number" -> JsonPrimitive(min ?: 1.0)
        "time" -> JsonPrimitive(NOON)
        "choice" -> JsonPrimitive(choices.firstOrNull().orEmpty())
        "date" -> checkNotNull(FieldValue(date = today()).toSettingJson())
        "place" -> checkNotNull(FieldValue(place = Place()).toSettingJson())
        else -> JsonPrimitive("")
    }

    private fun today(): Date = Instant.fromEpochMilliseconds(now).toLocalDateTime(TimeZone.UTC).date.let { Date(it.year, it.month.ordinal + 1, it.day) }

    private fun TileSetting.marked(before: JsonElement, index: Int, again: Boolean): FieldValue {
        val held = fieldValue(type, before) ?: checkNotNull(fieldValue(type, start()))
        // Every second shift is odd, so two values of it never add up to a third one.
        val by = if (again) 2 * index + SECOND_SHIFT else index + FIRST_SHIFT
        val number = held.number
        val time = held.time
        val date = held.date
        return when {
            number != null -> FieldValue(number = moved(number, by))
            time != null -> FieldValue(time = (time + by).mod(DAY_MINUTES))
            date != null -> FieldValue(date = date.later(by))
            held.choice != null -> FieldValue(choice = choices.getOrNull((if (again) index + 1 else index) % choices.size.coerceAtLeast(1)).orEmpty())
            held.place != null -> (by % PLACES * PLACES_APART_E4).let { FieldValue(place = Place(name = words(index, again), lat_e4 = it, lon_e4 = it)) }
            else -> FieldValue(text = words(index, again))
        }
    }
}

private class OwnField(val name: String, val spec: TileSetting, val ofRecord: Boolean)

/** The two values of one field, in the record at [entry] or, when it is null, of a setting. */
private class Mark(val field: OwnField, val entry: Int?, val first: FieldValue, val second: FieldValue)

private fun Map<String, TileSetting>.own(ofRecord: Boolean) =
    filterValues { !it.friends && it.type !in UNMARKED }.map { (name, spec) -> OwnField(name, spec, ofRecord) }

private fun words(index: Int, again: Boolean): String {
    val random = Random(2 * index + if (again) 1 else 0)
    return List(2) { List(WORD_CHARS) { LETTERS.random(random) }.joinToString("").replaceFirstChar(Char::uppercase) }.joinToString(" ")
}

private fun Date.later(days: Int): Date = LocalDate(year, month, day).plus(days, DateTimeUnit.DAY).let { Date(it.year, it.month.ordinal + 1, it.day) }

/** [number] moved inside the bounds of the field, a whole one to a whole one where they leave room. */
private fun TileSetting.moved(number: Double, by: Int): Double {
    val low = min
    val high = max
    if (low == null || high == null || high <= low) return if (high != null && number + by > high) number - by else number + by
    val span = high - low
    val whole = span >= 1 && listOf(number, low).all { it == floor(it) }
    return low + if (whole) (number - low + by).mod(floor(span) + 1) else (number - low + by * span / FRACTIONS).mod(span)
}

/** Whether [said] gives [mark], whole, shortened, rounded, in another case or inside a longer text. */
private fun TileSetting.shown(mark: FieldValue, said: FieldValue): Boolean {
    val words = said.text ?: said.choice ?: said.place?.name ?: ""
    val numbers = listOfNotNull(said.number, said.time?.toDouble()) + numbersIn(words)
    val number = mark.number
    val time = mark.time
    val date = mark.date
    val place = mark.place
    val choice = mark.choice
    return when {
        number != null -> numbers.any { it.isRounded(number) }
        time != null -> time.toDouble() in numbers || "%d:%02d".format(time / HOUR, time % HOUR) in words
        date != null -> said.date == date || date.day.toDouble() in numbersIn(words) || date.iso() in words
        choice != null -> words.names(choice, titles.getOrNull(choices.indexOf(choice)).orEmpty())
        place != null -> words.pieceOf(place.name) || said.place?.near(place) == true || numbers.any { abs(it * E4 - place.lat_e4) <= NEAR_E4 }
        else -> words.pieceOf(mark.text.orEmpty())
    }
}

private fun String.names(choice: String, title: String) = listOf(choice, title).any { it.isNotEmpty() && (contains(it, ignoreCase = true) || startOf(it)) }

private fun Date.iso() = "%04d-%02d-%02d".format(year, month, day)

private fun Place.near(other: Place) = abs(lat_e4 - other.lat_e4) <= NEAR_E4 && abs(lon_e4 - other.lon_e4) <= NEAR_E4

private fun Double.isRounded(from: Double) = abs(this - from) < SAME || DECIMALS.any { scale -> ROUNDINGS.any { abs(it(from * scale) / scale - this) < SAME } }

private fun numbersIn(words: String): List<Double> =
    listOf(words, words.replace(GROUPED, "")).flatMap { NUMBER.findAll(it) }.mapNotNull { it.value.replace(',', '.').toDoubleOrNull() }

private fun String.pieceOf(whole: String): Boolean =
    startOf(whole) || whole.split(" ").flatMap { it.windowed(LEAST_PIECE) }.any { contains(it, ignoreCase = true) }

private fun String.startOf(whole: String): Boolean {
    val bare = trim().trimEnd('.', '\u2026')
    return bare.isNotEmpty() && whole.startsWith(bare, ignoreCase = true)
}
