package app.fresence.client.tiles

import app.fresence.model.tiles.JournalSetup
import app.fresence.model.tiles.JournalSpec
import app.fresence.model.tiles.journalSpecOf
import app.fresence.model.toInstant
import fresence.content.v1.TileRecord
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.minus
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.put
import kotlin.time.Instant

private const val LAST_MINUTE = 24 * 60 - 1

/** `t.records` of the program: by `at`, without a field whose declared type the record does not have. */
internal fun TileDeclaration.recordEntries(records: List<TileRecord>) = JsonArray(
    records.sortedBy { it.at?.toInstant() }.map { held ->
        buildJsonObject {
            held.fields.forEach { (name, value) ->
                if (record[name]?.takes(value) == true) value.toSettingJson()?.let { put(name, it) }
            }
            put("id", held.id.hex())
            put("at", held.at?.toInstant()?.toEpochMilliseconds() ?: 0L)
            if (held.by_.size > 0) put("by", held.by_.hex())
        }
    },
)

internal fun TileDeclaration.firstNumber() = record.entries.firstOrNull { it.value.type == "number" }

internal fun TileDeclaration.journalSetup(tapAdds: Double?, dayStarts: Int): JournalSetup? {
    val (_, field) = firstNumber()?.takeUnless { isShared() } ?: return null
    return JournalSetup(tapAdds, field.value?.doubleOrNull, dayStarts, field.min, field.max)
}

/** The journal of the app edits the first number of a record; a program that declares none has no journal yet. */
internal fun TileDeclaration.journalSpec(tapAdds: Double?, records: List<TileRecord>): JournalSpec? {
    val (name, field) = firstNumber() ?: return null
    val latest = records.sortedByDescending { it.at?.toInstant() }.firstNotNullOfOrNull { it.fields[name]?.number }
    val default = tapAdds ?: field.value?.doubleOrNull ?: latest ?: field.min ?: 1.0
    return journalSpecOf(name, default, field.label ?: name, field.unit)
}

/** The start of the owner's day that holds [at]; a day starts [starts] minutes after midnight. */
internal fun dayStart(at: Instant, zone: TimeZone, starts: Int = 0): Instant {
    val date = at.toLocalDateTime(zone).date
    return startOf(date, zone, starts).takeIf { it <= at } ?: startOf(date.minus(1, DateTimeUnit.DAY), zone, starts)
}

internal fun nextDayStart(after: Instant, zone: TimeZone, starts: Int = 0): Instant {
    val date = after.toLocalDateTime(zone).date
    return startOf(date, zone, starts).takeIf { it > after } ?: startOf(date.plus(1, DateTimeUnit.DAY), zone, starts)
}

private fun startOf(date: LocalDate, zone: TimeZone, starts: Int): Instant {
    val minute = starts.coerceIn(0, LAST_MINUTE)
    return if (minute == 0) date.atStartOfDayIn(zone) else LocalDateTime(date, LocalTime.fromSecondOfDay(minute * 60)).toInstant(zone)
}
