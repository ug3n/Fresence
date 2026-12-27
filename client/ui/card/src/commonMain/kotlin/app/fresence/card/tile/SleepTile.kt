package app.fresence.card.tile

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.fresence.card.geometry.SpanLayout
import app.fresence.card.geometry.spanLayout
import app.fresence.card.resources.Res
import app.fresence.card.resources.sleep_almost
import app.fresence.card.resources.sleep_enough
import app.fresence.card.resources.sleep_hours_unit
import app.fresence.card.resources.sleep_minutes_unit
import app.fresence.card.resources.sleep_short
import app.fresence.card.sky.at
import app.fresence.protocol.SlotFallback
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.twoDigits
import fresence.content.v1.Form
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.stringResource
import kotlin.math.max
import kotlin.math.min
import fresence.content.v1.Color as ColorRole

const val SLEEP_SOURCE = "sleep"
const val SLEEP_SYMBOL = "bed"
private const val ESTIMATE_MARK = "~"
internal const val SLEEP_GOAL_MINUTES = 480
private const val MINUTES_PER_HOUR = 60
private const val ALMOST_MINUTES = 360
internal const val SHOWN_NIGHTS = 10
private const val BAR_SCALE_MINUTES = 600f
private const val PAST_ALPHA = 0.35f
private const val EMPTY_ALPHA = 0.4f
private const val STROKE_SHARE = 0.3f
private const val MOON_SHARE = 0.36f
private const val CORNER_SHARE = 0.46f
private const val EMPTY_CORNER_SHARE = 0.68f
private const val CORNER_MOON_SHARE = 0.15f
private const val CORNER_MOON_OFFSET = 0.27f
private const val PHRASE_CLEAR_SHARE = 0.3f
private const val BAR_GAP_SHARE = 0.03f
private const val BITE_OFFSET_X = 0.5f
private const val BITE_OFFSET_Y = -0.35f
private const val BITE_SHARE = 0.85f
private const val UNIT_SIZE = 0.7f
private val Cell = 70.dp

internal data class SleepSpan(val hours: Int, val minutes: Int)

internal fun sleepSpan(totalMinutes: Int) = SleepSpan(totalMinutes / MINUTES_PER_HOUR, totalMinutes % MINUTES_PER_HOUR)

internal sealed interface Night {
    data object Missing : Night
    data class Slept(val minutes: Int, val estimate: Boolean = false, val past: List<Int> = emptyList()) : Night
    data class Unreadable(val text: String) : Night
}

internal fun MeasureReading?.night(): Night {
    this?.minutes?.let { return Night.Slept(it, estimate, pastMinutes) }
    val text = this?.text ?: return Night.Missing
    return text.takeIf { it.all(Char::isDigit) }?.toIntOrNull()?.let { Night.Slept(it, this.estimate) } ?: Night.Unreadable(text)
}

internal enum class SleepMood { SHORT, ALMOST, ENOUGH }

internal fun sleepMood(minutes: Int): SleepMood = when {
    minutes < ALMOST_MINUTES -> SleepMood.SHORT
    minutes < SLEEP_GOAL_MINUTES -> SleepMood.ALMOST
    else -> SleepMood.ENOUGH
}

internal fun nightBars(night: Night): List<Int> {
    val slept = night as? Night.Slept ?: return List(SHOWN_NIGHTS) { 0 }
    val past = slept.past.takeLast(SHOWN_NIGHTS - 1)
    return List(SHOWN_NIGHTS - 1 - past.size) { 0 } + past + slept.minutes
}

@Composable
private fun SleepMood.text(): String = stringResource(
    when (this) {
        SleepMood.SHORT -> Res.string.sleep_short
        SleepMood.ALMOST -> Res.string.sleep_almost
        SleepMood.ENOUGH -> Res.string.sleep_enough
    },
)

@Composable
private fun sleptTexts(night: Night.Slept): SleptTexts {
    val span = sleepSpan(night.minutes)
    val prefix = if (night.estimate) ESTIMATE_MARK else ""
    val hoursUnit = " " + stringResource(Res.string.sleep_hours_unit)
    val minutesUnit = " " + stringResource(Res.string.sleep_minutes_unit)
    val full = buildString {
        append(prefix)
        if (span.hours > 0) append(span.hours.toString(), hoursUnit)
        if (span.minutes > 0 || span.hours == 0) {
            if (span.hours > 0) append(" ")
            append(if (span.hours > 0) twoDigits(span.minutes) else span.minutes.toString(), minutesUnit)
        }
    }
    return SleptTexts(full, "$prefix${span.hours}:${twoDigits(span.minutes)}", listOf(hoursUnit, minutesUnit))
}

private class SleptTexts(val full: String, val compact: String, val units: List<String>)

@Composable
private fun smallUnits(units: List<String>): (String, TextUnit) -> AnnotatedString {
    val style = SpanStyle(fontSize = UNIT_SIZE.em, fontWeight = FontWeight.Medium, color = muted())
    return remember(units, style) {
        { text, _ ->
            buildAnnotatedString {
                append(text)
                units.forEach { unit ->
                    var at = text.indexOf(unit)
                    while (at >= 0) {
                        addStyle(style, at, at + unit.length)
                        at = text.indexOf(unit, at + unit.length)
                    }
                }
            }
        }
    }
}

@Composable
private fun digitStyle() = valueStyle(MaterialTheme.typography.displaySmall).copy(lineHeight = 1.em)

@Composable
private fun phraseStyle(strong: Boolean) =
    MaterialTheme.typography.headlineSmall.copy(fontWeight = if (strong) FontWeight.SemiBold else FontWeight.Medium, lineHeight = FitLineHeight)

private class SleepInk(val accent: Color, val track: Color, val past: Color)

@Composable
private fun sleepInk(widget: Widget, empty: Boolean): SleepInk {
    val accent = tileColors(if (widget.color == ColorRole.COLOR_PRIMARY) ColorRole.COLOR_TERTIARY else ColorRole.COLOR_PRIMARY).first
    val fade = if (empty) EMPTY_ALPHA else 1f
    return SleepInk(accent.copy(alpha = fade), accent.copy(alpha = TRACK_ALPHA), accent.copy(alpha = PAST_ALPHA * fade))
}

private enum class SleepLayout(val digits: TextUnit, val empty: TextUnit, val phrase: TextUnit) {
    CELL(20.sp, 14.sp, 0.sp),
    WIDE(24.sp, 16.sp, 12.sp),
    SQUARE(36.sp, 26.sp, 15.sp),
    LONG(32.sp, 22.sp, 13.sp),
}

private fun sleepLayout(widget: Widget, polygon: Boolean): SleepLayout = when {
    widget.cols == 1 || polygon -> SleepLayout.CELL
    else -> when (spanLayout(widget.cols, widget.rows)) {
        SpanLayout.WIDE -> SleepLayout.WIDE
        SpanLayout.SQUARE -> SleepLayout.SQUARE
        else -> SleepLayout.LONG
    }
}

@Composable
private fun SleepHero(slept: Night.Slept?, name: String, layout: SleepLayout, textUnit: Float, align: TextAlign) {
    if (slept == null) {
        val style = phraseStyle(strong = true).copy(fontSize = layout.empty * textUnit)
        RuleText(
            "value",
            name,
            style = style,
            color = muted(),
            textAlign = align,
            fallbacks = mapOf(SlotFallback.COMPACT to sourceName(SLEEP_SOURCE)),
            shrinkFirst = true,
        )
    } else {
        val texts = sleptTexts(slept)
        val style = digitStyle().copy(fontSize = layout.digits * textUnit)
        RuleText(
            "value",
            texts.full,
            style = style,
            textAlign = align,
            fallbacks = mapOf(SlotFallback.COMPACT to texts.compact),
            decorate = smallUnits(texts.units),
            shrinkFirst = true,
        )
    }
}

@Composable
private fun SleepPhrase(slept: Night.Slept?, layout: SleepLayout, textUnit: Float, lines: Int, modifier: Modifier = Modifier) {
    slept ?: return
    if (!shows("phrase")) return
    RuleText(
        "phrase",
        sleepMood(slept.minutes).text(),
        modifier,
        style = phraseStyle(strong = false).copy(fontSize = layout.phrase * textUnit),
        color = muted(),
        unruledLines = lines,
    )
}

@Composable
@Suppress("ktlint:compose:modifier-not-used-at-root", "ktlint:standard:max-line-length")
internal fun BoxWithConstraintsScope.SleepForm(widget: Widget, value: MeasureReading?) {
    val night = value.night()
    val unit = (maxHeight / widget.rows.coerceAtLeast(1)) / Cell
    val textUnit = min(unit, 1f)
    val phraseClear = maxWidth * PHRASE_CLEAR_SHARE
    val polygon = LocalTileShape.current != TileShape.TILE_SHAPE_ROUNDED
    val layout = sleepLayout(widget, polygon)
    val slept = night as? Night.Slept
    val ink = sleepInk(widget, slept == null)
    val share = animateFloatAsState(((slept?.minutes ?: 0).toFloat() / SLEEP_GOAL_MINUTES).coerceIn(0f, 1f), Motion.rimFill)
    val name = widget.label.takeIf { it.isNotEmpty() } ?: sourceName(SLEEP_SOURCE)

    @Composable
    fun Hero(align: TextAlign = TextAlign.Start) = SleepHero(slept, name, layout, textUnit, align)

    @Composable
    fun Phrase(lines: Int, modifier: Modifier = Modifier) = SleepPhrase(slept, layout, textUnit, lines, modifier)

    val unreadable = (night as? Night.Unreadable)?.text
    ValueRuleLayout(Form.FORM_RING, widget, value, Modifier) {
        if (unreadable != null) {
            Box(Modifier.fillMaxSize().padding(inset()), Alignment.Center) {
                RuleText("value", unreadable, style = valueStyle().copy(fontSize = layout.digits * textUnit), textAlign = TextAlign.Center)
            }
            return@ValueRuleLayout
        }
        when (layout) {
            SleepLayout.CELL -> Column(
                Modifier.fillMaxSize().padding(if (polygon) inset() else 6.dp * unit),
                Arrangement.spacedBy(2.dp * unit),
                Alignment.CenterHorizontally,
            ) {
                SleepRing({ share.value }, ink, Modifier.weight(1f).aspectRatio(1f, matchHeightConstraintsFirst = true).slot("ring"))
                Hero(TextAlign.Center)
            }
            SleepLayout.WIDE -> Column(Modifier.fillMaxSize().padding(12.dp * unit), Arrangement.spacedBy(2.dp * unit, Alignment.CenterVertically)) {
                Hero()
                Phrase(lines = 2)
            }
            SleepLayout.SQUARE -> Box(Modifier.fillMaxSize()) {
                CornerGauge({ share.value }, ink, (if (slept == null) EMPTY_CORNER_SHARE else CORNER_SHARE), Modifier.fillMaxSize().slot("gauge"))
                Column(Modifier.fillMaxWidth().padding(12.dp * unit), Arrangement.spacedBy(2.dp * unit)) {
                    Hero()
                    Phrase(lines = 1, Modifier.padding(end = phraseClear))
                }
            }
            SleepLayout.LONG -> TextBesideBars(
                140.dp * unit,
                54.dp * unit,
                12.dp * unit,
                6.dp * unit,
                Modifier.fillMaxSize().padding(start = 12.dp * unit, end = 14.dp * unit),
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp * unit)) {
                    Hero()
                    Phrase(lines = 1)
                }
                NightBars(nightBars(night), ink, Modifier.slot("nights"))
            }
        }
    }
}

private fun crescent(center: Offset, radius: Float): Path {
    val disc = Path().apply { addOval(Rect(center, radius)) }
    val bite = Path().apply { addOval(Rect(center + Offset(radius * BITE_OFFSET_X, radius * BITE_OFFSET_Y), radius * BITE_SHARE)) }
    return Path.combine(PathOperation.Difference, disc, bite)
}

private fun DrawScope.arc(center: Offset, radius: Float, stroke: Float, from: Float, sweep: Float, color: Color, cap: StrokeCap = StrokeCap.Round) =
    drawArc(color, from, sweep, false, center - Offset(radius, radius), Size(radius * 2, radius * 2), style = Stroke(stroke, cap = cap))

@Composable
private fun SleepRing(share: () -> Float, ink: SleepInk, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val radius = size.minDimension / 2
        val stroke = radius * STROKE_SHARE
        val outer = radius - stroke / 2
        val filled = share()
        drawCircle(ink.track, outer, center, style = Stroke(stroke))
        if (filled > 0f) arc(center, outer, stroke, -90f, 360f * filled, ink.accent)
        drawPath(crescent(center, radius * MOON_SHARE), ink.accent)
    }
}

@Composable
private fun CornerGauge(share: () -> Float, ink: SleepInk, radiusShare: Float, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val mirror = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
        scale(mirror, 1f) {
            val radius = size.minDimension * radiusShare
            val corner = Offset(size.width, size.height)
            val stroke = radius * STROKE_SHARE
            val mid = radius - stroke / 2
            arc(corner, mid, stroke, 180f, 90f, ink.track, StrokeCap.Butt)
            val filled = share()
            if (filled > 0f) arc(corner, mid, stroke, 180f, 90f * filled, ink.accent)
            drawPath(crescent(corner - Offset(radius * CORNER_MOON_OFFSET, radius * CORNER_MOON_OFFSET), radius * CORNER_MOON_SHARE), ink.accent)
        }
    }
}

@Composable
private fun TextBesideBars(barsMinWidth: Dp, barsMinHeight: Dp, gap: Dp, edge: Dp, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Layout(content, modifier) { (text, bars), constraints ->
        val textWidth = (constraints.maxWidth - barsMinWidth.roundToPx() - gap.roundToPx()).coerceAtLeast(0)
        val textPlaced = text.measure(Constraints(maxWidth = textWidth, maxHeight = constraints.maxHeight))
        val barsWidthPx = (constraints.maxWidth - textPlaced.width - gap.roundToPx()).coerceAtLeast(0)
        val barsHeight = max(barsMinHeight.roundToPx(), textPlaced.height).coerceAtMost(constraints.maxHeight - 2 * edge.roundToPx())
        val barsPlaced = bars.measure(Constraints.fixed(barsWidthPx, barsHeight))
        layout(constraints.maxWidth, constraints.maxHeight) {
            textPlaced.placeRelative(0, (constraints.maxHeight - textPlaced.height) / 2)
            barsPlaced.placeRelative(constraints.maxWidth - barsWidthPx, (constraints.maxHeight - barsHeight) / 2)
        }
    }
}

@Composable
private fun NightBars(nights: List<Int>, ink: SleepInk, modifier: Modifier = Modifier) {
    Canvas(modifier) {
        val mirror = if (layoutDirection == LayoutDirection.Rtl) -1f else 1f
        scale(mirror, 1f) {
            val gap = size.width * BAR_GAP_SHARE
            val width = (size.width - gap * (nights.size - 1)) / nights.size
            val bar = Size(width, size.height)
            nights.forEachIndexed { index, minutes ->
                val last = index == nights.lastIndex
                val x = index * (width + gap)
                drawRoundRect(ink.track, Offset(x, 0f), bar, CornerRadius(width / 2))
                val filled = min(minutes / BAR_SCALE_MINUTES, 1f)
                if (filled > 0f) {
                    clipRect(x, size.height * (1 - filled), x + width, size.height) {
                        drawRoundRect(if (last) ink.accent else ink.past, Offset(x, 0f), bar, CornerRadius(width / 2))
                    }
                }
            }
        }
    }
}
