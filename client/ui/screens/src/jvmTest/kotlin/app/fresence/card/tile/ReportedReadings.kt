package app.fresence.card.tile

import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.toInstant
import app.fresence.model.toWire
import com.squareup.wire.Instant
import fresence.content.v1.Element
import fresence.content.v1.Media
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private const val NS_PER_MS = 1_000_000L
private const val LATE_FRAME_MS = 100L

internal sealed interface Reported {
    val tMs: Long

    data class Told(override val tMs: Long, val readings: Readings) : Reported

    data class Late(override val tMs: Long, val ms: Long) : Reported
}

internal fun reportedReadings(): File? = System.getenv("FRESENCE_READINGS")?.let(::File)

// The readings of one element on each card of a dev report (`ReadingTape`), told as if each came at `now`: the addresses of its covers lead to pictures from `cover(song, address)`.
internal fun reported(events: String, element: String, now: kotlin.time.Instant, cover: (String, String) -> String): List<List<Reported>> {
    val all = events.lineSequence().filter { it.isNotBlank() }.map { Json.parseToJsonElement(it).jsonObject }.sortedBy { it.ms() }.toList()
    val told = all.filter { it.type() == "reading" && it.getValue("element").jsonPrimitive.content == element }
    return told.groupBy { it.getValue("card").jsonPrimitive.content }.values.map { ofCard ->
        (ofCard.map { it.told(now, cover) } + all.late()).sortedBy { it.tMs }.dropWhile { it is Reported.Late }
    }
}

private fun JsonObject.type() = getValue("type").jsonPrimitive.content

private fun JsonObject.ms() = getValue("t_ns").jsonPrimitive.long / NS_PER_MS

private fun JsonObject.told(now: kotlin.time.Instant, cover: (String, String) -> String): Reported.Told {
    val shift = now - kotlin.time.Instant.fromEpochMilliseconds(getValue("wall_ms").jsonPrimitive.long)
    val readings = getValue("told").jsonObject.entries.associate { (device, told) ->
        val element = Element.ADAPTER.decode(checkNotNull(told.jsonPrimitive.content.decodeBase64()))
        DeviceId(device.encodeUtf8()) to mapOf(ElementId(element.id) to element.movedBy(shift, cover))
    }
    return Reported.Told(ms(), readings)
}

private fun List<JsonObject>.late(): List<Reported.Late> {
    val frames = filter { it.type() == "frame" }.map { Reported.Late(it.ms(), it.getValue("dur_ms").jsonPrimitive.double.toLong()) }
    val shown = filter { it.type() == "shown" }
    val absences = shown.zipWithNext().filter { (left, back) -> !left.shown() && back.shown() }.map { (left, back) ->
        Reported.Late(
            left.ms(),
            back.ms() - left.ms(),
        )
    }
    return (frames + absences).filter { it.ms > LATE_FRAME_MS }
}

private fun JsonObject.shown() = getValue("shown").jsonPrimitive.boolean

private fun Element.movedBy(shift: Duration, cover: (String, String) -> String) = copy(
    observed_at = observed_at?.movedBy(shift),
    media = media?.movedBy(shift, cover),
    weather = weather?.let { told ->
        told.copy(
            hours = told.hours.map { it.copy(at = it.at?.movedBy(shift)) },
            days = told.days.map { it.copy(sunrise = it.sunrise?.movedBy(shift), sunset = it.sunset?.movedBy(shift)) },
        )
    },
)

private fun Media.movedBy(shift: Duration, cover: (String, String) -> String) = copy(
    position_at = position_at?.movedBy(shift),
    art_url = if (art_url.isEmpty()) "" else cover(title, art_url),
    recent = recent.map { it.copy(ended_at = it.ended_at?.movedBy(shift), art_url = if (it.art_url.isEmpty()) "" else cover(it.title, it.art_url)) },
)

private fun Instant.movedBy(shift: Duration): Instant = (toInstant() + shift.inWholeMilliseconds.milliseconds).toWire()
