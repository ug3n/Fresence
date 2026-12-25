package app.fresence.card.tile

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.card.resources.Res
import app.fresence.card.resources.tile_thousands_separator
import app.fresence.media.EdgeTrack
import app.fresence.protocol.SlotFallback
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Form
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.stringResource
import kotlin.math.min

const val STEPS_SYMBOL = "directions_run"
private const val THOUSAND_DIGITS = 3
private const val SECOND_LAP_SHARE = 0.4f
private const val MAX_LAPS = 2f
private const val LONG_COUNT_DIGITS = 6
private val CountMaxSize = 22.sp
private val GlyphSize = 12.dp
private val StepsRimInset = 3.dp
private val StepsRimStroke = 8.dp
private val StepsTrackGap = 4.dp
private const val STOP_DOT_SHARE = 0.3f
private val RoundedInset = 12.dp
private val ShapedInset = 15.dp
private val LobedInset = 20.dp
private val LongCountInset = 17.dp

internal fun stepsInset(shape: TileShape) = when (shape) {
    TileShape.TILE_SHAPE_ROUNDED -> RoundedInset
    TileShape.TILE_SHAPE_CLOVER, TileShape.TILE_SHAPE_COOKIE -> LobedInset
    else -> ShapedInset
}

private fun stepsCountInset(shape: TileShape, count: List<String>) =
    if (count.last().length >= LONG_COUNT_DIGITS) minOf(stepsInset(shape), LongCountInset) else stepsInset(shape)

@Composable
private fun stepsCount(value: MeasureReading?): List<String>? {
    val text = value?.text ?: return null
    val digits = value.count?.toString() ?: text.takeIf { it.all(Char::isDigit) } ?: return listOf(text)
    val separator = stringResource(Res.string.tile_thousands_separator)
    return listOf(digits.reversed().chunked(THOUSAND_DIGITS).map { it.reversed() }.reversed().joinToString(separator), digits).distinct()
}

private fun Modifier.stepsRim(shape: TileShape, progress: State<Float>, ink: FlatInk, fill: Color) = drawWithCache {
    val stroke = StepsRimStroke.toPx()
    val track = EdgeTrack.inside(shape.wholeOutline().createOutline(size, layoutDirection, this), size, StepsRimInset.toPx() + stroke / 2)
        ?: return@drawWithCache onDrawBehind {}
    val line = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val core = Stroke(stroke * SECOND_LAP_SHARE, cap = StrokeCap.Round, join = StrokeJoin.Round)
    val gap = (StepsTrackGap.toPx() + stroke) / track.length
    val lap = Path()
    val rest = Path()
    onDrawBehind {
        val laps = progress.value
        val head = min(laps, 1f)
        val restFrom = if (head > 0f) head + gap else gap
        val restTo = 1f - gap
        if (restTo > restFrom) {
            track.around((restFrom + restTo) / 2, (restTo - restFrom) * track.length, rest)
            drawPath(rest, ink.light, style = line)
        }
        if (head < 1f) drawCircle(ink.solid, stroke * STOP_DOT_SHARE, track.pointAt(0f))
        if (head > 0f) {
            track.travelled(head, lap)
            drawPath(lap, ink.solid, style = line)
        }
        if (laps > 1f) {
            track.travelled(laps - 1f, lap)
            drawPath(lap, fill, style = core)
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-not-used-at-root", "ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
internal fun StepsForm(widget: Widget, value: MeasureReading?, fill: Color) {
    val label = widget.label.takeIf { it.isNotEmpty() } ?: sourceName(STEPS_SOURCE)
    val shape = LocalTileShape.current
    val progress = animateFloatAsState((value?.fill ?: 0f).coerceIn(0f, MAX_LAPS), Motion.rimFill)
    val ink = flatInk()
    val count = stepsCount(value)
    val inset = stepsInset(shape)
    Box(Modifier.fillMaxSize().stepsRim(shape, progress, ink, fill)) {
        ValueRuleLayout(Form.FORM_RING, widget, value, Modifier.padding(horizontal = count?.let { stepsCountInset(shape, it) } ?: inset, vertical = inset)) {
            Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.CenterHorizontally) {
                Symbol(STEPS_SYMBOL, Modifier.slot("glyph"), size = GlyphSize, tint = muted())
                if (count == null) {
                    if (shows("missing")) {
                        RuleText(
                            "missing",
                            label,
                            style = MaterialTheme.typography.titleSmall,
                            color = muted(),
                            textAlign = TextAlign.Center,
                            fallbacks = mapOf(SlotFallback.SHORT to sourceName(STEPS_SOURCE)),
                            shrinkFirst = true,
                        )
                    }
                } else {
                    RuleText(
                        "value",
                        count.first(),
                        style = valueStyle().copy(fontSize = CountMaxSize),
                        textAlign = TextAlign.Center,
                        fallbacks = count.getOrNull(1)?.let { mapOf(SlotFallback.NUMBER to it) }.orEmpty(),
                        shrinkFirst = true,
                    )
                }
            }
        }
    }
}
