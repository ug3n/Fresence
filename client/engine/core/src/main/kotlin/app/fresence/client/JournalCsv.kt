package app.fresence.client

import app.fresence.model.tiles.JournalSpec
import app.fresence.model.toInstant
import fresence.content.v1.FieldValue
import fresence.content.v1.TileRecord
import kotlinx.datetime.IllegalTimeZoneException
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Instant

// Excel reads a file without the mark in the ANSI code page of the system.
private const val UTF8_MARK = "\uFEFF"
private const val LINE_END = "\r\n"
private const val FORMULA_STARTS = "=+-@\t\r"
private const val QUOTED = ",\"\r\n"

internal fun journalCsv(records: List<TileRecord>, spec: JournalSpec?, who: (TileRecord) -> String): String {
    val kept = records.filterNot { it.deleted }.sortedBy { it.at }
    val names = kept.flatMap { it.fields.keys }.distinct().sorted().sortedBy { it != spec?.field }
    val header = listOf("date", "time", "who") + names.map { heading(it, spec) }
    val rows = kept.map { record ->
        val moment = (record.at?.toInstant() ?: Instant.DISTANT_PAST).toLocalDateTime(zoneOf(record.zone))
        listOf(moment.date.toString(), clock(moment.hour * 60 + moment.minute), safe(who(record))) + names.map { cell(record.fields[it]) }
    }
    return UTF8_MARK + (listOf(header.map(::safe)) + rows).joinToString("") { row -> row.joinToString(",", postfix = LINE_END, transform = ::quoted) }
}

private fun heading(name: String, spec: JournalSpec?): String {
    if (spec == null || name != spec.field) return name
    val label = spec.label.ifEmpty { name }
    return if (spec.unit.isEmpty()) label else "$label (${spec.unit})"
}

private fun cell(value: FieldValue?): String {
    if (value == null) return ""
    value.number?.let { return plain(it) }
    value.on?.let { return it.toString() }
    value.time?.let { return clock(it) }
    value.date?.let { return "${it.year}-${two(it.month)}-${two(it.day)}" }
    return safe(value.text ?: value.choice ?: value.place?.name ?: "")
}

private fun plain(number: Double): String {
    if (number == 0.0) return "0"
    val short = number.toString()
    if ('E' !in short) return short.removeSuffix(".0")
    val mantissa = short.substringBefore('E')
    val digits = mantissa.filter { it.isDigit() }.trimEnd('0')
    val point = short.substringAfter('E').toInt() + 1
    val magnitude = when {
        point <= 0 -> "0." + "0".repeat(-point) + digits
        point >= digits.length -> digits + "0".repeat(point - digits.length)
        else -> digits.take(point) + "." + digits.drop(point)
    }
    return if (number < 0) "-$magnitude" else magnitude
}

private fun clock(minutes: Int) = "${two(minutes / 60)}:${two(minutes % 60)}"

private fun two(value: Int) = value.toString().padStart(2, '0')

private fun zoneOf(id: String): TimeZone = try {
    TimeZone.of(id)
} catch (_: IllegalTimeZoneException) {
    TimeZone.currentSystemDefault()
}

// A spreadsheet runs a cell that starts so as a formula.
private fun safe(text: String) = if (text.isNotEmpty() && text[0] in FORMULA_STARTS) "'$text" else text

private fun quoted(cell: String) = if (cell.any { it in QUOTED }) "\"${cell.replace("\"", "\"\"")}\"" else cell
