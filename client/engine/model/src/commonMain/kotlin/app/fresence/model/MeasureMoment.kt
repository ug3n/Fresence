package app.fresence.model

import fresence.content.v1.MeasureTile
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.time.Instant

val MeasureTile.pickedDay: LocalDate? get() = day?.let(LocalDate.Formats.ISO::parseOrNull)

val MeasureTile.holdsDate: Boolean get() = at != null || pickedDay != null

fun MeasureTile.startsAt(zone: TimeZone): Instant? = at?.toInstant() ?: pickedDay?.atStartOfDayIn(zone)
