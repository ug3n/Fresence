package app.fresence.model.scene

import app.fresence.model.BATTERY
import app.fresence.model.STALE_HIDE_AFTER
import app.fresence.model.TIME_ZONE
import app.fresence.model.computerElements
import app.fresence.model.computerIssue
import app.fresence.model.isAccessoryBattery
import app.fresence.model.toDuration
import app.fresence.model.toInstant
import fresence.content.v1.BatteryTile
import fresence.content.v1.ComputerTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.LookRows
import fresence.content.v1.MeasureTile
import fresence.content.v1.Value
import fresence.content.v1.Widget
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Instant
import com.squareup.wire.Instant as WireInstant

val Widget.hasLook: Boolean get() = scene?.ref == null && drawn?.ref != null

/** The readings a look of this tile is drawn from, in the order of its rows; null for a kind that has no look yet. */
val Widget.lookRefs: List<ElementRef>?
    get() = (battery?.rows ?: computer?.rows ?: measure?.rows)?.takeIf { it.isNotEmpty() }

private val BatteryTile.rows get() = devices.map { ElementRef(element = "battery", device = it) } + accessories

private val ComputerTile.rows get() = if (computerIssue(this) == null) elements.map { ElementRef(element = it, device = device) } else emptyList()

private val NoMeasureLook = setOf("", BATTERY, TIME_ZONE)

/** Empty for a date of the user's own and for the time of day, which goes on with no new reading. */
private val MeasureTile.rows get() = listOfNotNull(ref?.takeIf { at == null && day == null && it.element !in NoMeasureLook })

/** What `source({ look })` of a program drawn from these rows says. */
val List<ElementRef>.lookOf: String
    get() = when {
        all { it.element == BATTERY || isAccessoryBattery(it.element) } -> "battery"
        size > 1 -> "computer"
        else -> "measure"
    }

/** Whether a drawing made from `drawn` is of these rows: a row with no chosen device is covered by the reading of any. */
fun List<ElementRef>?.covers(drawn: List<ElementRef>?): Boolean = when {
    this == null || drawn == null -> this == drawn
    else -> size == drawn.size && zip(drawn).all { (row, of) -> row == of || row.device.size == 0 && row.element == of.element }
}

/**
 * The rows with the hash of what `held` has for them at `now`, by server time. The drawer writes it into a drawing and a
 * viewer compares it with its own; null while a row has no reading, and then no drawing covers the tile.
 */
fun lookRows(refs: List<ElementRef>, now: Instant, held: (ElementRef) -> Element?): LookRows? {
    val values = refs.map { ref -> held(ref)?.lookValue(now)?.line ?: return null }
    return LookRows(refs = refs, values = Buffer().write(values.joinToString("\n").encodeUtf8().sha256()).readLong())
}

/** What a look gets of one row, and all that its hash covers. */
sealed interface LookValue {
    val off: Boolean

    /** `level` is in percent, null for a device that is off and left none. */
    class Charge(val level: Int?, val charging: Boolean, override val off: Boolean) : LookValue

    /** `load` is in percent. */
    class Load(val load: Int, override val off: Boolean) : LookValue

    /** Every other reading, by the names its program gets; their order is the one of the hashed line. */
    class Facts(val named: Map<String, Fact?>, override val off: Boolean) : LookValue
}

sealed interface Fact {
    val line: String

    data class Words(val text: String) : Fact {
        override val line get() = text
    }

    data class Whole(val number: Long) : Fact {
        override val line get() = "$number"
    }

    data class Wholes(val numbers: List<Int>) : Fact {
        override val line get() = numbers.joinToString(",")
    }

    data class Moment(val epochSeconds: Long) : Fact {
        override val line get() = "$epochSeconds"
    }
}

private val LookValue.line: String
    get() = when (this) {
        is LookValue.Charge -> listOf(level?.toString().orEmpty(), charging.digit, off.digit).joinToString(":")
        is LookValue.Load -> "$load:${off.digit}"
        is LookValue.Facts -> (named.values.map { it?.line.orEmpty() } + off.digit).joinToString(":")
    }

/** Null also for a reading too old for the built-in tile, which keeps the last charge however old. */
fun Element.lookValue(now: Instant): LookValue? {
    val off = now >= (offAt ?: return null)
    val away = accessory?.seen_at != null
    val charge = battery ?: accessory?.battery
    if (charge != null || away) return LookValue.Charge(charge?.level?.percent, charge?.charging == true, away || off)
    if (now >= checkNotNull(expiresAt) + STALE_HIDE_AFTER) return null
    loadFraction?.let { return LookValue.Load(it.percent, off) }
    return facts?.let { LookValue.Facts(it, off) }
}

private val Element.expiresAt: Instant? get() = observed_at?.toInstant()?.plus(valid_for?.toDuration() ?: Duration.ZERO)

/** When a row with this reading goes off with no new reading. */
val Element.offAt: Instant? get() = expiresAt?.let { expires -> dnd?.until?.toInstant()?.let { minOf(it, expires) } ?: expires }

private val Element.facts: Map<String, Fact?>?
    get() {
        uptime?.let { return mapOf("since" to it.since?.moment) }
        steps?.let { return mapOf("count" to it.count.fact, "goal" to it.goal.fact, "hours" to Fact.Wholes(it.per_hour)) }
        sleep?.let { return mapOf("minutes" to it.duration?.toDuration()?.inWholeMinutes?.let(Fact::Whole), "past" to Fact.Wholes(it.past_minutes)) }
        app?.let { return mapOf("name" to Fact.Words(it.name)) }
        dnd?.let { return mapOf("until" to it.until?.moment) }
        return value_?.facts
    }

private val Value.facts: Map<String, Fact?>
    get() {
        val part = fraction ?: bytes?.fraction
        val said = text ?: part?.label
        return mapOf(
            "text" to said?.text?.let(Fact::Words),
            "subtext" to said?.subtext?.let(Fact::Words),
            "share" to part?.fill?.percent?.fact,
            "used" to bytes?.used_bytes?.let(Fact::Whole),
            "total" to bytes?.total_bytes?.let(Fact::Whole),
            "time" to time?.time?.moment,
            "since" to time?.since?.moment,
            "count" to count.fact,
            "max" to max.fact,
        )
    }

private val Int.fact get() = Fact.Whole(toLong())

private val WireInstant.moment get() = Fact.Moment(toInstant().epochSeconds)

private val Element.loadFraction: Float?
    get() = load?.fraction ?: storage?.let { if (it.total_bytes == 0L) 0f else it.used_bytes.toFloat() / it.total_bytes }

/** The sizes a battery tile of so many rows is offered in. */
fun batteryTileSizes(rows: Int): List<TileSize> = when (rows) {
    1, 2 -> listOf(TileSize(1, 1), TileSize(2, 1))
    3 -> listOf(TileSize(2, 2))
    4 -> listOf(TileSize(2, 2), TileSize(4, 1))
    else -> emptyList()
}

/** The sizes a look of a tile with one reading is checked at. */
fun measureTileSizes(rows: Int): List<TileSize> = if (rows == 1) TILE_SIZES else emptyList()

/** The sizes a computer tile of so many rows is offered in. */
fun computerTileSizes(rows: Int): List<TileSize> = if (rows in 2..computerElements.size) listOf(TileSize(rows, 1)) else emptyList()

private const val PERCENT = 100

private val Float.percent: Int get() = (this * PERCENT).roundToInt()

private val Boolean.digit: String get() = if (this) "1" else "0"
