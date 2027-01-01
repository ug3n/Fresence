package app.fresence.client.tiles

import app.fresence.model.factsFit
import app.fresence.model.toWire
import app.fresence.protocol.TILE_FACTS_MAX
import app.fresence.protocol.TILE_FACTS_MAX_BYTES
import app.fresence.protocol.TILE_FACT_TEXT_MAX_CHARS
import fresence.content.v1.Date
import fresence.content.v1.FactSet
import fresence.content.v1.FactValue
import fresence.content.v1.FieldValue
import fresence.content.v1.TileArt
import fresence.content.v1.TileFact
import fresence.content.v1.TilePlace
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Instant

private const val E4 = 1e4
private const val DAY_MINUTES = 24 * 60
private const val MONTHS = 12
private const val MONTH_DAYS = 31
private const val MAX_LATITUDE = 90.0
private const val MAX_LONGITUDE = 180.0
private const val TYPES = "number, choice, text, date, time or place"

private class FactRefused(message: String) : Exception(message)

private fun refuse(message: String): Nothing = throw FactRefused("facts$message")

/** The facts a render of lib.js gave, as those of a drawing with one moment; [inputs] as [TileInput.inputs]. */
internal fun tileFacts(sent: JsonElement?, inputs: JsonObject): TileResult<TileArt> {
    if (sent == null) return TileResult.Ok(TileArt())
    return try {
        val facts = (sent as? JsonArray ?: refuse(": not an object of facts")).map { it as? JsonObject ?: refuse(": not an object of facts") }
        val values = facts.map { FactValue(value_ = it.fieldValue()) }
        val art = TileArt(facts = facts.map { it.declared(inputs) }, fact_sets = if (facts.isEmpty()) emptyList() else listOf(FactSet(values)))
        if (!art.factsFit(1)) {
            refuse(": at most $TILE_FACTS_MAX, a text of at most $TILE_FACT_TEXT_MAX_CHARS characters, all together at most $TILE_FACTS_MAX_BYTES bytes")
        }
        TileResult.Ok(art)
    } catch (e: FactRefused) {
        TileResult.Failed(TileProblem.Thrown(e.message.orEmpty(), null))
    }
}

private val JsonObject.name get() = (get("name") as? JsonPrimitive)?.content.orEmpty()

private fun JsonObject.lastGoodRead(input: String): Instant? =
    ((get(input) as? JsonObject)?.get("at") as? JsonPrimitive)?.longOrNull?.let(Instant::fromEpochMilliseconds)

private fun JsonObject.declared(inputs: JsonObject) = TileFact(
    name = name,
    label = string("label")?.takeIf { it.isNotBlank() } ?: refuse(".$name.label: a fact needs a name a person reads"),
    unit = string("unit").orEmpty(),
    signed = (get("signed") as? JsonPrimitive)?.booleanOrNull == true,
    min = number("min"),
    max = number("max"),
    at = string("of")?.let(inputs::lastGoodRead)?.toWire(),
)

private fun JsonObject.fieldValue(): FieldValue? {
    val type = string("type").orEmpty()
    val read = readers[type] ?: refuse(".$name.type: \"$type\" is not $TYPES")
    if (get("value") in listOf(null, JsonNull)) return null
    return read() ?: refuse(".$name.value: not a $type")
}

private val readers: Map<String, JsonObject.() -> FieldValue?> = mapOf(
    "number" to { number("value")?.let { FieldValue(number = it) } },
    "text" to { string("value")?.let { FieldValue(text = it) } },
    "choice" to { string("value")?.let { FieldValue(choice = it) } },
    "time" to { whole("value")?.takeIf { it in 0 until DAY_MINUTES }?.let { FieldValue(time = it) } },
    "date" to { (get("value") as? JsonObject)?.date()?.let { FieldValue(date = it) } },
    "place" to { (get("value") as? JsonObject)?.place()?.let { FieldValue(place = it) } },
)

private fun JsonObject.date(): Date? {
    val (year, month, day) = listOf("year", "month", "day").map { whole(it) ?: return null }
    return Date(year = year, month = month, day = day).takeIf { year > 0 && month in 1..MONTHS && day in 1..MONTH_DAYS }
}

private fun JsonObject.place(): TilePlace? {
    val lat = number("lat")?.takeIf { abs(it) <= MAX_LATITUDE } ?: return null
    val lon = number("lon")?.takeIf { abs(it) <= MAX_LONGITUDE } ?: return null
    return TilePlace(name = string("name") ?: return null, lat_e4 = (lat * E4).roundToInt(), lon_e4 = (lon * E4).roundToInt())
}

private fun JsonObject.string(key: String): String? = (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

private fun JsonObject.number(key: String): Double? = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.doubleOrNull?.takeIf { it.isFinite() }

private fun JsonObject.whole(key: String): Int? = (get(key) as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull
