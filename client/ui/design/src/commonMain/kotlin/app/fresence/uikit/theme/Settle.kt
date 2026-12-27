package app.fresence.uikit.theme

import androidx.compose.animation.core.AnimationConstants
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.AnimationVector
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.AnimationVector2D
import androidx.compose.animation.core.SpringSpec
import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.TwoWayConverter
import androidx.compose.animation.core.VectorConverter
import androidx.compose.animation.core.animateTo
import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.frameTimeNanos
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sqrt

typealias SettleValue = Settle<Float, AnimationVector1D>
typealias SettleOffset = Settle<Offset, AnimationVector2D>

fun Settle(initial: Float, scope: CoroutineScope, spec: SpringSpec<Float>): SettleValue = Settle(initial, Float.VectorConverter, FloatAxes, scope, spec)

fun Settle(initial: Offset, scope: CoroutineScope, spec: SpringSpec<Offset>): SettleOffset = Settle(initial, Offset.VectorConverter, OffsetAxes, scope, spec)

internal class Axes<T>(val split: (T) -> FloatArray, val join: (FloatArray) -> T)

private val FloatAxes = Axes<Float>({ floatArrayOf(it) }, { it[0] })
private val OffsetAxes = Axes<Offset>({ floatArrayOf(it.x, it.y) }, { Offset(it[0], it[1]) })

enum class SettleEnd {
    Rest,
    Reached,
    Retargeted,
    Taken,
    Stopped,
    Gone,
    ;

    val arrived: Boolean get() = this == Rest || this == Reached
}

class SettleLead<T>(val frameNanos: Long, val from: T, val drawn: T)

private class Waiter<T>(val generation: Int, val until: ((T) -> Boolean)?) {
    val done = CompletableDeferred<SettleEnd>()
}

@Stable
class Settle<T, V : AnimationVector> internal constructor(
    initial: T,
    private val converter: TwoWayConverter<T, V>,
    private val axes: Axes<T>,
    private val scope: CoroutineScope,
    private val spec: SpringSpec<T>,
) {
    private var current by mutableStateOf(initial)
    private var speed = axes.join(FloatArray(axes.split(initial).size))
    private var aim by mutableStateOf(initial)
    private var job: Job? = null
    private var drawnNanos = AnimationConstants.UnspecifiedTime
    private var markFramesLeft = 0
    private val waiters = mutableListOf<Waiter<T>>()
    private var generation = 0
    private var interrupter = SettleEnd.Retargeted

    var running by mutableStateOf(false)
        private set

    val value: T get() = current
    val velocity: T get() = speed
    val target: T get() = aim

    var lead: SettleLead<T>? = null
        private set

    fun follow(value: T) {
        interrupter = SettleEnd.Taken
        halt(value)
        markDrawnFrames()
    }

    fun settle(
        target: T,
        velocity: T = speed,
        ahead: Long = 0L,
        frameNanos: Long? = if (ahead > 0L) frameTimeNanos() else null,
        spec: SpringSpec<T> = this.spec,
        composesFirst: Boolean = false,
    ) {
        start(target, velocity, ahead, frameNanos, spec, composesFirst)
    }

    suspend fun settleTo(target: T, velocity: T = speed, until: ((T) -> Boolean)? = null): SettleEnd {
        if (!start(target, velocity)) return SettleEnd.Rest
        return await(until)
    }

    suspend fun await(until: ((T) -> Boolean)? = null): SettleEnd {
        if (until?.invoke(current) == true) return SettleEnd.Reached
        if (!running) return SettleEnd.Rest
        val waiter = Waiter(generation, until)
        waiters += waiter
        try {
            return waiter.done.await()
        } finally {
            waiters -= waiter
        }
    }

    fun stop() {
        interrupter = SettleEnd.Stopped
        halt(current)
    }

    private fun halt(at: T) {
        job?.cancel()
        running = false
        lead = null
        current = at
        aim = at
        speed = axes.join(FloatArray(axes.split(at).size))
        drawnNanos = AnimationConstants.UnspecifiedTime
    }

    private fun markDrawnFrames() {
        val clock = scope.coroutineContext[MonotonicFrameClock] ?: return
        val marking = markFramesLeft > 0
        markFramesLeft = MARK_FRAMES
        if (marking) return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            while (markFramesLeft > 0) {
                clock.withFrameNanos { nanos ->
                    markFramesLeft--
                    if (!running) drawnNanos = nanos
                }
            }
            if (!running) drawnNanos = AnimationConstants.UnspecifiedTime
        }
    }

    private fun start(
        target: T,
        velocity: T,
        ahead: Long = 0L,
        frameNanos: Long? = null,
        spec: SpringSpec<T> = this.spec,
        composesFirst: Boolean = false,
    ): Boolean {
        val from = current
        if (!running && from == target) return false
        interrupter = SettleEnd.Retargeted
        job?.cancel()
        val mine = ++generation
        val launch = converter.convertToVector(absorbed(from, target, velocity, spec))
        val scale = scope.coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
        val atRest = drawnNanos == AnimationConstants.UnspecifiedTime
        val first = if (ahead > 0L && scale > 0f && atRest) TargetBasedAnimation(spec, converter, from, target, launch) else null
        val still = AnimationState(converter, from, launch, drawnNanos)
        aim = target
        running = true
        lead = null
        if (first != null) {
            step(first, ahead, scale)
            if (frameNanos != null) lead = SettleLead(frameNanos, from, current)
        }
        val move = scope.launch(start = CoroutineStart.UNDISPATCHED) {
            val moving = when {
                first != null -> steppedOn(first, scale) { nanos -> ahead + if (frameNanos != null) nanos - frameNanos else ahead }
                composesFirst && atRest -> afterComposing(TargetBasedAnimation(spec, converter, from, target, launch), scale)
                else -> still
            }
            moving.animateTo(target, spec, sequentialAnimation = true) {
                current = this.value
                speed = this.velocity
                drawnNanos = lastFrameTimeNanos
                reached(this.value)
                if (!isRunning) ended(mine, SettleEnd.Rest)
            }
            drawnNanos = AnimationConstants.UnspecifiedTime
        }
        move.invokeOnCompletion { cause -> ended(mine, endOf(cause)) }
        job = move
        return true
    }

    private fun endOf(cause: Throwable?): SettleEnd = when {
        cause == null -> SettleEnd.Rest
        scope.isActive -> interrupter
        else -> SettleEnd.Gone
    }

    private fun ended(mine: Int, end: SettleEnd) {
        if (mine == generation) {
            running = false
            lead = null
        }
        finish(mine, end)
    }

    private suspend fun afterComposing(animation: TargetBasedAnimation<T, V>, scale: Float): AnimationState<T, V> {
        var composed: Long? = null
        return steppedOn(animation, scale) { nanos ->
            val played = composed?.let { (nanos - it).coerceAtMost(LONGEST_FIRST_STEP_NANOS) }
            composed = nanos
            played
        }
    }

    private suspend fun steppedOn(animation: TargetBasedAnimation<T, V>, scale: Float, playedAt: (Long) -> Long?): AnimationState<T, V> {
        do {
            val stepped = withFrameNanos { nanos ->
                val played = playedAt(nanos)
                if (played != null) {
                    step(animation, played, scale)
                    drawnNanos = nanos
                }
                played != null
            }
        } while (!stepped)
        return AnimationState(converter, current, converter.convertToVector(speed), drawnNanos)
    }

    private fun step(animation: TargetBasedAnimation<T, V>, nanos: Long, scale: Float) {
        val played = if (scale > 0f) (nanos / scale).toLong() else animation.durationNanos
        current = animation.getValueFromNanos(played)
        speed = converter.convertFromVector(animation.getVelocityVectorFromNanos(played))
        reached(current)
    }

    private fun reached(now: T) {
        if (waiters.isEmpty()) return
        waiters.toList().forEach { if (it.until?.invoke(now) == true) it.done.complete(SettleEnd.Reached) }
    }

    private fun finish(generation: Int, end: SettleEnd) {
        waiters.toList().forEach { if (it.generation <= generation) it.done.complete(end) }
    }

    fun project(velocity: T, lookahead: Float = PROJECT_SECONDS): T {
        val v = axes.split(velocity)
        val now = axes.split(current)
        for (i in v.indices) v[i] = now[i] + v[i] * lookahead
        return axes.join(v)
    }

    private fun absorbed(from: T, target: T, velocity: T, spec: SpringSpec<T>): T {
        val v = axes.split(velocity)
        val ahead = axes.split(target)
        val behind = axes.split(from)
        for (i in v.indices) v[i] = spec.absorbed(ahead[i] - behind[i], v[i])
        return axes.join(v)
    }

    companion object {
        const val PROJECT_SECONDS = 0.12f
        const val FIRST_STEP_NANOS = 1_000_000_000L / 120
        private const val LONGEST_FIRST_STEP_NANOS = 1_000_000_000L / 60
        private const val MARK_FRAMES = 4
    }
}

// With damping 1 or more a spring passes its target only when it starts faster than sqrt(stiffness) times the distance left.
fun SpringSpec<*>.absorbed(left: Float, velocity: Float): Float {
    if (dampingRatio < 1f) return velocity
    val cap = sqrt(stiffness) * abs(left)
    val toward = if (left > 0f) velocity else -velocity
    if (toward <= cap) return velocity
    return if (left > 0f) cap else -cap
}

private const val RUBBER_STIFFNESS = 0.55f

fun rubber(distance: Float, dimension: Float, c: Float = RUBBER_STIFFNESS): Float {
    val x = abs(distance)
    val pulled = x * dimension * c / (dimension + c * x)
    return if (distance < 0f) -pulled else pulled
}

fun unrubber(pulled: Float, dimension: Float, c: Float = RUBBER_STIFFNESS): Float {
    val y = abs(pulled).coerceAtMost(dimension * UNRUBBER_LIMIT)
    val distance = y * dimension / (c * (dimension - y))
    return if (pulled < 0f) -distance else distance
}

private const val UNRUBBER_LIMIT = 0.99f

fun rubber(distance: Offset, dimension: Size, c: Float = RUBBER_STIFFNESS) =
    Offset(rubber(distance.x, dimension.width, c), rubber(distance.y, dimension.height, c))

class Armed(private val onChange: (Boolean) -> Unit) {
    var armed by mutableStateOf(false)
        private set

    fun track(pull: Float, threshold: Float) {
        val now = abs(pull) >= threshold
        if (now == armed) return
        armed = now
        onChange(now)
    }

    fun reset() {
        armed = false
    }
}

fun Armed(haptics: Haptics?) = Armed { haptics?.play(if (it) Haptic.SWIPE_ARMED else Haptic.SWIPE_DISARMED) }
