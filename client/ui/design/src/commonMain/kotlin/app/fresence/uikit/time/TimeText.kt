package app.fresence.uikit.time

import androidx.compose.runtime.Composable
import app.fresence.uikit.LocalZone
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.date_named
import app.fresence.uikit.resources.date_named_year
import app.fresence.uikit.resources.date_short
import app.fresence.uikit.resources.date_short_year
import app.fresence.uikit.resources.date_with_weekday
import app.fresence.uikit.resources.decimal_separator
import app.fresence.uikit.resources.duration_hours_minutes
import app.fresence.uikit.resources.loadPluralString
import app.fresence.uikit.resources.loadString
import app.fresence.uikit.resources.months_short
import app.fresence.uikit.resources.span_days_ago
import app.fresence.uikit.resources.span_hours_ago
import app.fresence.uikit.resources.span_in_days
import app.fresence.uikit.resources.span_in_hours
import app.fresence.uikit.resources.span_in_minutes
import app.fresence.uikit.resources.span_in_now
import app.fresence.uikit.resources.span_left_days
import app.fresence.uikit.resources.span_left_hours
import app.fresence.uikit.resources.span_left_minutes
import app.fresence.uikit.resources.span_minutes_ago
import app.fresence.uikit.resources.span_now
import app.fresence.uikit.resources.span_short_hours
import app.fresence.uikit.resources.span_short_minutes
import app.fresence.uikit.resources.span_unit_hours
import app.fresence.uikit.resources.span_unit_minutes
import app.fresence.uikit.resources.stopwatch_days
import app.fresence.uikit.resources.weekdays_short
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.number
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringArrayResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

@Composable
fun agoText(at: Instant): String = spanAgo(derivedAtMinute(at) { ago(at, it) })

suspend fun warmAgoAndLeftTexts() = withContext(Dispatchers.Default) {
    listOf(Res.string.span_now, Res.string.span_minutes_ago, Res.string.span_hours_ago, Res.string.span_left_minutes, Res.string.span_left_hours)
        .forEach { loadString(it) }
    listOf(Res.plurals.span_days_ago, Res.plurals.span_left_days).forEach { loadPluralString(it, 1) }
}

@Composable
fun spanAgo(span: Span): String {
    val n = span.amount.toInt()
    return when (span.unit) {
        SpanUnit.NOW -> stringResource(Res.string.span_now)
        SpanUnit.MINUTES -> stringResource(Res.string.span_minutes_ago, n)
        SpanUnit.HOURS -> stringResource(Res.string.span_hours_ago, n)
        SpanUnit.DAYS -> pluralStringResource(Res.plurals.span_days_ago, n, n)
    }
}

@Composable
fun inText(at: Instant): String {
    val span = derivedAtMinute(at) { coarseSpan(at - it) }
    val n = span.amount.toInt()
    return when (span.unit) {
        SpanUnit.NOW -> stringResource(Res.string.span_in_now)
        SpanUnit.MINUTES -> stringResource(Res.string.span_in_minutes, n)
        SpanUnit.HOURS -> stringResource(Res.string.span_in_hours, n)
        SpanUnit.DAYS -> pluralStringResource(Res.plurals.span_in_days, n, n)
    }
}

@Composable
fun leftUntilText(at: Instant): String {
    val span = derivedAtMinute(at) { leftSpan(at - it) }
    val n = span.amount.toInt()
    return when (span.unit) {
        SpanUnit.NOW, SpanUnit.MINUTES -> stringResource(Res.string.span_left_minutes, n.coerceAtLeast(1))
        SpanUnit.HOURS -> stringResource(Res.string.span_left_hours, n)
        SpanUnit.DAYS -> pluralStringResource(Res.plurals.span_left_days, n, n)
    }
}

@Composable
fun shortSpanText(duration: Duration): String = shortSpanText(shortSpan(duration))

@Composable
fun shortSpanText(span: ShortSpan): String = when (span.unit) {
    ShortUnit.MINUTES -> stringResource(Res.string.span_short_minutes, span.amount)
    ShortUnit.HOURS -> stringResource(Res.string.span_short_hours, span.amount)
}

private const val AMOUNT = "{n}"

suspend fun loadShortSpanText(): (Duration) -> String {
    val minutes = loadString(Res.string.span_short_minutes, AMOUNT)
    val hours = loadString(Res.string.span_short_hours, AMOUNT)
    return { duration ->
        val span = shortSpan(duration)
        val pattern = when (span.unit) {
            ShortUnit.MINUTES -> minutes
            ShortUnit.HOURS -> hours
        }
        pattern.replace(AMOUNT, span.amount.toString())
    }
}

@Composable
fun shortUnitText(unit: ShortUnit): String = stringResource(if (unit == ShortUnit.MINUTES) Res.string.span_unit_minutes else Res.string.span_unit_hours)

@Composable
fun leftText(duration: Duration): String {
    val span = shortSpan(duration)
    return when (span.unit) {
        ShortUnit.MINUTES -> stringResource(Res.string.span_left_minutes, span.amount)
        ShortUnit.HOURS -> stringResource(Res.string.span_left_hours, span.amount)
    }
}

@Composable
fun shortDurationText(total: Duration): String = when (val d = shortDuration(total)) {
    is ShortDuration.Minutes -> stringResource(Res.string.span_short_minutes, d.minutes)
    is ShortDuration.HoursMinutes -> stringResource(Res.string.duration_hours_minutes, d.hours, d.paddedMinutes)
}

@Composable
fun compactDurationText(total: Duration): String = compactDuration(total, shortUnitText(ShortUnit.HOURS), shortUnitText(ShortUnit.MINUTES))

@Composable
fun stopwatchText(duration: Duration): String = when (val s = stopwatch(duration)) {
    is Stopwatch.Clock -> s.text()
    is Stopwatch.Days -> stringResource(Res.string.stopwatch_days, s.days.toInt(), s.hours)
}

@Composable
fun clockText(at: Instant): String = listOfNotNull(dayText(at), localTimeText(at)).joinToString(" ")

@Composable
fun dayText(at: Instant): String? {
    val zone = LocalZone.current
    return dayMarkText(derivedAtMinute(at to zone) { dayMark(at, it, zone) })
}

@Composable
private fun dayMarkText(mark: DayMark?): String? = when (mark) {
    null -> null
    is DayMark.Weekday -> weekdayText(mark.day)
    is DayMark.Date -> shortDateText(mark.date, mark.withYear)
}

@Composable
fun weekdayText(day: DayOfWeek): String = stringArrayResource(Res.array.weekdays_short).getOrElse(day.ordinal) { "" }

@Composable
fun shortDateText(date: LocalDate, withYear: Boolean = false): String = dateText(if (withYear) Res.string.date_short_year else Res.string.date_short, date)

@Composable
fun namedDateText(date: LocalDate, withYear: Boolean = false): String = dateText(if (withYear) Res.string.date_named_year else Res.string.date_named, date)

@Composable
fun weekdayDateText(date: LocalDate): String = stringResource(Res.string.date_with_weekday, weekdayText(date.dayOfWeek), shortDateText(date))

@Composable
private fun dateText(pattern: StringResource, date: LocalDate): String {
    val month = stringArrayResource(Res.array.months_short).getOrElse(date.month.ordinal) { "" }
    return stringResource(pattern, date.day.toString(), month, twoDigits(date.day), twoDigits(date.month.number), date.year.toString())
}

@Composable
fun decimalSeparator(): String = stringResource(Res.string.decimal_separator)

@Composable
fun localTimeText(at: Instant): String = timeOfDay(at, LocalZone.current)
