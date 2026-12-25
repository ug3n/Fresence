package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import app.fresence.card.motion.TileProp
import app.fresence.card.motion.prop
import app.fresence.card.resources.Res
import app.fresence.card.resources.tile_cores
import app.fresence.card.resources.tile_free
import app.fresence.card.resources.tile_missing
import app.fresence.card.resources.tile_of
import app.fresence.protocol.SlotFallback
import app.fresence.uikit.Symbol
import fresence.content.v1.Form
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

val LoadSources = setOf("cpu", "memory", "disk")

const val DISK_SOURCE = "disk"
const val CPU_SOURCE = "cpu"
private const val ARC_START = 135f
private const val ARC_SWEEP = 270f
const val ARC_STROKE_FRACTION = 0.09f
const val ARC_GLYPH_FRACTION = 0.3f
const val ARC_GAP_FRACTION = 0.46f
const val ARC_VALUE_FRACTION = 0.62f
private const val ARC_VALUE_WIDTH_FRACTION = 0.76f
private const val DIMM_ASPECT = 2f
private const val DIMM_PINS = 8
private const val DIMM_NOTCH = 5
private const val MAX_CORE_BARS = 16
private const val PERCENT = 100
internal const val PERCENT_SIGN = "%"
private const val LINE_PROBE = "0"
val ArcValueMaxSize = 18.sp
private val ArcLabelMaxSize = 11.sp
val LoadAmountMaxSize = 16.sp
val LoadGap = 10.dp
private const val CORE_GAP_SHARE = 0.3f
const val ARC_VALUE_LIFT = 0.04f
val CoreBarGap = 3.dp
val CoreBarMaxWidth = 8.dp
val CoreBarsHeight = 20.dp

@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun BoxWithConstraintsScope.LoadForm(widget: Widget, value: MeasureReading?) {
    val fill = animatedFill(value?.fill ?: 0f)
    val glyph = Glyph(widget.ownIcon, figureOf(widget.source))
    val percent = value?.let(::percentOf) ?: stringResource(Res.string.tile_missing)
    TileInner(padding = PaddingValues(inset()), contentAlignment = Alignment.Center) {
        ValueRuleLayout(Form.FORM_RING, widget, value, Modifier) { LoadLook(widget, value, { fill.value }, percent, glyph) }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun BoxWithConstraintsScope.LoadLook(widget: Widget, value: MeasureReading?, fill: () -> Float, percent: String, glyph: Glyph) {
    val height = maxHeight
    if (maxWidth <= height * WIDE_RING_RATIO) {
        val diameter = min(maxWidth, height)
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { LoadArc(fill, diameter, percent, glyph, widget.label) }
        return
    }
    val freeWidth = if (widget.source == DISK_SOURCE && value?.hasBytes == true) {
        measured(stringResource(Res.string.tile_free), MaterialTheme.typography.labelMedium.copy(fontSize = MinFitSize)).width
    } else {
        0.dp
    }
    val diameter = min(height, maxWidth - LoadGap - freeWidth)
    Row(Modifier.fillMaxSize(), Arrangement.spacedBy(LoadGap), Alignment.CenterVertically) {
        LoadArc(fill, diameter, percent, glyph, label = null)
        Column(Modifier.weight(1f), Arrangement.Center) {
            val source = widget.source?.let { sourceName(it) }
            val label = widget.label.takeIf { it.isNotEmpty() } ?: source
            if (label != null && shows("label") && (value?.hasBytes != true || height >= labeledBytesHeight())) {
                RuleText(
                    "label",
                    label,
                    style = MaterialTheme.typography.labelMedium,
                    color = muted(),
                    fallbacks = source?.let {
                        mapOf(SlotFallback.SHORT to it)
                    }.orEmpty(),
                )
            }
            LoadDetail(widget.source, value)
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun ColumnScope.LoadDetail(source: String?, value: MeasureReading?) {
    val cores = value?.parts.orEmpty()
    val used = value?.usedBytes
    val total = value?.totalBytes
    val amount = valueStyle().copy(fontSize = LoadAmountMaxSize)
    val note = MaterialTheme.typography.labelMedium
    when {
        cores.isNotEmpty() -> {
            CoreBars(cores, Modifier.fillMaxWidth().weight(1f).heightIn(max = CoreBarsHeight).slot("cores"))
            if (shows("count")) RuleText("count", pluralStringResource(Res.plurals.tile_cores, cores.size, cores.size), style = note, color = muted())
        }
        used != null && total != null && total > 0 && source == DISK_SOURCE -> {
            RuleText("amount", byteSize((total - used).coerceAtLeast(0)), Modifier.weight(1f, fill = false), style = amount)
            RuleText("unit", stringResource(Res.string.tile_free), style = note, color = muted())
        }
        used != null && total != null && total > 0 -> {
            RuleText("amount", byteSize(used), Modifier.weight(1f, fill = false), style = amount)
            RuleText("unit", stringResource(Res.string.tile_of, byteSize(total)), style = note, color = muted())
        }
        else -> value?.text?.takeIf {
            it.isNotEmpty() && it != percentOf(value) && shows("text")
        }?.let { RuleText("text", it, style = amount, unruledLines = 2) }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun LoadArc(fraction: () -> Float, diameter: Dp, percent: String, glyph: Glyph, label: String?) {
    val ink = LocalContentColor.current
    val stroke = diameter * ARC_STROKE_FRACTION
    Box(Modifier.size(diameter)) {
        Canvas(Modifier.fillMaxSize()) { drawLoadArc(fraction(), stroke.toPx(), ink) }
        Box(
            Modifier.size(diameter * ARC_VALUE_WIDTH_FRACTION, diameter * ARC_VALUE_FRACTION).align(Alignment.Center).offset(y = -diameter * ARC_VALUE_LIFT),
            contentAlignment = Alignment.Center,
        ) {
            RuleText(
                "value",
                percent,
                Modifier.prop(TileProp.BIG_VALUE),
                style = valueStyle().copy(fontSize = ArcValueMaxSize),
                textAlign = TextAlign.Center,
                fallbacks = bareNumberFallback(percent, percent.endsWith(PERCENT_SIGN)),
                shrinkFirst = true,
            )
        }
        val glyphHeight = diameter * ARC_GLYPH_FRACTION
        Box(Modifier.align(Alignment.BottomCenter).size(diameter * ARC_GAP_FRACTION, glyphHeight), contentAlignment = Alignment.Center) {
            if (label.isNullOrEmpty()) {
                Box(Modifier.fillMaxSize().slot("figure"), contentAlignment = Alignment.Center) { GlyphMark(glyph, glyphHeight) }
            } else {
                RuleText("label", label, color = muted(), style = MaterialTheme.typography.labelMedium.copy(fontSize = ArcLabelMaxSize), icon = {
                    GlyphMark(glyph, glyphHeight)
                })
            }
        }
    }
}

@Composable
private fun labeledBytesHeight(): Dp {
    val label = MaterialTheme.typography.labelMedium.let { it.copy(lineHeight = it.fitLineHeight) }
    val amount = valueStyle().copy(fontSize = LoadAmountMaxSize).let { it.copy(lineHeight = it.fitLineHeight) }
    return measured(LINE_PROBE, label).height * 2 + measured(LINE_PROBE, amount).height
}

fun percentOf(value: MeasureReading): String? = value.fill?.let(::percentText)

internal fun percentText(fill: Float): String = "${wholePercent(fill)}$PERCENT_SIGN"

// Half up on thousandths: Float.toString differs on wasm, so the text goes through integers.
internal fun wholePercent(fill: Float): Int = ((fill * THOUSAND).roundToInt() + HALF_PERCENT_IN_THOUSANDTHS).floorDiv(THOUSANDTHS_PER_PERCENT)

private const val THOUSAND = 1000f
private const val HALF_PERCENT_IN_THOUSANDTHS = 5
private const val THOUSANDTHS_PER_PERCENT = 10

private class Glyph(val icon: String?, val figure: Figure?)

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun GlyphMark(glyph: Glyph, height: Dp) {
    val ink = LocalContentColor.current
    when {
        glyph.icon != null -> Symbol(glyph.icon, size = height)
        glyph.figure == Figure.STICK -> Canvas(Modifier.fillMaxSize()) { drawDimm(ink) }
        glyph.figure != null -> Canvas(Modifier.fillMaxSize()) { drawFigure(glyph.figure, 1f, FlatInk(ink, ink, ink.copy(alpha = TRACK_ALPHA))) }
    }
}

fun DrawScope.drawLoadArc(fraction: Float, strokePx: Float, ink: Color) {
    val r = size.minDimension / 2 - strokePx / 2
    val topLeft = Offset(center.x - r, center.y - r)
    val box = Size(r * 2, r * 2)
    drawArc(ink.copy(alpha = TRACK_ALPHA), ARC_START, ARC_SWEEP, false, topLeft, box, style = Stroke(strokePx, cap = StrokeCap.Round))
    drawArc(ink, ARC_START, ARC_SWEEP * fraction.coerceIn(0f, 1f), false, topLeft, box, style = Stroke(strokePx, cap = StrokeCap.Round))
}

fun DrawScope.drawDimm(ink: Color) {
    val width = minOf(size.width, size.height * DIMM_ASPECT)
    val height = width / DIMM_ASPECT
    val left = (size.width - width) / 2
    val top = (size.height - height) / 2
    val board = height * 0.64f
    val chip = board * 0.5f
    val chipGap = (width - chip * 3) / 4
    val boardShape = Path().apply {
        fillType = PathFillType.EvenOdd
        addRoundRect(RoundRect(left, top, left + width, top + board, CornerRadius(height * 0.1f)))
        for (i in 0 until 3) {
            val x = left + chipGap + i * (chip + chipGap)
            addRect(Rect(x, top + (board - chip) / 2, x + chip, top + (board + chip) / 2))
        }
    }
    drawPath(boardShape, ink)
    val pitch = width / DIMM_PINS
    for (i in 0 until DIMM_PINS) {
        if (i == DIMM_NOTCH) continue
        drawRect(ink, Offset(left + pitch * (i + 0.2f), top + board + height * 0.08f), Size(pitch * 0.6f, height * 0.28f))
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun CoreBars(levels: List<Float>, modifier: Modifier) {
    val ink = LocalContentColor.current
    Canvas(modifier) { drawCoreBars(levels, ink, CoreBarGap.toPx(), CoreBarMaxWidth.toPx()) }
}

fun DrawScope.drawCoreBars(levels: List<Float>, ink: Color, maxGapPx: Float, maxWidthPx: Float) {
    val bars = peaks(levels, MAX_CORE_BARS)
    val gap = minOf(maxGapPx, size.width / bars.size * CORE_GAP_SHARE)
    val width = minOf(maxWidthPx, (size.width - gap * (bars.size - 1)) / bars.size)
    val corner = CornerRadius(width / 3)
    bars.forEachIndexed { i, level ->
        val x = i * (width + gap)
        drawRoundRect(ink.copy(alpha = TRACK_ALPHA), Offset(x, 0f), Size(width, size.height), corner)
        val height = size.height * level.coerceIn(0f, 1f)
        if (height > 0f) drawRoundRect(ink, Offset(x, size.height - height), Size(width, height), corner)
    }
}

private fun peaks(levels: List<Float>, most: Int): List<Float> {
    if (levels.size <= most) return levels
    val group = (levels.size + most - 1) / most
    return levels.chunked(group) { it.max() }
}
