package app.fresence.card.tile

import kotlinx.datetime.LocalDate
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock
import kotlin.time.Instant

sealed interface NewYearCount {
    data class Days(val days: Int) : NewYearCount
    data class Hours(val hours: Int) : NewYearCount
    data class Keepsake(val year: Int) : NewYearCount
}

private const val SECONDS_PER_HOUR = 3600L
private const val HOURS_PER_DAY = 24L

fun newYearCount(now: Instant, zone: TimeZone, year: Int): NewYearCount {
    val midnight = LocalDate(year, Month.JANUARY, 1).atStartOfDayIn(zone)
    val seconds = (midnight - now).inWholeSeconds
    if (seconds <= 0) return NewYearCount.Keepsake(year)
    val hours = (seconds + SECONDS_PER_HOUR - 1) / SECONDS_PER_HOUR
    val lastDay = LocalDate(year - 1, Month.DECEMBER, 31).atStartOfDayIn(zone)
    if (now >= lastDay) return NewYearCount.Hours(hours.toInt())
    return NewYearCount.Days(now.toLocalDateTime(zone).date.daysUntil(LocalDate(year, Month.JANUARY, 1)))
}

fun comingNewYear(now: Instant = Clock.System.now(), zone: TimeZone = TimeZone.currentSystemDefault()): Int =
    now.toLocalDateTime(zone).date.let { if (it.month == Month.JANUARY) it.year else it.year + 1 }
