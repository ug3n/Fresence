package app.fresence.uikit.theme

import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TRAVEL = 400f
private const val STEP_NANOS = 1_000_000L
private const val HORIZON_MS = 2_000
private const val REST_BAND = 1f
private const val MAX_OVERSHOOT = 1f
private const val MAX_REST_MS = 600

private class Curve(val peak: Float, val restMs: Int)

private fun <T, V : AnimationVector> curve(spec: FiniteAnimationSpec<T>, converter: TwoWayConverter<T, V>, from: T, to: T, read: (T) -> Float): Curve {
    val vectorized = spec.vectorize(converter)
    val start = converter.convertToVector(from)
    val end = converter.convertToVector(to)
    val target = read(to)
    var peak = read(from)
    var restMs = 0
    for (ms in 0..HORIZON_MS) {
        val value = read(converter.convertFromVector(vectorized.getValueFromNanos(ms * STEP_NANOS, start, end, start)))
        if (value > peak) peak = value
        if (abs(value - target) > REST_BAND) restMs = ms + 1
    }
    return Curve(peak, restMs)
}

class MotionCurvesTest {
    private fun assertMovesWithoutBounce(name: String, curve: Curve) {
        assertTrue(curve.peak <= TRAVEL + MAX_OVERSHOOT, "$name overshoots to ${curve.peak} of $TRAVEL")
        assertTrue(curve.restMs <= MAX_REST_MS, "$name rests after ${curve.restMs} ms")
    }

    @Test
    fun pageMovesDoNotBounce() {
        assertMovesWithoutBounce("page", curve(Motion.page<Float>(), Float.VectorConverter, 0f, TRAVEL) { it })
        assertMovesWithoutBounce("panel", curve(Motion.panel<Float>(), Float.VectorConverter, 0f, TRAVEL) { it })
    }

    @Test
    fun aStoryReachesNinetyPercentNear170MillisecondsWithoutOvershoot() {
        val vectorized = Motion.story.vectorize(Float.VectorConverter)
        val start = AnimationVector1D(0f)
        val end = AnimationVector1D(1f)
        val at170 = vectorized.getValueFromNanos(170_000_000L, start, end, start).value
        assertTrue(at170 in 0.87f..0.92f, "story progress at 170 ms: $at170")
        assertMovesWithoutBounce("story", curve(Motion.story, Float.VectorConverter, 0f, TRAVEL) { it })
    }

    private fun lastStep(spec: FiniteAnimationSpec<Float>): Float {
        val vectorized = spec.vectorize(Float.VectorConverter)
        val start = AnimationVector1D(0f)
        val end = AnimationVector1D(1f)
        val duration = vectorized.getDurationNanos(start, end, start)
        return 1f - vectorized.getValueFromNanos(duration - STEP_NANOS, start, end, start).value
    }

    @Test
    fun aFractionMoveOnATokenDoesNotSnapAtRest() {
        assertTrue(lastStep(Motion.page(Motion.RestFraction)) <= Motion.RestFraction * 2, "page with RestFraction")
        assertTrue(lastStep(Motion.panel(Motion.RestFraction)) <= Motion.RestFraction * 2, "panel with RestFraction")
    }

    @Test
    fun aFractionMoveOnATokenWithNoThresholdSnapsItsLastPercent() {
        assertTrue(lastStep(Motion.page<Float>()) > Motion.RestFraction * 2, "page without a threshold")
        assertTrue(lastStep(Motion.panel<Float>()) > Motion.RestFraction * 2, "panel without a threshold")
    }

    @Test
    fun fullScreenSpringsKeepDampingNearCritical() {
        assertMovesWithoutBounce("settle", curve(Motion.settle, Float.VectorConverter, 0f, TRAVEL) { it })
        assertMovesWithoutBounce("drawer", curve(Motion.drawer, Dp.VectorConverter, Dp(0f), Dp(TRAVEL)) { it.value })
        assertMovesWithoutBounce(
            "quickSlide",
            curve(Motion.quickSlide, IntOffset.VectorConverter, IntOffset.Zero, IntOffset(TRAVEL.toInt(), 0)) { it.x.toFloat() },
        )
    }

    @Test
    fun aShrinkAfterTheSwapOutHoldsTheSizeForTheSwapOutThenRunsThePanel() {
        val converter = IntSize.VectorConverter
        val from = converter.convertToVector(IntSize(400, 300))
        val to = converter.convertToVector(IntSize(400, 100))
        val rest = converter.convertToVector(IntSize.Zero)
        val shrink = Motion.shrinkAfterSwapOut.vectorize(converter)
        val panel = Motion.panel(IntSize.VisibilityThreshold).vectorize(converter)
        val swapOutNanos = Motion.swapOut.vectorize(Float.VectorConverter).getDurationNanos(AnimationVector1D(1f), AnimationVector1D(0f), AnimationVector1D(0f))
        assertEquals(from, shrink.getValueFromNanos(swapOutNanos - 1, from, to, rest))
        assertEquals(panel.getValueFromNanos(5 * STEP_NANOS, from, to, rest), shrink.getValueFromNanos(swapOutNanos + 5 * STEP_NANOS, from, to, rest))
        assertEquals(swapOutNanos + panel.getDurationNanos(from, to, rest), shrink.getDurationNanos(from, to, rest))
    }

    @Test
    fun aShrinkThatStartsMovingDoesNotWaitAgain() {
        val converter = IntSize.VectorConverter
        val from = converter.convertToVector(IntSize(400, 300))
        val to = converter.convertToVector(IntSize(400, 100))
        val moving = AnimationVector2D(0f, -2000f)
        val shrink = Motion.shrinkAfterSwapOut.vectorize(converter)
        val panel = Motion.panel(IntSize.VisibilityThreshold).vectorize(converter)
        assertEquals(panel.getDurationNanos(from, to, moving), shrink.getDurationNanos(from, to, moving))
        assertEquals(panel.getValueFromNanos(5 * STEP_NANOS, from, to, moving), shrink.getValueFromNanos(5 * STEP_NANOS, from, to, moving))
    }

    @Test
    fun aPendulumSwingsSlowerThanABouncyPart() {
        fun firstPeakMs(spec: FiniteAnimationSpec<Float>): Int {
            val vectorized = spec.vectorize(Float.VectorConverter)
            val start = AnimationVector1D(0f)
            val end = AnimationVector1D(TRAVEL)
            var best = 0f
            var at = 0
            for (ms in 0..HORIZON_MS) {
                val value = vectorized.getValueFromNanos(ms * STEP_NANOS, start, end, start).value
                if (value > best) {
                    best = value
                    at = ms
                } else if (value < best - 1f) {
                    break
                }
            }
            return at
        }
        val swing = curve(Motion.pendulum<Float>(0.5f), Float.VectorConverter, 0f, TRAVEL) { it }
        assertTrue(swing.peak > TRAVEL + MAX_OVERSHOOT, "pendulum 0.5 does not swing past its place: ${swing.peak}")
        assertTrue(firstPeakMs(Motion.pendulum<Float>(0.5f)) > 2 * firstPeakMs(Motion.bouncyPart<Float>()))
    }

    @Test
    fun bouncyPartActuallyBounces() {
        val bounce = curve(Motion.bouncyPart<Float>(), Float.VectorConverter, 0f, TRAVEL) { it }
        assertTrue(bounce.peak > TRAVEL + MAX_OVERSHOOT, "bouncyPart no longer overshoots: ${bounce.peak}")
    }
}
