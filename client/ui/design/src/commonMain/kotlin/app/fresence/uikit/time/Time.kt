package app.fresence.uikit.time

import app.fresence.model.toDuration
import app.fresence.model.toInstant
import fresence.content.v1.Media
import fresence.content.v1.TimeMode
import kotlinx.datetime.DateTimeUnit
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.daysUntil
import kotlinx.datetime.plus
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val TWO_DIGITS = 2

fun twoDigits(value: Long): String = value.toString().padStart(TWO_DIGITS, '0')

fun twoDigits(value: Int): String = twoDigits(value.toLong())

fun tenthsText(tenths: Int, separator: String): String = "${tenths / 10}$separator${tenths % 10}"

enum class SpanUnit { NOW, MINUTES, HOURS, DAYS }

data class Span(val unit: SpanUnit, val amount: Long)

fun coarseSpan(duration: Duration): Span {
    val d = duration.absoluteValue
    return when {
        d < 1.minutes -> Span(SpanUnit.NOW, 0)
        d < 1.hours -> Span(SpanUnit.MINUTES, d.inWholeMinutes)
        d < 1.days -> Span(SpanUnit.HOURS, d.inWholeHours)
        else -> Span(SpanUnit.DAYS, d.inWholeDays)
    }
}

fun leftSpan(remaining: Duration): Span {
    val left = remaining.coerceAtLeast(Duration.ZERO)
    val wholeMinutes = left.inWholeMinutes
    return coarseSpan(if (left > wholeMinutes.minutes) (wholeMinutes + 1).minutes else left)
}

enum class ShortUnit { MINUTES, HOURS }

data class ShortSpan(val unit: ShortUnit, val amount: Int)

fun shortSpan(duration: Duration): ShortSpan {
    val d = duration.absoluteValue
    return if (d < 1.hours) ShortSpan(ShortUnit.MINUTES, d.inWholeMinutes.toInt().coerceAtLeast(1)) else ShortSpan(ShortUnit.HOURS, d.inWholeHours.toInt())
}

sealed interface ShortDuration {
    data class Minutes(val minutes: Int) : ShortDuration

    data class HoursMinutes(val hours: Int, val minutes: Int) : ShortDuration {
        val paddedMinutes: String get() = twoDigits(minutes)
    }
}

@Suppress("ktlint:standard:max-line-length")
fun shortDuration(total: Duration): ShortDuration {
    val d = total.coerceAtLeast(Duration.ZERO)
    return if (d <
        1.hours
    ) {
        ShortDuration.Minutes(d.inWholeMinutes.toInt())
    } else {
        ShortDuration.HoursMinutes(d.inWholeHours.toInt(), (d.inWholeMinutes % 60).toInt())
    }
}

fun compactDuration(total: Duration, hoursUnit: String, minutesUnit: String): String = when (val d = shortDuration(total)) {
    is ShortDuration.Minutes -> "${d.minutes}$minutesUnit"
    is ShortDuration.HoursMinutes -> "${d.hours}$hoursUnit ${d.minutes}$minutesUnit"
}

fun elapsedText(elapsed: Duration, daysUnit: String, hoursUnit: String, minutesUnit: String): String {
    val d = elapsed.coerceAtLeast(Duration.ZERO)
    return when {
        d >= 1.days -> "${d.inWholeDays} $daysUnit ${d.inWholeHours % 24} $hoursUnit"
        d >= 1.hours -> "${d.inWholeHours} $hoursUnit ${d.inWholeMinutes % 60} $minutesUnit"
        else -> "${d.inWholeMinutes} $minutesUnit"
    }
}

fun ago(at: Instant, now: Instant): Span = coarseSpan((now - at).coerceAtLeast(Duration.ZERO))

sealed interface Stopwatch {
    data class Clock(val hours: Long, val minutes: Int, val seconds: Int) : Stopwatch {
        fun text(): String {
            val ss = twoDigits(seconds)
            return if (hours > 0) "$hours:${twoDigits(minutes)}:$ss" else "$minutes:$ss"
        }
    }

    data class Days(val days: Long, val hours: Int) : Stopwatch
}

fun clock(duration: Duration): Stopwatch.Clock {
    val d = duration.coerceAtLeast(Duration.ZERO)
    return Stopwatch.Clock(d.inWholeHours, (d.inWholeMinutes % 60).toInt(), (d.inWholeSeconds % 60).toInt())
}

fun stopwatch(duration: Duration): Stopwatch =
    if (duration >= 1.days) Stopwatch.Days(duration.inWholeDays, (duration.inWholeHours % 24).toInt()) else clock(duration)

fun hourMinute(duration: Duration): String {
    val d = duration.coerceAtLeast(Duration.ZERO)
    return "${d.inWholeHours}:${twoDigits(d.inWholeMinutes % 60)}"
}

enum class Direction { UNTIL, SINCE }

fun direction(mode: TimeMode, time: Instant, now: Instant): Direction? = when (mode) {
    TimeMode.TIME_MODE_UNTIL -> Direction.UNTIL.takeIf { time > now }
    TimeMode.TIME_MODE_SINCE -> Direction.SINCE.takeIf { time <= now }
    else -> if (time > now) Direction.UNTIL else Direction.SINCE
}

fun mediaPosition(media: Media, now: Instant): Duration? {
    val position = media.position?.toDuration() ?: return null
    val at = media.position_at?.toInstant()
    val moved = if (media.playing && at != null) position + (now - at).coerceAtLeast(Duration.ZERO) else position
    val length = media.length?.toDuration()
    return if (length != null && length > Duration.ZERO) moved.coerceAtMost(length) else moved
}

fun mediaRemaining(media: Media, now: Instant): Duration? {
    val length = media.length?.toDuration()?.takeIf { it > Duration.ZERO } ?: return null
    val position = mediaPosition(media, now) ?: return null
    return length - position
}

fun mediaProgress(media: Media, now: Instant): Float? {
    val length = media.length?.toDuration()?.takeIf { it > Duration.ZERO } ?: return null
    val position = mediaPosition(media, now) ?: return null
    return (position / length).toFloat().coerceIn(0f, 1f)
}

fun allUnitValues(span: Duration) = listOf(span.inWholeDays, span.inWholeHours % 24, span.inWholeMinutes % 60, span.inWholeSeconds % 60)

fun unitValues(span: Duration): List<Long> {
    val all = allUnitValues(span)
    return all.drop(all.dropLast(1).indexOfFirst { it > 0 }.takeIf { it >= 0 } ?: all.lastIndex)
}

data class YearsAndDays(val years: Int, val days: Long)

fun yearsAndDays(a: Instant, b: Instant, zone: TimeZone): YearsAndDays {
    val start = minOf(a, b).toLocalDateTime(zone)
    val end = maxOf(a, b).toLocalDateTime(zone)
    val years = (end.year - start.year).let { if (start.anniversary(it) > end) it - 1 else it }
    val last = start.anniversary(years)
    val days = last.date.daysUntil(end.date) - if (end.time < last.time) 1 else 0
    return YearsAndDays(years, days.toLong())
}

private fun LocalDateTime.anniversary(years: Int): LocalDateTime = LocalDateTime(date.plus(years, DateTimeUnit.YEAR), time)
