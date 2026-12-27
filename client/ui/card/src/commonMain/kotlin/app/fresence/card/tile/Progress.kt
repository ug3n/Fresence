package app.fresence.card.tile

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.WavyProgressIndicatorDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.media.tickStep
import app.fresence.card.motion.ShownTimeEffect
import app.fresence.card.motion.rememberScreenPresence
import app.fresence.card.motion.withinAnimationLimit
import app.fresence.uikit.FrameCount
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.eachSlowFrame
import app.fresence.uikit.rememberFed
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.roundToLong
import kotlin.math.sin

const val TRACK_ALPHA = 0.22f
private const val FILL_ANIMATION_MS = 600
private const val TICK_FILL_ANIMATION_MS = 250
private const val TICK_SNAP_STEPS = 2f
private val BarStroke = 4.dp
private val BarWavelength = 24.dp
private val BarWaveSpeed = 10.dp
private val ClipWavelength = 48.dp
private const val CLIP_WAVE_DEPTH = 0.5f
private val ClipWaveHeight = 16.dp
private val ClipTrackStroke = 2.dp
private val ClipHandleGap = 6.dp
private val ClipHandleWidth = 4.dp

private const val RING_WAVELENGTH_FRACTION = 0.3f
private val MinRingWavelength = 1.dp
private const val RING_WAVE_DEPTH = 0.35f
private const val SHALLOW_WAVELENGTH_FRACTION = 0.4f
private const val MIN_RING_WAVES = 5
private const val WAVE_STEPS_MIN = 24
private const val WAVE_STEPS_PER_WAVE = 16
private const val WAVE_STEP_PX = 2f
private const val WAVE_REST = 0.001f
private const val MS_PER_SECOND = 1000
private const val NANOS_PER_MS = 1_000_000L

private val TickLeap = tween<Float>(TICK_FILL_ANIMATION_MS)

@Composable
fun animatedFill(fraction: Float): State<Float> = animateFloatAsState(fraction.coerceIn(0f, 1f), tween(FILL_ANIMATION_MS))

@Composable
fun animatedFill(
    fraction: () -> Float,
    tickStep: Float,
    follows: () -> Boolean = { false },
    holdMs: Long = 0L,
    leapSpec: FiniteAnimationSpec<Float> = TickLeap,
): State<Float> {
    val latest by rememberUpdatedState(fraction)
    val step by rememberUpdatedState(tickStep)
    val following by rememberUpdatedState(follows)
    val live = { latest().coerceIn(0f, 1f) }
    // A leap eases from where the fill was onto the live value, so a value that keeps moving is met instead of chased.
    val catchUp = remember { Animatable(1f) }
    var from by remember { mutableFloatStateOf(0f) }
    var frozen by remember { mutableStateOf<Float?>(null) }
    val fill = remember { derivedStateOf { frozen ?: lerp(from, live(), catchUp.value) } }
    ShownTimeEffect(catchUp) {
        var last = Snapshot.withoutReadObservation { live() }
        var holding: Job? = null
        suspend fun leap(to: Float) {
            from = frozen ?: lerp(from, last, catchUp.value)
            last = to
            catchUp.snapTo(0f)
            frozen = null
            launch { catchUp.animateTo(1f, leapSpec) }
        }
        fun settle(to: Float) {
            holding?.cancel()
            holding = null
            frozen = null
            last = to
        }
        snapshotFlow(live).collect { to ->
            when {
                following() -> {
                    settle(to)
                    catchUp.snapTo(1f)
                }
                to - last in 0f..step * TICK_SNAP_STEPS -> settle(to)
                holding != null -> Unit
                holdMs <= 0L -> leap(to)
                else -> {
                    frozen = fill.value
                    holding = launch {
                        awaitFrame(withFrameMillis { it } + holdMs)
                        holding = null
                        leap(live())
                    }
                }
            }
        }
    }
    return fill
}

private val FlatWave: (Float) -> Float = { 0f }

// Drawn by hand: the M3 wavy indicator snaps its phase to zero when its speed stops and drops the last of the wave in one frame.
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
@Suppress("ktlint:standard:max-line-length")
fun LinearMeter(
    fraction: () -> Float,
    wavy: Boolean,
    modifier: Modifier = Modifier,
    strokeWidth: Dp = BarStroke,
    color: Color = LocalContentColor.current,
    tickStep: Float = 0f,
) {
    val fill = animatedFill(fraction, tickStep, holdMs = Motion.ChangeHoldMs)
    val waves = withinAnimationLimit(wavy)
    val presence = rememberScreenPresence()
    val shaped by remember { derivedStateOf { WavyProgressIndicatorDefaults.indicatorAmplitude(fill.value) } }
    val depth = animateFloatAsState(if (waves) shaped else 0f, Motion.handoff(WAVE_REST))
    val moving = rememberFed(depth, presence) { depth.value > 0f && presence.visible }
    MarkFrames(FrameCount.ANIMATED_TILES, moving)
    val waveCycle = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(moving) {
        if (!moving) return@LaunchedEffect
        val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        val periodMs = (BarWavelength / BarWaveSpeed * MS_PER_SECOND * scale).roundToLong()
        eachSlowFrame(running = { periodMs > 0L }) { waveCycle.floatValue = (it / NANOS_PER_MS % periodMs) / periodMs.toFloat() }
    }
    Canvas(modifier.then(presence.tracker).size(WavyProgressIndicatorDefaults.LinearContainerWidth, WavyProgressIndicatorDefaults.LinearContainerHeight)) {
        val stroke = strokeWidth.toPx()
        drawLinearMeter(
            head = size.width * fill.value,
            gap = WavyProgressIndicatorDefaults.LinearIndicatorTrackGapSize.toPx(),
            peak = depth.value * (size.height - stroke) / 2,
            wavelength = BarWavelength.toPx(),
            phase = waveCycle.floatValue * BarWavelength.toPx(),
            color = color,
            stroke = stroke,
        )
    }
}

@Suppress("ktlint:standard:max-line-length")
internal fun DrawScope.drawLinearMeter(head: Float, gap: Float, peak: Float, wavelength: Float, phase: Float, color: Color, stroke: Float) {
    val mid = size.height / 2
    val cap = stroke / 2
    val fillEnd = visibleFillEnd(head, stroke)
    val trackFrom = trackStart(fillEnd, gap, stroke)
    if (trackFrom < size.width - cap) {
        drawLine(color.copy(alpha = TRACK_ALPHA), Offset(trackFrom, mid), Offset(size.width - cap, mid), stroke, StrokeCap.Round)
    }
    drawWave(cap, fillEnd - cap, mid, peak, wavelength, phase, color, stroke)
}

internal fun visibleFillEnd(head: Float, stroke: Float): Float = if (head > 0f) head.coerceAtLeast(stroke) else 0f

internal fun trackStart(fillEnd: Float, gap: Float, stroke: Float): Float = fillEnd + (fillEnd - stroke).coerceIn(0f, gap) + stroke / 2

private fun DrawScope.drawWave(from: Float, to: Float, mid: Float, peak: Float, wavelength: Float, phase: Float, color: Color, stroke: Float) {
    if (to < from) return
    fun waveY(x: Float) = mid - peak * sin(2 * PI.toFloat() * (x - phase) / wavelength)
    if (to == from) return drawCircle(color, stroke / 2, Offset(from, waveY(from)))
    val path = Path()
    var x = from
    while (true) {
        if (x == from) path.moveTo(x, waveY(x)) else path.lineTo(x, waveY(x))
        if (x >= to) break
        x = (x + WAVE_STEP_PX).coerceAtMost(to)
    }
    drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round, join = StrokeJoin.Round))
}

// Drawn by hand: the M3 wavy indicator flattens on an accelerating curve that holds the wave and drops it at the end.
@Composable
@Suppress("ktlint:standard:max-line-length")
fun ClipMeter(
    fraction: () -> Float,
    wavy: Boolean,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    tickStep: Float = 0f,
    follows: () -> Boolean = { false },
) {
    val fill = animatedFill(fraction, tickStep, follows)
    val waves = withinAnimationLimit(wavy)
    val depth = animateFloatAsState(if (waves) CLIP_WAVE_DEPTH else 0f, Motion.handoff(WAVE_REST))
    Canvas(modifier) {
        val mid = size.height / 2
        val stroke = BarStroke.toPx()
        val cap = stroke / 2
        val head = size.width * fill.value
        val gap = ClipHandleGap.toPx()
        val trackEnd = size.width - ClipTrackStroke.toPx()
        if (head + gap * 2 < trackEnd) {
            drawLine(color.copy(alpha = TRACK_ALPHA), Offset(head + gap * 2, mid), Offset(trackEnd, mid), ClipTrackStroke.toPx(), StrokeCap.Round)
            drawCircle(color, ClipTrackStroke.toPx(), Offset(trackEnd, mid))
        }
        val end = head - cap
        if (end > cap) drawWave(cap, end, mid, depth.value * (ClipWaveHeight.toPx() - stroke) / 2, ClipWavelength.toPx(), 0f, color, stroke)
        val x = (head + gap).coerceAtMost(size.width - ClipHandleWidth.toPx() / 2)
        drawLine(color, Offset(x, 0f), Offset(x, size.height), ClipHandleWidth.toPx(), StrokeCap.Round)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
@Suppress("ktlint:standard:max-line-length")
fun RingMeter(
    fraction: () -> Float,
    wavy: Boolean,
    diameter: Dp,
    strokeWidth: Dp,
    modifier: Modifier = Modifier,
    color: Color = LocalContentColor.current,
    tickStep: Float = 0f,
) {
    val fill = animatedFill(fraction, tickStep, holdMs = Motion.ChangeHoldMs)
    if (wavy) {
        ShallowWaveRing({ fill.value }, strokeWidth, modifier.size(diameter), color)
        return
    }
    val stroke = with(LocalDensity.current) { Stroke(strokeWidth.toPx(), cap = StrokeCap.Round) }
    CircularWavyProgressIndicator(
        progress = { fill.value },
        modifier = modifier.size(diameter),
        color = color,
        trackColor = color.copy(alpha = TRACK_ALPHA),
        stroke = stroke,
        trackStroke = stroke,
        amplitude = FlatWave,
        wavelength = (diameter * RING_WAVELENGTH_FRACTION).coerceAtLeast(MinRingWavelength),
        waveSpeed = 0.dp,
    )
}

private val Float.degrees: Float get() = this * 180f / PI.toFloat()

// CircularWavyProgressIndicator always carves the wave to a quarter of the radius, which swallows the value on a 1x1 tile.
@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
private fun ShallowWaveRing(fraction: () -> Float, strokeWidth: Dp, modifier: Modifier, color: Color) {
    Canvas(modifier) {
        val fill = fraction()
        val stroke = strokeWidth.toPx()
        val depth = stroke * RING_WAVE_DEPTH
        val r = size.minDimension / 2 - stroke / 2 - depth
        if (r <= 0f) return@Canvas
        val waves = max(MIN_RING_WAVES, (2 * PI * r / (size.minDimension * SHALLOW_WAVELENGTH_FRACTION)).roundToInt())
        val sweep = (2 * PI * fill).toFloat()
        val gap = if (fill in 0.001f..0.999f) (stroke * 2) / r else 0f
        val start = -PI.toFloat() / 2
        if (sweep < 2 * PI - gap * 2) {
            val trackFrom = (start + sweep + gap).degrees
            val trackSweep = (2 * PI.toFloat() - sweep - gap * 2).degrees
            drawArc(
                color.copy(alpha = TRACK_ALPHA),
                trackFrom,
                trackSweep,
                false,
                Offset(center.x - r, center.y - r),
                Size(r * 2, r * 2),
                style = Stroke(stroke, cap = StrokeCap.Round),
            )
        }
        if (sweep <= 0f) return@Canvas
        val steps = max(WAVE_STEPS_MIN, (waves * WAVE_STEPS_PER_WAVE * fill).roundToInt())
        val path = Path()
        for (i in 0..steps) {
            val a = start + sweep * i / steps
            val radius = r + depth * sin(waves * (a - start))
            val x = center.x + radius * cos(a)
            val y = center.y + radius * sin(a)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(stroke, cap = StrokeCap.Round))
    }
}
