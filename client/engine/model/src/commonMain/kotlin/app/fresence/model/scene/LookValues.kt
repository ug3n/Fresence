package app.fresence.model.scene

import app.fresence.model.BATTERY
import app.fresence.model.STALE_HIDE_AFTER
import app.fresence.model.TIME_ZONE
import app.fresence.model.bounded
import app.fresence.model.boundedLabel
import app.fresence.model.computerElements
import app.fresence.model.computerIssue
import app.fresence.model.isAccessoryBattery
import app.fresence.model.toDuration
import app.fresence.model.toInstant
import com.squareup.wire.WireEnum
import fresence.content.v1.BatteryTile
import fresence.content.v1.Chess
import fresence.content.v1.ChessGame
import fresence.content.v1.Color
import fresence.content.v1.ComputerTile
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Game
import fresence.content.v1.LookRows
import fresence.content.v1.MeasureTile
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.TextTile
import fresence.content.v1.Value
import fresence.content.v1.Weather
import fresence.content.v1.WeatherHour
import fresence.content.v1.Widget
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import com.squareup.wire.Duration as WireDuration
import com.squareup.wire.Instant as WireInstant

val Widget.hasLook: Boolean get() = scene?.ref == null && program == null && drawn?.ref != null

/** The tile's own label and colour. */
data class TileDress(val label: String = "", val color: Color = Color.COLOR_UNSPECIFIED) {
    /** The name a scene takes as this colour, null for a tile with none of its own. */
    val colorName: String?
        get() = color.takeIf { it != Color.COLOR_UNSPECIFIED }?.name?.removePrefix("COLOR_")?.lowercase()?.replace("_container", "Container")
}

val Widget.dress: TileDress get() = TileDress(boundedLabel, color)

val LookRows.dress: TileDress get() = TileDress(label, color)

fun LookRows.dressed(dress: TileDress): LookRows = copy(label = dress.label, color = dress.color)

/** The readings a look of this tile is drawn from, in the order of its rows; null for a kind that has no look yet. */
val Widget.lookRefs: List<ElementRef>?
    get() = (battery?.rows ?: computer?.rows ?: measure?.rows ?: (readingOfItsKind ?: text?.lookRef)?.let(::listOf))?.takeIf { it.isNotEmpty() }

private val Widget.readingOfItsKind: ElementRef?
    get() = (media?.ref ?: game?.ref ?: chess?.ref ?: air?.ref ?: weather?.ref)?.takeIf { it.element in OwnKindLooks }

private val OwnKindLooks = setOf("media", "game", "chess", "air", "weather")

private const val TEXT = "text"
private const val TEXT_PREFIX = "$TEXT:"

/** Stands for the words themselves, which have no reading and no device, so a drawing of other words is of another row. */
val TextTile.lookRef: ElementRef
    get() {
        val shown = bounded()
        val length = shown.text.encodeUtf8().size
        val hash = "$length:${shown.text}${shown.subtext}".encodeUtf8().sha256()
        return ElementRef(element = TEXT_PREFIX + hash.substring(0, Long.SIZE_BYTES).hex())
    }

val ElementRef.isOfText: Boolean get() = device.size == 0 && element.startsWith(TEXT_PREFIX)

private val BatteryTile.rows get() = devices.map { ElementRef(element = "battery", device = it) } + accessories

private val ComputerTile.rows get() = if (computerIssue(this) == null) elements.map { ElementRef(element = it, device = device) } else emptyList()

private val NoMeasureLook = OwnKindLooks + setOf("", BATTERY, TIME_ZONE)

/** Empty for a date of the user's own and for the time of day, which goes on with no new reading. */
private val MeasureTile.rows get() = listOfNotNull(ref?.takeIf { at == null && day == null && it.element !in NoMeasureLook })

/** What `source({ look })` of a program drawn from these rows says. */
val List<ElementRef>.lookOf: String
    get() = when {
        all { it.element == BATTERY || isAccessoryBattery(it.element) } -> "battery"
        size > 1 -> "computer"
        single().isOfText -> TEXT
        else -> single().element.takeIf { it in OwnKindLooks } ?: "measure"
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
    val values = refs.map { ref -> if (ref.isOfText) "" else held(ref)?.lookValue(now)?.line ?: return null }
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

    data class Tenths(val count: Int) : Fact {
        override val line get() = "$count"
    }

    data class Wholes(val numbers: List<Int>) : Fact {
        override val line get() = numbers.joinToString(",")
    }

    data class Moment(val epochSeconds: Long) : Fact {
        override val line get() = "$epochSeconds"
    }

    data class Span(val seconds: Long) : Fact {
        override val line get() = "$seconds"
    }

    data class Flag(val on: Boolean) : Fact {
        override val line get() = on.digit
    }

    /** `number` is the one of the wire, `word` is what a program reads. */
    data class Choice(val number: Int, val word: String) : Fact {
        override val line get() = "$number"
    }

    data class Group(val named: Map<String, Fact?>) : Fact {
        override val line get() = named.values.joinToString("/") { it?.line.orEmpty() }
    }

    data class Groups(val rows: List<Group>) : Fact {
        override val line get() = rows.joinToString(",") { it.line }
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
    return (weather?.let { it.factsAt(now) ?: return null } ?: facts)?.let { LookValue.Facts(it, off) }
}

private val Element.expiresAt: Instant? get() = observed_at?.toInstant()?.plus(valid_for?.toDuration() ?: Duration.ZERO)

/** When a row with this reading goes off with no new reading. */
val Element.offAt: Instant? get() = expiresAt?.let { expires -> dnd?.until?.toInstant()?.let { minOf(it, expires) } ?: expires }

/** When the value of a row with this reading changes with no new reading: it goes off, or the next hour of a forecast starts. */
val Element.turns: List<Instant> get() = listOfNotNull(offAt) + weather?.hours.orEmpty().mapNotNull { it.at?.toInstant() }

private val LOOK_FORECAST = 24.hours

/** The hours from the current one on, and each daylight that any of them touches; null for a forecast with no hours. */
private fun Weather.factsAt(now: Instant): Map<String, Fact?>? {
    val dated = hours.mapNotNull { hour -> hour.at?.toInstant()?.let { it to hour } }.sortedBy { it.first }
    val from = (dated.lastOrNull { it.first <= now } ?: dated.firstOrNull() ?: return null).first
    val shown = from..from + LOOK_FORECAST
    val daylights = days.mapNotNull { day -> day.sunrise?.toInstant()?.let { rise -> day.sunset?.toInstant()?.let { rise to it } } }
        .filter { (rise, set) -> set >= shown.start && rise <= shown.endInclusive }
        .sortedBy { it.first }
    return mapOf(
        "place" to Fact.Words(place),
        "hours" to Fact.Groups(dated.filter { it.first in shown }.map { (at, hour) -> Fact.Group(hour.factsAt(at)) }),
        "days" to Fact.Groups(
            daylights.map { (rise, set) -> Fact.Group(mapOf("sunrise" to Fact.Moment(rise.epochSeconds), "sunset" to Fact.Moment(set.epochSeconds))) },
        ),
    )
}

private fun WeatherHour.factsAt(at: Instant): Map<String, Fact?> = mapOf(
    "at" to Fact.Moment(at.epochSeconds),
    "temp" to temp_c.whole.fact,
    "condition" to condition.choice("WEATHER_CONDITION_"),
    "rain" to precip_mm.tenths,
    "wind" to wind_kmh.fact,
    "windFrom" to wind_dir_deg.fact,
    "snow" to snow_cm.tenths,
    "visibility" to visibility_hm.takeIf { it != 0 }?.let(Fact::Tenths),
    "gust" to gust_kmh.fact,
    "feels" to feels_c.takeIf { it != 0 }?.fact,
    "clouds" to cloud_pct.fact,
    "lowClouds" to cloud_low_pct.fact,
)

private val Element.facts: Map<String, Fact?>?
    get() {
        uptime?.let { return mapOf("since" to it.since?.moment) }
        steps?.let { return mapOf("count" to it.count.fact, "goal" to it.goal.fact, "hours" to Fact.Wholes(it.per_hour)) }
        sleep?.let { return mapOf("minutes" to it.duration?.toDuration()?.inWholeMinutes?.let(Fact::Whole), "past" to Fact.Wholes(it.past_minutes)) }
        app?.let { return mapOf("name" to Fact.Words(it.name)) }
        dnd?.let { return mapOf("until" to it.until?.moment) }
        air?.let { return mapOf("aqi" to it.us_aqi.fact, "pollutant" to Fact.Words(it.main_pollutant), "city" to Fact.Words(it.city)) }
        return media?.facts ?: game?.facts ?: chess?.facts ?: value_?.facts
    }

private val Media.facts: Map<String, Fact?>
    get() = mapOf(
        "playing" to Fact.Flag(playing),
        "video" to Fact.Flag(kind == MediaKind.MEDIA_KIND_VIDEO),
        "title" to Fact.Words(title),
        "artist" to Fact.Words(artist),
        "album" to Fact.Words(album),
        "player" to Fact.Words(player),
        "length" to length.span,
        "position" to position.span,
        "positionAt" to position_at?.moment,
        "recent" to Fact.Groups(
            recent.map { Fact.Group(mapOf("title" to Fact.Words(it.title), "artist" to Fact.Words(it.artist), "ended" to it.ended_at?.moment)) },
        ),
    )

private val Game.facts: Map<String, Fact?>
    get() = mapOf(
        "name" to Fact.Words(name),
        "since" to started_at?.moment,
        "today" to Fact.Groups(
            today.map { Fact.Group(mapOf("name" to Fact.Words(it.name), "since" to it.started_at?.moment, "ended" to it.ended_at?.moment)) },
        ),
    )

private val Chess.facts: Map<String, Fact?>
    get() = mapOf(
        "user" to Fact.Words(user),
        "mode" to mode.choice("CHESS_MODE_"),
        "rating" to rating.fact,
        "best" to best.fact,
        "history" to Fact.Wholes(history),
        "last" to last?.let { Fact.Group(it.facts) },
    )

private val ChessGame.facts: Map<String, Fact?>
    get() = mapOf(
        "result" to result.choice("CHESS_RESULT_"),
        "ending" to ending.choice("CHESS_ENDING_"),
        "color" to color.choice("CHESS_COLOR_"),
        "opponent" to Fact.Words(opponent),
        "opponentRating" to opponent_rating.fact,
        "moves" to moves.fact,
        "delta" to delta.fact,
        "ended" to ended_at?.moment,
        "fen" to Fact.Words(fen),
    )

private fun <E> E.choice(prefix: String) where E : Enum<E>, E : WireEnum = Fact.Choice(value, name.removePrefix(prefix).lowercase())

private val WireDuration?.span get() = Fact.Span(this?.toDuration()?.inWholeSeconds ?: 0)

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

private const val TENTHS = 10

private val Float.percent: Int get() = (this * PERCENT).whole

private val Float.tenths: Fact get() = Fact.Tenths((this * TENTHS).whole)

private val Float.whole: Int get() = if (isNaN()) 0 else roundToInt()

private val Boolean.digit: String get() = if (this) "1" else "0"
