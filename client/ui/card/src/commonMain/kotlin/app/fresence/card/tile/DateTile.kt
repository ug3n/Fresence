package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.fresence.card.resources.Res
import app.fresence.card.resources.date_since
import app.fresence.card.resources.date_until
import app.fresence.card.resources.flight_today
import app.fresence.card.resources.timer_days
import app.fresence.card.resources.timer_days_left
import app.fresence.card.resources.timer_left
import app.fresence.card.resources.unit_hours
import app.fresence.card.resources.unit_minutes
import app.fresence.card.resources.weather_now
import app.fresence.protocol.SlotFallback
import app.fresence.uikit.LocalZone
import app.fresence.uikit.Symbol
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.time.SpanUnit
import app.fresence.uikit.time.localTimeText
import app.fresence.uikit.time.namedDateText
import fresence.content.v1.Form
import fresence.content.v1.Widget
import kotlinx.datetime.LocalDate
import kotlinx.datetime.daysUntil
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.absoluteValue
import kotlin.time.Instant
import androidx.compose.ui.graphics.lerp as lerpColor
import fresence.content.v1.Color as ColorRole

private const val CORNER_GLYPH = 0.66f
private const val CORNER_BLEED = 0.22f
private const val ROW_GLYPH = 0.62f
private const val GLYPH_ICON = 0.5f
private const val GLYPH_TINT = 0.2f
private const val TEXT_SHARE = 0.66f
private const val DATE_SYMBOL = "event"
private val DateInset = 12.dp
private val TallCount = 40.sp
private val RowCount = 20.sp
private val WideCount = 22.sp

private class DateWords(val count: String, val unit: String?, val shortUnit: String?, val name: String, val shortName: String)

@Composable
internal fun BoxWithConstraintsScope.DateTile(widget: Widget, date: Instant) {
    val zone = LocalZone.current
    val today = derivedAtMinute(zone) { it.toLocalDateTime(zone).date }
    val words = widget.closeSpan(date)?.let { momentWords(widget, date, it) } ?: dateWords(widget, date, today)
    ValueRuleLayout(Form.FORM_TIMER, widget, MeasureReading(time = date), Modifier) {
        if (widget.rows > 1) {
            val side = maxHeight * CORNER_GLYPH
            DateGlyph(widget, side, Modifier.align(Alignment.TopEnd).offset(x = side * CORNER_BLEED, y = -side * CORNER_BLEED))
            val textArea = Modifier.align(Alignment.BottomStart).fillMaxWidth().fillMaxHeight(TEXT_SHARE).padding(horizontal = DateInset)
            Box(textArea, contentAlignment = Alignment.CenterStart) {
                DateText(words, TallCount)
            }
        } else {
            val side = maxHeight * ROW_GLYPH
            Row(Modifier.fillMaxSize().padding(horizontal = DateInset), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                DateText(words, if (widget.cols > 2) WideCount else RowCount, Modifier.weight(1f))
                DateGlyph(widget, side)
            }
        }
    }
}

@Composable
private fun dateWords(widget: Widget, date: Instant, today: LocalDate): DateWords {
    val day = date.toLocalDateTime(LocalZone.current).date
    val days = today.daysUntil(day)
    val dayText = namedDateText(day, withYear = day.year != today.year)
    val unit = when {
        days == 0 -> null
        days > 0 && widget.rows > 1 -> Res.plurals.timer_days_left
        else -> Res.plurals.timer_days
    }
    val shortName = widget.label.ifEmpty { countedName(dayText, days) }
    return DateWords(
        count = if (days == 0) stringResource(Res.string.flight_today) else days.absoluteValue.toString(),
        unit = unit?.let { pluralStringResource(it, days.absoluteValue) },
        shortUnit = unit?.let { pluralStringResource(Res.plurals.timer_days, days.absoluteValue) },
        name = if (widget.picksTime && widget.label.isEmpty()) countedName("$dayText, ${localTimeText(date)}", days) else shortName,
        shortName = shortName,
    )
}

@Composable
private fun momentWords(widget: Widget, date: Instant, close: CloseSpan): DateWords {
    val amount = close.span.amount.toInt()
    val short = when (close.span.unit) {
        SpanUnit.NOW -> null
        SpanUnit.MINUTES -> pluralStringResource(Res.plurals.unit_minutes, amount)
        SpanUnit.HOURS -> pluralStringResource(Res.plurals.unit_hours, amount)
        SpanUnit.DAYS -> pluralStringResource(Res.plurals.timer_days, amount)
    }
    val name = widget.label.ifEmpty { countedName(localTimeText(date), if (close.ahead) 1 else -1) }
    return DateWords(
        count = if (short == null) stringResource(Res.string.weather_now) else amount.toString(),
        unit = if (short != null && close.ahead && widget.rows > 1) stringResource(Res.string.timer_left, short) else short,
        shortUnit = short,
        name = name,
        shortName = name,
    )
}

@Composable
private fun countedName(moment: String, side: Int): String = when {
    side > 0 -> stringResource(Res.string.date_until, moment)
    side < 0 -> stringResource(Res.string.date_since, moment)
    else -> moment
}

@Composable
private fun DateText(words: DateWords, count: TextUnit, modifier: Modifier = Modifier) {
    val type = MaterialTheme.typography
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(5.dp)) {
            RuleText("value", words.count, Modifier.alignByBaseline(), countStyle(count))
            if (words.unit != null && shows("unit")) {
                val short = words.shortUnit?.let { mapOf(SlotFallback.SHORT to it) }.orEmpty()
                RuleText("unit", words.unit, Modifier.alignByBaseline(), type.labelLarge, color = muted(), fallbacks = short)
            }
        }
        if (shows("label")) {
            RuleText(
                "label",
                words.name,
                style = type.titleSmall.copy(fontWeight = FontWeight.SemiBold, lineHeight = 17.sp),
                fallbacks = mapOf(SlotFallback.SHORT to words.shortName),
            )
        }
    }
}

@Composable
private fun countStyle(size: TextUnit) = MaterialTheme.typography.displayLarge.copy(
    fontWeight = FontWeight.Bold,
    letterSpacing = (-0.04).em,
    fontFeatureSettings = "tnum",
    fontSize = size,
    lineHeight = size,
)

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun DateGlyph(widget: Widget, side: Dp, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val (fill, ink) = tileColors(widget.color)
    val plate = if (widget.color == ColorRole.COLOR_UNSPECIFIED) colors.primaryContainer else lerpColor(fill, ink, GLYPH_TINT)
    val tint = if (widget.color == ColorRole.COLOR_UNSPECIFIED) colors.onPrimaryContainer else ink
    Box(modifier.slot("glyph").requiredSize(side).clip(MaterialShapes.Cookie12Sided.toShape()).background(plate), contentAlignment = Alignment.Center) {
        Symbol(widget.shownSymbol ?: DATE_SYMBOL, size = side * GLYPH_ICON, tint = tint)
    }
}
