package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.colorspace.ColorSpaces
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.fresence.media.EdgeTrack
import app.fresence.uikit.theme.flexFamily
import fresence.content.v1.TileShape
import kotlinx.datetime.LocalTime
import kotlin.math.abs
import kotlin.math.sqrt

private const val FACE_DISK_ALPHA = 0.07f
internal const val FACE_HOURS = 12
private const val FACE_DOTS_RING = 0.8f
private const val FACE_DOT = 0.03f
private const val FACE_DOT_ALPHA = 0.22f
private const val FACE_DIGITS_SIZE = 0.62f
private const val FACE_DIGITS_ALPHA = 0.16f
private const val FACE_DIGITS_LIFT = 0.4f
private const val FACE_DIGITS_WIDTH = 100f
private const val FACE_DIGITS_WEIGHT = 650
private const val FACE_DIGITS_ROUND = 100f
private const val FACE_VIEWER_TAIL = 0.12f
private const val FACE_VIEWER_HAND = 0.74f
private const val FACE_VIEWER_STROKE = 0.025f
private const val FACE_MINUTE_HAND = 0.66f
private const val FACE_MINUTE_STROKE = 0.07f
private const val FACE_MINUTE_ALPHA = 0.6f
private const val FACE_HOUR_HAND = 0.46f
private const val FACE_HOUR_STROKE = 0.13f
private const val FACE_HOUR_ALPHA = 0.9f
private const val FACE_PIVOT = 0.06f
internal const val FACE_SHARE = 0.86f
private const val SWEEP_HOUR_LENGTH = 0.62f
private const val SWEEP_HOUR_WIDTH = 0.26f
private const val SWEEP_HOUR_ALPHA = 0.2f
private const val SWEEP_MINUTE_LENGTH = 1.1f
private const val SWEEP_MINUTE_WIDTH = 0.15f
private const val SWEEP_PIVOT = 0.04f
private const val SWEEP_HAND_CONTRAST = 0.06f
private const val SWEEP_WIDE_WIDTH = 0.5f
private const val SWEEP_WIDE_HEIGHT = 0.26f
private const val SWEEP_TALL_WIDTH = 0.28f
private const val SWEEP_TALL_HEIGHT = 0.56f
private val SWEEP_SPOT_SCALES = listOf(1f, 0.85f, 0.7f)
private val SweepPad = 10.dp
private val SweepClearance = 4.dp
private val FaceTickInset = 9.dp

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun FaceDial(moment: Moment?, modifier: Modifier = Modifier, accent: Color = MaterialTheme.colorScheme.primary) {
    val ink = LocalContentColor.current
    Box(modifier.slot("dial"), Alignment.Center) {
        Box(
            Modifier
                .aspectRatio(1f, matchHeightConstraintsFirst = true)
                .clip(MaterialShapes.Cookie12Sided.toShape())
                .background(ink.copy(alpha = FACE_DISK_ALPHA))
                .faceDrawing(ink, accent, moment, shape = null),
        )
    }
}

@Composable
internal fun TileFaceDial(moment: Moment?, accent: Color = MaterialTheme.colorScheme.primary) {
    val ink = LocalContentColor.current
    Box(Modifier.fillMaxSize().slot("dial").faceDrawing(ink, accent, moment, LocalTileShape.current))
}

@Composable
private fun Modifier.faceDrawing(ink: Color, accent: Color, moment: Moment?, shape: TileShape?): Modifier {
    val measurer = tileTextMeasurer()
    val digits = flexFamily(FACE_DIGITS_WIDTH, FACE_DIGITS_WEIGHT, FACE_DIGITS_ROUND)
    return drawWithCache {
        val radius = size.minDimension / 2 * if (shape == null) 1f else FACE_SHARE
        val style = TextStyle(
            fontFamily = digits,
            fontSize = (radius * FACE_DIGITS_SIZE).toSp(),
            color = ink.copy(alpha = FACE_DIGITS_ALPHA),
            fontFeatureSettings = "tnum",
        )
        val hours = moment?.let { measurer.measure(it.hours, style) }
        val minutes = moment?.let { measurer.measure(it.minutes, style) }
        val track = shape?.let { EdgeTrack.inside(it.outline().createOutline(size, layoutDirection, this), size, FaceTickInset.toPx()) }
        val ticks = List(FACE_HOURS) {
            val turn = handTip(it.toFloat() / FACE_HOURS, radius * FACE_DOTS_RING)
            track?.toward(turn) ?: (size.center + turn)
        }
        onDrawBehind { drawFace(ink, accent, moment, radius, ticks, hours, minutes) }
    }
}

private fun DrawScope.drawFace(
    ink: Color,
    accent: Color,
    moment: Moment?,
    radius: Float,
    ticks: List<Offset>,
    hours: TextLayoutResult?,
    minutes: TextLayoutResult?,
) {
    ticks.forEach { drawCircle(ink.copy(alpha = FACE_DOT_ALPHA), radius * FACE_DOT, it) }
    if (moment == null || hours == null || minutes == null) return
    val lift = hours.size.height * FACE_DIGITS_LIFT
    drawText(hours, topLeft = Offset(center.x - hours.size.width / 2f, center.y - lift - hours.size.height / 2f))
    drawText(minutes, topLeft = Offset(center.x - minutes.size.width / 2f, center.y + lift - minutes.size.height / 2f))
    if (moment.gapMinutes != 0) {
        val viewer = ClockFace.hourTurns(moment.viewerTime)
        val tail = center - handTip(viewer, radius * FACE_VIEWER_TAIL)
        drawLine(accent, tail, center + handTip(viewer, radius * FACE_VIEWER_HAND), radius * FACE_VIEWER_STROKE, StrokeCap.Round)
    }
    val minuteTip = center + handTip(ClockFace.minuteTurns(moment.time), radius * FACE_MINUTE_HAND)
    val hourTip = center + handTip(ClockFace.hourTurns(moment.time), radius * FACE_HOUR_HAND)
    drawLine(ink.copy(alpha = FACE_MINUTE_ALPHA), center, minuteTip, radius * FACE_MINUTE_STROKE, StrokeCap.Round)
    drawLine(ink.copy(alpha = FACE_HOUR_ALPHA), center, hourTip, radius * FACE_HOUR_STROKE, StrokeCap.Round)
    drawCircle(ink.copy(alpha = FACE_HOUR_ALPHA), radius * FACE_PIVOT, center)
}

@Composable
internal fun FaceOnlyClock(moment: Moment, accent: Color) = TileFaceDial(moment, accent)

internal class SweepHand(val turns: Float, val length: Float, val width: Float)

internal fun sweepHands(time: LocalTime, side: Float) = listOf(
    SweepHand(ClockFace.hourTurns(time), side * SWEEP_HOUR_LENGTH, side * SWEEP_HOUR_WIDTH),
    SweepHand(ClockFace.minuteTurns(time), side * SWEEP_MINUTE_LENGTH, side * SWEEP_MINUTE_WIDTH),
)

internal fun sweepTimeSpot(time: LocalTime, size: Size, pad: Float, clearance: Float): Rect {
    val (w, h) = size
    val center = Offset(w / 2, h / 2)
    val hands = sweepHands(time, minOf(w, h))
    fun gap(spot: Rect) = hands.minOf { hand -> segmentToRect(center, center + handTip(hand.turns, hand.length), spot) - hand.width / 2 }
    val right = w - pad
    val bottom = h - pad
    val spots = SWEEP_SPOT_SCALES.flatMap { scale ->
        val wide = Size(w * SWEEP_WIDE_WIDTH * scale, h * SWEEP_WIDE_HEIGHT * scale)
        val tall = Size(w * SWEEP_TALL_WIDTH * scale, h * SWEEP_TALL_HEIGHT * scale)
        listOf(
            Rect(Offset(right - wide.width, pad), wide),
            Rect(Offset(right - wide.width, bottom - wide.height), wide),
            Rect(Offset(pad, bottom - wide.height), wide),
            Rect(Offset(pad, pad), wide),
        ) + listOf((h - tall.height) / 2, pad, bottom - tall.height).flatMap { top ->
            listOf(Rect(Offset(right - tall.width, top), tall), Rect(Offset(pad, top), tall))
        }
    }
    return spots.firstOrNull { gap(it) >= clearance } ?: spots.maxBy(::gap)
}

private fun pointToRect(point: Offset, rect: Rect): Float {
    val dx = maxOf(rect.left - point.x, 0f, point.x - rect.right)
    val dy = maxOf(rect.top - point.y, 0f, point.y - rect.bottom)
    return sqrt(dx * dx + dy * dy)
}

private fun pointToSegment(point: Offset, from: Offset, to: Offset): Float {
    val line = to - from
    val t = (((point - from).x * line.x + (point - from).y * line.y) / (line.x * line.x + line.y * line.y)).coerceIn(0f, 1f)
    return (point - (from + line * t)).getDistance()
}

private fun segmentToRect(from: Offset, to: Offset, rect: Rect): Float {
    val corners = listOf(rect.topLeft, rect.topRight, rect.bottomLeft, rect.bottomRight)
    val edges = listOf(rect.topLeft to rect.topRight, rect.topRight to rect.bottomRight, rect.bottomRight to rect.bottomLeft, rect.bottomLeft to rect.topLeft)
    if (rect.contains(from) || edges.any { (a, b) -> crosses(from, to, a, b) }) return 0f
    return minOf(pointToRect(from, rect), pointToRect(to, rect), corners.minOf { pointToSegment(it, from, to) })
}

private fun crosses(a: Offset, b: Offset, c: Offset, d: Offset): Boolean {
    fun side(p: Offset, q: Offset, r: Offset) = (q.x - p.x) * (r.y - p.y) - (q.y - p.y) * (r.x - p.x)
    return side(a, b, c) * side(a, b, d) < 0 && side(c, d, a) * side(c, d, b) < 0
}

@Composable
private fun sweepInks(fill: Color, night: Boolean): Pair<Color, Color> {
    val scheme = MaterialTheme.colorScheme
    val ink = LocalContentColor.current
    val faint = ink.copy(alpha = SWEEP_HOUR_ALPHA)
    if (night) {
        val inks = scheme.secondaryContainer to scheme.outline
        return if (fill == inks.first || fill == inks.second) faint to ink else inks
    }
    fun List<Color>.standingOutOf(under: List<Color>) = firstOrNull { ink -> under.all { lightnessGap(ink, it) >= SWEEP_HAND_CONTRAST } }
    val minute = listOf(scheme.tertiary, scheme.tertiaryContainer).standingOutOf(listOf(fill)) ?: ink
    val hour = listOf(scheme.primaryContainer, scheme.inversePrimary).standingOutOf(listOf(fill, minute)) ?: faint
    return hour to minute
}

private fun lightnessGap(from: Color, to: Color): Float = abs(from.convert(ColorSpaces.Oklab).red - to.convert(ColorSpaces.Oklab).red)

@Composable
internal fun BoxWithConstraintsScope.SweepClock(moment: Moment, fill: Color) {
    val (hour, minute) = sweepInks(fill, moment.night)
    val density = LocalDensity.current
    val spot = with(density) { sweepTimeSpot(moment.time, Size(maxWidth.toPx(), maxHeight.toPx()), SweepPad.toPx(), SweepClearance.toPx()) }
    Box(
        Modifier.fillMaxSize().slot("dial").drawBehind {
            val pivot = size.center
            sweepHands(moment.time, size.minDimension).zip(listOf(hour, minute)).forEach { (hand, color) ->
                drawLine(color, pivot, pivot + handTip(hand.turns, hand.length), hand.width, StrokeCap.Round)
            }
            drawCircle(fill, size.minDimension * SWEEP_PIVOT, pivot)
        },
    )
    val stacked = spot.height > spot.width
    with(density) {
        RuleText(
            "time",
            if (stacked) "${moment.hours}\n${moment.minutes}" else moment.text,
            Modifier.offset(spot.left.toDp(), spot.top.toDp()).size(spot.width.toDp(), spot.height.toDp()).wrapContentSize(),
            MaterialTheme.typography.headlineMedium.copy(fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
            textAlign = TextAlign.Center,
            unruledLines = if (stacked) 2 else 1,
        )
    }
}
