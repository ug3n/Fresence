package app.fresence.card.tile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LastBaseline
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.resources.Res
import app.fresence.card.resources.timer_days
import app.fresence.card.resources.timer_days_ago
import app.fresence.card.resources.timer_days_left
import app.fresence.protocol.SlotFallback
import app.fresence.uikit.LocalZone
import app.fresence.uikit.Symbol
import app.fresence.uikit.now
import app.fresence.uikit.secondNow
import app.fresence.uikit.time.localTimeText
import app.fresence.uikit.time.shortDateText
import fresence.content.v1.Form
import fresence.content.v1.TimeMode
import fresence.content.v1.Widget
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.PluralStringResource
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private val SheetBand = 26.dp
private val SmallSheetBand = 16.dp
private const val NUMERAL = 0.48f
private const val SMALL_NUMERAL = 0.43f
private const val CAPTION = 0.11f
private const val TALL_CAPTION = 0.065f
private const val LONG_DAYS = 10L
private const val SHEET_UNIT_SHARE = 0.65f
private const val HOLE_X = 0.12f
private const val ROUND_OVERSHOOT = 0.03f

@Composable
internal fun TimerSheet(widget: Widget, time: Instant) {
    ValueRuleLayout(Form.FORM_TIMER, widget, MeasureReading(time = time), Modifier) { TimerSheetPage(widget, time) }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun BoxWithConstraintsScope.TimerSheetPage(widget: Widget, time: Instant) {
    val current = if (showsSeconds() && (time - now()).absoluteValue < 1.days) secondNow() else now()
    val span = (time - current).absoluteValue
    val cells = unitCells(span, showsSeconds())
    val lead = cells.first()
    val unit = lead.name
    val remaining = widget.timeMode == TimeMode.TIME_MODE_UNTIL || time > current
    val next = cells.getOrNull(1)?.takeUnless {
        it.value == 0L || unit == UnitName.DAYS && lead.value >= LONG_DAYS
    }?.let { "${if (remaining) "" else "+"}${it.value} ${if (it.name == UnitName.MINUTES) it.fullName() else stringResource(it.name.short)}" }
    val small = widget.cols == 1
    val tall = widget.rows > 1
    val wide = widget.cols >= 4
    val fill = tileColors(widget.color).first
    val ink = LocalContentColor.current
    val band = if (small) SmallSheetBand else SheetBand
    val unitWidth = maxWidth * SHEET_UNIT_SHARE
    val titleInset = maxWidth * HOLE_X + 8.dp
    val numeral = valueStyle().copy(fontSize = with(LocalDensity.current) { (maxHeight * if (small) SMALL_NUMERAL else NUMERAL).toSp() })
    val overshoot = with(LocalDensity.current) { numeral.fontSize.toDp() * ROUND_OVERSHOOT }
    val label = MaterialTheme.typography.labelMedium
    val caption = label.copy(fontSize = with(LocalDensity.current) { maxOf(maxHeight * if (tall) TALL_CAPTION else CAPTION, label.fontSize.toDp()).toSp() })
    Column(Modifier.fillMaxSize()) {
        Box(
            Modifier.fillMaxWidth().heightIn(min = band).drawBehind {
                drawRect(ink)
                listOf(HOLE_X, 1 - HOLE_X).forEach { drawCircle(fill, band.toPx() * 0.14f, Offset(size.width * it, band.toPx() * 0.32f)) }
            },
            Alignment.Center,
        ) {
            val title = widget.label.ifEmpty { ownTitle(widget, time) }
            val titleIcon: (@Composable () -> Unit)? = widget.ownIcon?.let { icon -> { Symbol(icon, size = LabelIconSize, tint = fill) } }
            if (!small && title.isNotEmpty() && shows("label")) {
                RuleText("label", title, Modifier.padding(horizontal = titleInset, vertical = 4.dp), label, fill, TextAlign.Center, icon = titleIcon)
            }
        }
        Box(Modifier.fillMaxWidth().weight(1f).padding(horizontal = if (tall) 4.dp else 12.dp, vertical = 4.dp), Alignment.Center) {
            val unitText = if (unit == UnitName.DAYS) pluralStringResource(daysUnit(widget, remaining), lead.value.toInt()) else lead.fullName()
            val shortUnit = mapOf(SlotFallback.SHORT to stringResource(unit.short))
            when {
                small -> RuleText("value", lead.value.toString(), style = numeral, textAlign = TextAlign.Center)
                tall -> Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                    RuleText(
                        "value",
                        lead.value.toString(),
                        Modifier.weight(1f, fill = false).clipToBounds().endBelowBaseline(overshoot),
                        numeral,
                        textAlign = TextAlign.Center,
                    )
                    RuleText("unit", unitText, Modifier.padding(top = 8.dp), caption, textAlign = TextAlign.Center, fallbacks = shortUnit)
                }
                wide -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    RuleText("value", lead.value.toString(), style = numeral)
                    RuleText("unit", unitText, style = caption, fallbacks = shortUnit)
                }
                else -> Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally), Alignment.CenterVertically) {
                    RuleText("value", lead.value.toString(), Modifier.weight(1f, fill = false), numeral)
                    Column(Modifier.widthIn(max = unitWidth)) {
                        RuleText("unit", unitText, style = caption, fallbacks = shortUnit)
                        if (next != null && shows("next")) RuleText("next", next, style = caption)
                    }
                }
            }
        }
    }
}

@Composable
private fun ownTitle(widget: Widget, time: Instant): String = when {
    !widget.ownsDate -> ""
    widget.closeSpan(time) != null -> localTimeText(time)
    else -> shortDateText(time.toLocalDateTime(LocalZone.current).date)
}

private fun daysUnit(widget: Widget, remaining: Boolean): PluralStringResource = when {
    !widget.ownsDate -> Res.plurals.timer_days
    remaining -> Res.plurals.timer_days_left
    else -> Res.plurals.timer_days_ago
}

private fun Modifier.endBelowBaseline(overshoot: Dp) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, minOf(placeable.height, placeable[LastBaseline] + overshoot.roundToPx())) { placeable.place(0, 0) }
}
