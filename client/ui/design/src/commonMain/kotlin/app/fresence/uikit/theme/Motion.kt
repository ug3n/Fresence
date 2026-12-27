package app.fresence.uikit.theme

import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.AnimationVector3D
import androidx.compose.animation.core.AnimationVector4D
import androidx.compose.animation.core.DurationBasedAnimationSpec
import androidx.compose.animation.core.EaseInQuad
import androidx.compose.animation.core.EaseOutQuad
import androidx.compose.animation.core.FastOutLinearInEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.InfiniteRepeatableSpec
import androidx.compose.animation.core.KeyframesSpec
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.LinearOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.VectorizedFiniteAnimationSpec
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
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
private const val HELD_OUTLASTS_MS = 100
private const val EXCHANGE_OUT_MS = 90
private const val EXCHANGE_IN_MS = 210
private const val SLOW_EXCHANGE_OUT_MS = 300
private const val SLOW_EXCHANGE_IN_MS = 500

object Motion {
    const val RestFraction = 0.001f

    fun <T> page(visibilityThreshold: T? = null): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 1100f, visibilityThreshold = visibilityThreshold)

    fun route(visibilityThreshold: Float): SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 500f, visibilityThreshold = visibilityThreshold)

    val pageFade: FiniteAnimationSpec<Float> = tween(180, easing = LinearEasing)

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

    val galleryFlight: SpringSpec<Float> = spring(Spring.DampingRatioNoBouncy, Spring.StiffnessLow)

    val settle: SpringSpec<Float> = spring(dampingRatio = 0.9f, stiffness = 300f, visibilityThreshold = 0.001f)

    val arrivalSweep: FiniteAnimationSpec<Float> = tween(900, easing = FastOutSlowInEasing)

    val uploadFollow: FiniteAnimationSpec<Float> = tween(1_000, easing = LinearEasing)

    val arrivalLeave: FiniteAnimationSpec<Float> = tween(650, easing = FastOutSlowInEasing)

    val noticeRise: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 220f, visibilityThreshold = 0.001f)

    val appOpen: SpringSpec<Float> = spring(dampingRatio = 0.95f, stiffness = 300f, visibilityThreshold = 0.001f)

    val drawer: FiniteAnimationSpec<Dp> = spring(dampingRatio = 0.92f, stiffness = 380f, visibilityThreshold = Dp.VisibilityThreshold)

    const val DiscRampMs = 600
    const val DiscCoastMs = 1200

    val discSpinUp: FiniteAnimationSpec<Float> = tween(DiscRampMs, easing = EaseInQuad)

    val discSpinDown: FiniteAnimationSpec<Float> = tween(DiscCoastMs, easing = EaseOutQuad)

    val trackSlide: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 45f, visibilityThreshold = 0.0005f)

    val recordOn: FiniteAnimationSpec<Float> = tween(800, easing = FastOutSlowInEasing)

    val recordOff: FiniteAnimationSpec<Float> = tween(600, delayMillis = 400, easing = FastOutSlowInEasing)

    val armOn: FiniteAnimationSpec<Float> = tween(700, delayMillis = 600, easing = FastOutSlowInEasing)

    val armOff: FiniteAnimationSpec<Float> = tween(900, easing = FastOutSlowInEasing)

    val armLift: FiniteAnimationSpec<Float> = tween(250, easing = FastOutSlowInEasing)

    val armSetDown: FiniteAnimationSpec<Float> = tween(500, delayMillis = 500, easing = FastOutSlowInEasing)

    val armSeek: FiniteAnimationSpec<Float> = tween(700, delayMillis = 200, easing = FastOutSlowInEasing)

    val recordKick: SpringSpec<Float> = spring(dampingRatio = 1f, stiffness = 120f, visibilityThreshold = 0.5f)

    fun <T> vinylSwap(): FiniteAnimationSpec<T> = tween(VINYL_SWAP_MS, easing = FastOutSlowInEasing)

    val vinylSwapHeld: FiniteAnimationSpec<Float> = tween(VINYL_SWAP_MS + HELD_OUTLASTS_MS, easing = LinearEasing)

    val ripple: FiniteAnimationSpec<Float> = tween(700, easing = LinearOutSlowInEasing)

    val stateLayerIn: FiniteAnimationSpec<Float> = tween(90, easing = LinearOutSlowInEasing)

    val stateLayerOut: FiniteAnimationSpec<Float> = tween(150, easing = FastOutLinearInEasing)

    val pendingPulse: DurationBasedAnimationSpec<Float> = tween(900, easing = FastOutSlowInEasing)

    val swapOut: FiniteAnimationSpec<Float> = tween(90, easing = FastOutLinearInEasing)

    val swapIn: FiniteAnimationSpec<Float> = tween(150, delayMillis = 90, easing = LinearOutSlowInEasing)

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

    val dockRise: SpringSpec<Float> = spring(dampingRatio = 0.8f, stiffness = 200f, visibilityThreshold = 0.001f)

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

    val tapFill: FiniteAnimationSpec<Float> = spring(dampingRatio = 1f, stiffness = 450f, visibilityThreshold = 0.001f)

    val handoffFade: FiniteAnimationSpec<Float> = spring(dampingRatio = 1f, stiffness = 500f, visibilityThreshold = 0.001f)

    fun <T> arrive(visibilityThreshold: T? = null): SpringSpec<T> = spring(dampingRatio = 0.9f, stiffness = 500f, visibilityThreshold = visibilityThreshold)

    fun <T> flyOff(): SpringSpec<T> = spring(dampingRatio = 1f, stiffness = 220f)

    const val PokeOmega = 30f

    val pokeWobble: SpringSpec<Float> = spring(dampingRatio = 0.16f, stiffness = PokeOmega * PokeOmega, visibilityThreshold = 0.0005f)

    val pokeSqueeze: SpringSpec<Float> = spring(dampingRatio = 0.75f, stiffness = PokeOmega * PokeOmega, visibilityThreshold = 0.0005f)

    val pokeRelease: SpringSpec<Float> = spring(dampingRatio = 0.28f, stiffness = PokeOmega * PokeOmega, visibilityThreshold = 0.0005f)

    val rubberTaut: SpringSpec<Float> = spring(dampingRatio = 0.6f, stiffness = 420f, visibilityThreshold = 0.001f)

    val rubberBack: SpringSpec<Float> = spring(dampingRatio = 0.3f, stiffness = 600f, visibilityThreshold = 0.001f)

    val rubberShiver: InfiniteRepeatableSpec<Float> = infiniteRepeatable(tween(66, easing = LinearEasing))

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

private val SwapOutNanos = Motion.swapOut.vectorize(Float.VectorConverter).getDurationNanos(AnimationVector1D(1f), AnimationVector1D(0f), AnimationVector1D(0f))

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
        private fun wait(velocity: V) = if (velocity.still()) SwapOutNanos else 0L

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
