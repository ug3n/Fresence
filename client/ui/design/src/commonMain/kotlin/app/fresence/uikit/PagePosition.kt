package app.fresence.uikit

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.fresence.uikit.theme.absorbed

private const val NOT_STARTED = -1L

// A page position that moves synchronously: a gesture can take it over or hand it back between two frames.
@Stable
class PagePosition(initial: Float) {
    var value by mutableFloatStateOf(initial)
        private set
    var velocity = 0f
        private set
    private var target = initial
    private var animation by mutableStateOf<TargetBasedAnimation<Float, AnimationVector1D>?>(null)
    private var startNanos = NOT_STARTED

    // The frame that drew value; a move that goes on at speed starts from it, so its next frame is not a still one.
    var drawnNanos = NOT_STARTED
        private set

    // A pushed page is drawn where it starts in the frame that composes it; its clock starts in that frame, so the next one moves.
    var mounted = false

    val moving: Boolean get() = animation != null

    fun snapTo(at: Float, speed: Float = 0f, nanos: Long = drawnNanos) {
        value = at
        target = at
        velocity = speed
        animation = null
        drawnNanos = nanos
    }

    fun settle(to: Float, spec: FiniteAnimationSpec<Float>) {
        if (to == target && (moving || value == to)) return
        target = to
        if (spec is SpringSpec<*>) velocity = spec.absorbed(to - value, velocity)
        animation = if (value == to && velocity == 0f) null else TargetBasedAnimation(spec, Float.VectorConverter, value, to, AnimationVector1D(velocity))
        startNanos = if (velocity != 0f) drawnNanos else NOT_STARTED
    }

    fun holdBack(nanos: Long) {
        if (startNanos != NOT_STARTED) startNanos += nanos
    }

    fun tick(nanos: Long, scale: Float) {
        val running = animation ?: return
        if (startNanos == NOT_STARTED) startNanos = nanos
        if (!mounted) return
        val played = if (scale > 0f) ((nanos - startNanos) / scale.toDouble()).toLong() else Long.MAX_VALUE
        if (running.isFinishedFromNanos(played)) {
            snapTo(target, nanos = nanos)
        } else {
            value = running.getValueFromNanos(played)
            velocity = running.getVelocityVectorFromNanos(played).value
            drawnNanos = nanos
        }
    }
}
