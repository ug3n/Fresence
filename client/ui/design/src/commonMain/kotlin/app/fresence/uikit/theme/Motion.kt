package app.fresence.uikit.theme

import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.AnimationVector3D
import androidx.compose.animation.core.AnimationVector4D
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.DurationBasedAnimationSpec
import androidx.compose.animation.core.EaseInQuad
import androidx.compose.animation.core.EaseOutQuad
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.KeyframesSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorizedFiniteAnimationSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.material3.MotionScheme
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

private const val VINYL_SWAP_MS = 900
private const val SWAP_OUT_MS = 90
private const val PAGE_FADE_MS = 180
private const val EXCHANGE_OUT_MS = 90
private const val EXCHANGE_IN_MS = 210
private const val SLOW_EXCHANGE_OUT_MS = 300
private const val SLOW_EXCHANGE_IN_MS = 500

object Motion {
    const val RestFraction = 0.001f

    fun <T> page(visibilityThreshold: T? = null): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 1100f, visibilityThreshold = visibilityThreshold)

    fun route(visibilityThreshold: Float): SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 500f, visibilityThreshold = visibilityThreshold)

    val pageFade: FiniteAnimationSpec<Float> = tween(PAGE_FADE_MS, easing = LinearEasing)
    val goneUnderPageFade: FiniteAnimationSpec<Float> = snap(delayMillis = PAGE_FADE_MS)

    val story: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 500f, visibilityThreshold = 0.003f)

    val refused: KeyframesSpec<Float> = keyframes {
        durationMillis = 360
        -8f at 60
        7f at 130
        -5f at 200
        3f at 270
        0f at 360
    }

    fun <T> panel(visibilityThreshold: T? = null): SpringSpec<T> = spring(stiffness = Spring.StiffnessMediumLow, visibilityThreshold = visibilityThreshold)

    fun <T> disclose(visibilityThreshold: T? = null): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 1000f, visibilityThreshold = visibilityThreshold)

    fun <T> flight(visibilityThreshold: T? = null): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 800f, visibilityThreshold = visibilityThreshold)

    fun <T> bouncyPart(): SpringSpec<T> = spring(Spring.DampingRatioMediumBouncy, Spring.StiffnessMedium)

    fun <T> pendulum(dampingRatio: Float, visibilityThreshold: T? = null): SpringSpec<T> = spring(dampingRatio, Spring.StiffnessLow, visibilityThreshold)

    val settle: SpringSpec<Float> = spring(dampingRatio = 0.9f, stiffness = 300f, visibilityThreshold = 0.001f)

    val arrivalSweep: FiniteAnimationSpec<Float> = tween(900, easing = FastOutSlowInEasing)

    private const val UPLOAD_FOLLOW_MS = 1_000
    val uploadFollow: FiniteAnimationSpec<Float> = tween(UPLOAD_FOLLOW_MS, easing = LinearEasing)

    const val UPLOAD_DRAINED_MS = 600L
    const val UPLOAD_FILL_MS = UPLOAD_FOLLOW_MS + 100L
    const val UPLOAD_CHECK_MS = 750L
    val ringSplit: FiniteAnimationSpec<Float> = tween(300, easing = FastOutSlowInEasing)

    val arrivalLeave: FiniteAnimationSpec<Float> = tween(650, easing = FastOutSlowInEasing)

    val noticeRise: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 220f, visibilityThreshold = 0.001f)

    val tileBirth: FiniteAnimationSpec<Float> = tween(350, easing = CubicBezierEasing(0.05f, 0.7f, 0.1f, 1f))
    val tileLanding: FiniteAnimationSpec<Float> = tween(750, easing = CubicBezierEasing(0.35f, 0f, 0.15f, 1f))

    val drawer: FiniteAnimationSpec<Dp> = spring(dampingRatio = 0.92f, stiffness = 380f, visibilityThreshold = Dp.VisibilityThreshold)

    const val DiscRampMs = 600
    const val DiscCoastMs = 1200

    val discSpinUp: FiniteAnimationSpec<Float> = tween(DiscRampMs, easing = EaseInQuad)

    val discSpinDown: FiniteAnimationSpec<Float> = tween(DiscCoastMs, easing = EaseOutQuad)

    val recordOn: FiniteAnimationSpec<Float> = tween(800, easing = FastOutSlowInEasing)

    val recordOff: FiniteAnimationSpec<Float> = tween(600, delayMillis = 400, easing = FastOutSlowInEasing)

    val armOn: FiniteAnimationSpec<Float> = tween(700, delayMillis = 600, easing = FastOutSlowInEasing)

    val armOff: FiniteAnimationSpec<Float> = tween(900, easing = FastOutSlowInEasing)

    val armLift: FiniteAnimationSpec<Float> = tween(250, easing = FastOutSlowInEasing)

    val armSetDown: FiniteAnimationSpec<Float> = tween(500, delayMillis = 500, easing = FastOutSlowInEasing)

    val armSeek: FiniteAnimationSpec<Float> = tween(700, delayMillis = 200, easing = FastOutSlowInEasing)

    val recordKick: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 120f, visibilityThreshold = 0.5f)

    fun <T> vinylSwap(): FiniteAnimationSpec<T> = tween(VINYL_SWAP_MS, easing = FastOutSlowInEasing)

    val ripple: FiniteAnimationSpec<Float> = tween(700, easing = LinearOutSlowInEasing)

    val stateLayerIn: FiniteAnimationSpec<Float> = tween(90, easing = LinearOutSlowInEasing)

    val stateLayerOut: FiniteAnimationSpec<Float> = tween(150, easing = FastOutLinearInEasing)

    val pendingPulse: DurationBasedAnimationSpec<Float> = tween(900, easing = FastOutSlowInEasing)

    val shutterTurn: DurationBasedAnimationSpec<Float> = tween(12_000, easing = LinearEasing)

    val markTurn: DurationBasedAnimationSpec<Float> = tween(3_600, easing = LinearEasing)

    val swapOut: FiniteAnimationSpec<Float> = tween(SWAP_OUT_MS, easing = FastOutLinearInEasing)

    val swapIn: FiniteAnimationSpec<Float> = tween(150, delayMillis = 90, easing = LinearOutSlowInEasing)

    val fadeThroughIn: FiniteAnimationSpec<Float> = tween(210, delayMillis = SWAP_OUT_MS, easing = LinearOutSlowInEasing)

    val swapRecolor: FiniteAnimationSpec<Color> = tween(60, delayMillis = 60, easing = LinearEasing)

    val deletedExit: FiniteAnimationSpec<Float> = tween(860, easing = LinearEasing)

    val afterDust: FiniteAnimationSpec<Float> = tween(500, delayMillis = 450, easing = FastOutSlowInEasing)

    fun <T> constantPace(millis: Int): FiniteAnimationSpec<T> = tween(millis, easing = LinearEasing)

    val swapInOverlap: FiniteAnimationSpec<Float> = tween(150, easing = LinearOutSlowInEasing)

    val swapInCross: FiniteAnimationSpec<Float> = tween(300, easing = FastOutSlowInEasing)

    const val LaunchRevealMs = 220

    val launchReveal: FiniteAnimationSpec<Float> = tween(LaunchRevealMs, easing = LinearOutSlowInEasing)

    val launchDrop: SpringSpec<Float> = spring(dampingRatio = 0.9f, stiffness = 420f, visibilityThreshold = 0.001f)

    val launchGather: FiniteAnimationSpec<Float> = tween(260, easing = FastOutSlowInEasing)

    fun launchWave(index: Int): FiniteAnimationSpec<Float> = tween(900, delayMillis = index * 110, easing = LinearOutSlowInEasing)

    val launchPicturesWait = 500.milliseconds

    fun <T> crossfade(): FiniteAnimationSpec<T> = tween(400, easing = FastOutSlowInEasing)

    fun <T> afterSwapOut(spec: FiniteAnimationSpec<T>): FiniteAnimationSpec<T> = AfterSwapOut(spec)

    val shrinkAfterSwapOut: FiniteAnimationSpec<IntSize> = afterSwapOut(panel(IntSize.VisibilityThreshold))

    val quickSlide: FiniteAnimationSpec<IntOffset> = spring(dampingRatio = 0.9f, stiffness = 700f, visibilityThreshold = IntOffset.VisibilityThreshold)

    const val ChangeHoldMs = 120L

    val tileFaceIn: FiniteAnimationSpec<Float> = tween(300, easing = LinearOutSlowInEasing)

    val tileMorphOut: FiniteAnimationSpec<Float> = tween(90, easing = FastOutLinearInEasing)

    val tileResize: FiniteAnimationSpec<IntSize> = panel(IntSize.VisibilityThreshold)

    fun exchangeOut(from: Float, slow: Boolean): FiniteAnimationSpec<Float> =
        tween(((if (slow) SLOW_EXCHANGE_OUT_MS else EXCHANGE_OUT_MS) * from).roundToInt(), easing = FastOutLinearInEasing)

    fun exchangeIn(slow: Boolean): FiniteAnimationSpec<Float> = tween(if (slow) SLOW_EXCHANGE_IN_MS else EXCHANGE_IN_MS, easing = LinearOutSlowInEasing)

    val tileStrip: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 45f, visibilityThreshold = RestFraction)

    private const val TileRowStaggerMillis = 40

    fun <T> tileRowIn(order: Int): FiniteAnimationSpec<T> = tween(210, delayMillis = order * TileRowStaggerMillis, easing = LinearOutSlowInEasing)

    fun <T> handoff(visibilityThreshold: T? = null): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 300f, visibilityThreshold = visibilityThreshold)

    val handoffFade: FiniteAnimationSpec<Float> = spring(dampingRatio = 1f, stiffness = 500f, visibilityThreshold = 0.001f)

    fun <T> arrive(visibilityThreshold: T? = null): SpringSpec<T> = spring(dampingRatio = 0.9f, stiffness = 500f, visibilityThreshold = visibilityThreshold)

    fun <T> flyOff(): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 220f)

    const val PokeOmega = 30f

    val pokeWobble: SpringSpec<Float> = spring(dampingRatio = 0.16f, stiffness = PokeOmega * PokeOmega, visibilityThreshold = 0.0005f)

    val pokeSqueeze: SpringSpec<Float> = spring(dampingRatio = 0.75f, stiffness = PokeOmega * PokeOmega, visibilityThreshold = 0.0005f)

    val pokeRelease: SpringSpec<Float> = spring(dampingRatio = 0.28f, stiffness = PokeOmega * PokeOmega, visibilityThreshold = 0.0005f)

    val peelSway: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 200f, visibilityThreshold = 0.1f)

    val peelArm: SpringSpec<Float> = spring(dampingRatio = 0.7f, stiffness = 400f, visibilityThreshold = 0.001f)

    fun <T> deskReturn(rest: T? = null): SpringSpec<T> = spring(dampingRatio = 0.95f, stiffness = 300f, visibilityThreshold = rest)

    val sceneShape: SpringSpec<Float> = spring(dampingRatio = 0.78f, stiffness = 130f)

    val sceneTone: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 90f)

    val tileArrive: SpringSpec<Float> = spring(dampingRatio = 0.9f, stiffness = 800f, visibilityThreshold = 0.001f)

    val valueFill: FiniteAnimationSpec<Float> = tween(700, easing = FastOutSlowInEasing)

    val rimFill: FiniteAnimationSpec<Float> = tween(600, easing = FastOutSlowInEasing)

    val paperTurn: FiniteAnimationSpec<Float> = tween(300, easing = FastOutSlowInEasing)

    val paperLand: FiniteAnimationSpec<Float> = tween(560, easing = FastOutSlowInEasing)

    val refuseShake: FiniteAnimationSpec<Float> = keyframes {
        durationMillis = 225
        1f at 45
        -0.75f at 90
        0.5f at 135
        -0.25f at 180
    }

    fun sheetScheme(base: MotionScheme): MotionScheme = SheetScheme(base)
}

private const val SWAP_OUT_NANOS = SWAP_OUT_MS * 1_000_000L

private class SheetScheme(private val base: MotionScheme) : MotionScheme by base {
    override fun <T> defaultSpatialSpec(): FiniteAnimationSpec<T> = Motion.page()
}

private fun AnimationVector.still() = when (this) {
    is AnimationVector1D -> value == 0f
    is AnimationVector2D -> v1 == 0f && v2 == 0f
    is AnimationVector3D -> v1 == 0f && v2 == 0f && v3 == 0f
    is AnimationVector4D -> v1 == 0f && v2 == 0f && v3 == 0f && v4 == 0f
}

fun <T> SpringSpec<*>.restingWithin(visibilityThreshold: T): SpringSpec<T> = spring(dampingRatio, stiffness, visibilityThreshold)

private class AfterSwapOut<T>(private val spec: FiniteAnimationSpec<T>) : FiniteAnimationSpec<T> {
    override fun <V : AnimationVector> vectorize(converter: TwoWayConverter<T, V>): VectorizedFiniteAnimationSpec<V> = Waiting(spec.vectorize(converter))

    private class Waiting<V : AnimationVector>(private val spec: VectorizedFiniteAnimationSpec<V>) : VectorizedFiniteAnimationSpec<V> {
        private fun wait(velocity: V) = if (velocity.still()) SWAP_OUT_NANOS else 0L

        override fun getValueFromNanos(playTimeNanos: Long, initialValue: V, targetValue: V, initialVelocity: V): V {
            val wait = wait(initialVelocity)
            return if (playTimeNanos < wait) initialValue else spec.getValueFromNanos(playTimeNanos - wait, initialValue, targetValue, initialVelocity)
        }

        override fun getVelocityFromNanos(playTimeNanos: Long, initialValue: V, targetValue: V, initialVelocity: V): V {
            val wait = wait(initialVelocity)
            return if (playTimeNanos < wait) initialVelocity else spec.getVelocityFromNanos(playTimeNanos - wait, initialValue, targetValue, initialVelocity)
        }

        override fun getDurationNanos(initialValue: V, targetValue: V, initialVelocity: V): Long =
            wait(initialVelocity) + spec.getDurationNanos(initialValue, targetValue, initialVelocity)
    }
}
