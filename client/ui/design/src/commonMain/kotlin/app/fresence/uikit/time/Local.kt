package app.fresence.uikit.time

import app.fresence.protocol.SchemaLimits
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.UtcOffset
import kotlinx.datetime.asTimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.daysUntil
import kotlinx.datetime.offsetAt
import kotlinx.datetime.plus
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import kotlin.math.abs
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

fun timeOfDay(at: Instant, zone: TimeZone): String = at.toLocalDateTime(zone).let { "${twoDigits(it.hour)}:${twoDigits(it.minute)}" }

private const val SECONDS_PER_HOUR = 3600L

fun Instant.floorToHour(zone: TimeZone): Instant {
    val offset = zone.offsetAt(this).totalSeconds
    val local = epochSeconds + offset
    return Instant.fromEpochSeconds(local - local.mod(SECONDS_PER_HOUR) - offset)
}

fun hourLabel(at: Instant, zone: TimeZone): String = twoDigits(at.toLocalDateTime(zone).hour)

fun zoneAt(utcOffsetS: Int): TimeZone = UtcOffset(seconds = utcOffsetS.coerceIn(SchemaLimits.utcOffsets)).asTimeZone()

fun clockAt(at: Instant, utcOffsetS: Int): LocalTime = at.toLocalDateTime(zoneAt(utcOffsetS)).time

sealed interface DayMark {
    data class Weekday(val day: DayOfWeek) : DayMark
    data class Date(val date: LocalDate, val withYear: Boolean) : DayMark
}

private const val WEEKDAY_REACH_DAYS = 6

fun dayMark(at: Instant, now: Instant, zone: TimeZone): DayMark? {
    val date = at.toLocalDateTime(zone).date
    val today = now.toLocalDateTime(zone).date
    val days = today.daysUntil(date)
    return when {
        days == 0 -> null
        abs(days) <= WEEKDAY_REACH_DAYS -> DayMark.Weekday(date.dayOfWeek)
        else -> DayMark.Date(date, withYear = date.year != today.year)
    }
}

val MorningAt = LocalTime(8, 0)

fun nextMorning(now: Instant, zone: TimeZone): Instant {
    val today = now.toLocalDateTime(zone).date
    val todayMorning = today.atTime(MorningAt).toInstant(zone)
    if (todayMorning > now) return todayMorning
    return today.plus(1, DateTimeUnit.DAY).atTime(MorningAt).toInstant(zone)
}

val NightFrom = LocalTime(23, 0)
val NightTo = LocalTime(7, 0)
const val HOURS_PER_DAY = 24f
private const val MINUTES_PER_DAY = 24 * 60
private const val SECONDS_PER_MINUTE = 60

fun isNight(time: LocalTime): Boolean = time >= NightFrom || time < NightTo

fun offsetGapMinutes(memberOffsetS: Int, viewerOffsetS: Int): Int = (memberOffsetS - viewerOffsetS) / SECONDS_PER_MINUTE

fun signedHours(gapMinutes: Int): String {
    val sign = if (gapMinutes < 0) "-" else "+"
    val abs = abs(gapMinutes)
    return if (abs % 60 == 0) "$sign${abs / 60}" else "$sign${abs / 60}:${twoDigits(abs % 60)}"
}

enum class DayShift { SAME, AHEAD, BEHIND }

fun dayShift(now: Instant, memberOffsetS: Int, viewer: TimeZone): DayShift {
    val member = now.toLocalDateTime(zoneAt(memberOffsetS)).date
    val here = now.toLocalDateTime(viewer).date
    return when {
        member > here -> DayShift.AHEAD
        member < here -> DayShift.BEHIND
        else -> DayShift.SAME
    }
}

fun weekdayAt(now: Instant, utcOffsetS: Int): DayOfWeek = now.toLocalDateTime(zoneAt(utcOffsetS)).dayOfWeek

enum class DayPhase { MORNING, NIGHT }

data class PhaseChange(val phase: DayPhase, val after: Duration)

fun nextPhaseChange(local: LocalTime): PhaseChange {
    val phase = if (isNight(local)) DayPhase.MORNING else DayPhase.NIGHT
    val target = if (phase == DayPhase.MORNING) NightTo else NightFrom
    val minutes = (target.hour * 60 + target.minute) - (local.hour * 60 + local.minute)
    return PhaseChange(phase, (if (minutes <= 0) minutes + MINUTES_PER_DAY else minutes).minutes)
}

val DayWindow = 24.hours

data class DayPart(val from: Duration, val to: Duration, val night: Boolean)

fun LocalTime.after(duration: Duration): LocalTime {
    val minutes = (hour * 60 + minute + duration.inWholeMinutes).mod(MINUTES_PER_DAY.toLong()).toInt()
    return LocalTime(minutes / 60, minutes % 60)
}

fun LocalTime.hhmm(): String = "${twoDigits(hour)}:${twoDigits(minute)}"

fun dayPartsAhead(local: LocalTime): List<DayPart> {
    val parts = mutableListOf<DayPart>()
    var from = Duration.ZERO
    while (from < DayWindow) {
        val at = local.after(from)
        val length = nextPhaseChange(at).after
        parts += DayPart(from, minOf(from + length, DayWindow), isNight(at))
        from += length
    }
    return parts
}
