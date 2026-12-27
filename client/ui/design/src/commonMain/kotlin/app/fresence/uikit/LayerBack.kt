@file:Suppress("ktlint:compose:compositionlocal-allowlist", "ktlint:compose:lambda-param-in-effect")

package app.fresence.uikit

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.input.pointer.util.VelocityTracker1D
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.navigationevent.NavigationEventInfo
import androidx.navigationevent.NavigationEventTransitionState
import androidx.navigationevent.compose.NavigationBackHandler
import androidx.navigationevent.compose.rememberNavigationEventState
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.rubber
import kotlinx.coroutines.flow.first
import kotlin.coroutines.coroutineContext

private const val BACK_THRESHOLD = 0.5f
private const val SCRUB_THRESHOLD = 0.0005f
private const val NANOS_PER_MILLI = 1_000_000L

internal class BackGrip(var anchor: Float?, val bound: Float, val takenSpeed: Float) {
    val tracker = VelocityTracker1D(isDataDifferential = false)
    var samples = 0
}

internal sealed interface BackPhase {
    sealed interface Heard : BackPhase

    sealed interface Loose : Heard

    data object Rest : Loose

    data object HandedBack : Loose

    data class Closing(val delivered: Boolean = false) : Loose

    data class Held(val grip: BackGrip) : Heard

    data class GivenUp(val under: Loose) : Heard

    data class Stopped(val under: Heard) : BackPhase
}

internal sealed interface BackEvent {
    sealed interface OfLayer : BackEvent

    data class Grab(val grip: BackGrip) : BackEvent

    data object Release : OfLayer

    data object HandBack : OfLayer

    data object FramePassed : OfLayer

    data object Close : OfLayer

    data object Arrive : OfLayer

    data object Reopen : OfLayer

    data object GiveUp : BackEvent

    data object GestureEnd : BackEvent

    data object Stop : BackEvent

    data object Start : BackEvent

    data object Detach : BackEvent
}

internal fun BackPhase.on(event: BackEvent): BackPhase = when (this) {
    is BackPhase.Heard -> if (event == BackEvent.Stop) BackPhase.Stopped(this) else heard(event)

    is BackPhase.Stopped -> when (event) {
        BackEvent.Start -> under

        BackEvent.Detach -> under.heard(event)

        is BackEvent.OfLayer, is BackEvent.Grab, BackEvent.GiveUp, BackEvent.GestureEnd, BackEvent.Stop ->
            BackPhase.Stopped(under.heard(event))
    }
}

private fun BackPhase.Heard.heard(event: BackEvent): BackPhase.Heard = when (this) {
    is BackPhase.Held -> when (event) {
        BackEvent.Release -> BackPhase.Rest
        BackEvent.Close -> BackPhase.Closing()
        is BackEvent.OfLayer, is BackEvent.Grab, BackEvent.GiveUp, BackEvent.GestureEnd, BackEvent.Stop, BackEvent.Start, BackEvent.Detach -> this
    }

    is BackPhase.GivenUp -> when (event) {
        is BackEvent.OfLayer -> BackPhase.GivenUp(under.after(event))
        BackEvent.GestureEnd, BackEvent.Detach -> under
        is BackEvent.Grab, BackEvent.GiveUp, BackEvent.Stop, BackEvent.Start -> this
    }

    is BackPhase.Loose -> when (event) {
        is BackEvent.OfLayer -> after(event)
        is BackEvent.Grab -> if (this is BackPhase.Closing) this else BackPhase.Held(event.grip)
        BackEvent.GiveUp -> BackPhase.GivenUp(this)
        BackEvent.GestureEnd, BackEvent.Stop, BackEvent.Start, BackEvent.Detach -> this
    }
}

private fun BackPhase.Loose.after(event: BackEvent.OfLayer): BackPhase.Loose = when (event) {
    BackEvent.Release -> this
    BackEvent.HandBack -> if (this == BackPhase.Rest) BackPhase.HandedBack else this
    BackEvent.FramePassed -> if (this == BackPhase.HandedBack) BackPhase.Rest else this
    BackEvent.Close -> this as? BackPhase.Closing ?: BackPhase.Closing()
    BackEvent.Arrive -> if (this is BackPhase.Closing) BackPhase.Closing(delivered = true) else this
    BackEvent.Reopen -> if (this is BackPhase.Closing) BackPhase.Rest else this
}

private val BackPhase.heardOrStopped: BackPhase.Heard
    get() = when (this) {
        is BackPhase.Heard -> this
        is BackPhase.Stopped -> under
    }

private val BackPhase.beneath: BackPhase get() = heardOrStopped.let { (it as? BackPhase.GivenUp)?.under ?: it }

@Stable
class LayerBack private constructor(private val source: Source?) {
    constructor() : this(null)

    private class Source(val value: () -> Float, val velocity: () -> Float, val take: () -> Unit, val pose: ((Float) -> Float)? = null)

    private val scrubbing = source?.pose != null
    private val rest = source?.pose?.invoke(0f) ?: 0f
    private val closingLowers = source?.pose?.let { it(1f) < rest } ?: false

    private val position = PagePosition(0f).apply { mounted = true }
    private val continuity = PagePosition(0f).apply { mounted = true }
    private val spec = Motion.page(if (scrubbing) SCRUB_THRESHOLD else BACK_THRESHOLD)
    private var phase by mutableStateOf<BackPhase>(BackPhase.Rest)
    val active: Boolean by derivedStateOf { phase.beneath is BackPhase.Held }
    val closing: Boolean by derivedStateOf { phase.beneath is BackPhase.Closing }
    internal val stopped: Boolean by derivedStateOf { phase is BackPhase.Stopped }

    val value: Float get() = position.value
    val moving: Boolean get() = position.moving || continuity.moving
    internal val givenUp: Boolean get() = phase.heardOrStopped is BackPhase.GivenUp
    internal val pendingClose: Boolean get() = !scrubbing && phase.beneath == BackPhase.Closing(delivered = false)

    internal fun target(progress: Float, travel: Float, canClose: Boolean, resistance: Float): Float {
        val distance = if (canClose) progress * travel else rubber(progress * travel, resistance)
        return source?.pose?.invoke(distance / travel.coerceAtLeast(1f)) ?: distance
    }

    internal fun frame(nanos: Long, scale: Float, target: Float?): Boolean {
        continuity.tick(nanos, scale)
        position.tick(nanos, scale)
        if (target == null) {
            on(BackEvent.FramePassed)
        } else {
            val grip = (phase.beneath as? BackPhase.Held)?.grip ?: take(target, nanos).also { continuity.tick(nanos, scale) }
            grip.anchor?.takeIf { it != target }?.let { anchoredAt ->
                grip.anchor = null
                continuity.snapTo(continuity.value + anchoredAt - target, continuity.velocity, continuity.drawnNanos)
                continuity.settle(0f, spec)
            }
            val at = target + continuity.value
            position.snapTo(if (closingLowers) at.coerceAtMost(grip.bound) else at.coerceAtLeast(grip.bound), nanos = nanos)
            grip.tracker.addDataPoint(nanos / NANOS_PER_MILLI, position.value)
            grip.samples++
        }
        val arrived = pendingClose && !moving
        if (arrived) on(BackEvent.Arrive)
        return arrived
    }

    fun close(travel: Float) {
        if (closing) return
        release()
        dropSpeedAgainst(travel)
        on(BackEvent.Close)
        position.settle(travel, spec)
    }

    internal fun on(event: BackEvent) {
        phase = phase.on(event)
    }

    private fun dropSpeedAgainst(target: Float) {
        if (position.velocity * (target - position.value) < 0f) position.snapTo(position.value, 0f, position.drawnNanos)
    }

    internal fun finish(commit: Boolean, travel: Float, handoff: (Float, Float) -> Unit) {
        if (closing) return
        if (!scrubbing) {
            if (source != null && !active && !moving) {
                position.snapTo(source.value(), source.velocity(), position.drawnNanos)
                source.take()
            }
            release()
            if (commit) {
                dropSpeedAgainst(travel)
                handoff(value, position.velocity)
                close(travel)
            } else {
                dropSpeedAgainst(0f)
                position.settle(0f, spec)
                handoff(value, position.velocity)
            }
        } else {
            if (!active) take(checkNotNull(source?.pose)(0f))
            release()
            continuity.snapTo(0f)
            on(if (commit) BackEvent.Close else BackEvent.HandBack)
            handoff(value, position.velocity)
        }
    }

    internal fun reopen() {
        if (!closing) return
        on(BackEvent.Reopen)
        continuity.snapTo(0f)
        position.snapTo(0f)
    }

    private fun take(target: Float, nanos: Long = position.drawnNanos): BackGrip {
        if (source != null && (scrubbing || !moving)) {
            val at = source.value()
            val speed = source.velocity()
            if (phase.beneath != BackPhase.HandedBack || at != position.value) position.snapTo(at, speed, nanos)
            source.take()
        }
        val grip = BackGrip(
            anchor = target.takeIf { it == rest },
            bound = if (closingLowers) maxOf(rest, position.value) else minOf(rest, position.value),
            takenSpeed = position.velocity,
        )
        continuity.snapTo(position.value - target, position.velocity, position.drawnNanos)
        continuity.settle(0f, spec)
        position.snapTo(position.value, nanos = position.drawnNanos)
        on(BackEvent.Grab(grip))
        return grip
    }

    private fun release() {
        val grip = (phase.beneath as? BackPhase.Held)?.grip
        val speed = when {
            grip == null -> position.velocity
            grip.samples > 1 -> grip.tracker.calculateVelocity()
            else -> grip.takenSpeed
        }
        position.snapTo(position.value, speed, position.drawnNanos)
        on(BackEvent.Release)
    }

    companion object {
        fun carry(value: () -> Float, velocity: () -> Float, take: () -> Unit): LayerBack = LayerBack(Source(value, velocity, take))

        fun scrub(value: () -> Float, velocity: () -> Float, take: () -> Unit, pose: (Float) -> Float): LayerBack =
            LayerBack(Source(value, velocity, take, pose))
    }
}

@Composable
fun LayerBackHandler(
    motion: LayerBack,
    open: Boolean,
    travel: () -> Float,
    action: FrameAction,
    canClose: () -> Boolean = { true },
    resistance: Dp = 48.dp,
    onCommit: (Float, Float) -> Unit = { _, _ -> },
    onCancel: (Float, Float) -> Unit = { _, _ -> },
    onRefuse: () -> Unit = {},
    closed: () -> Unit = {},
) {
    val back = rememberNavigationEventState(NavigationEventInfo.None)
    val enabled = layerTakesBack(open) && !motion.stopped && !motion.closing
    val enabledNow by rememberUpdatedState(enabled)
    val travelNow by rememberUpdatedState(travel)
    val canCloseNow by rememberUpdatedState(canClose)
    val commitNow by rememberUpdatedState(onCommit)
    val cancelNow by rememberUpdatedState(onCancel)
    val closedNow by rememberUpdatedState(closed)
    val cancel = { motion.finish(false, travelNow(), cancelNow) }
    val interrupt = {
        if (!motion.givenUp && !motion.closing && (motion.active || back.transitionState is NavigationEventTransitionState.InProgress)) {
            cancel()
            motion.on(BackEvent.GiveUp)
        }
    }
    DisposableEffect(motion) { onDispose { motion.on(BackEvent.Detach) } }
    LifecycleEventEffect(Lifecycle.Event.ON_START) { motion.on(BackEvent.Start) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        interrupt()
        motion.on(BackEvent.Stop)
    }
    // Disabling a navigationevent 1.1.1 handler leaves its gesture in progress.
    var previouslyOpen by remember(motion) { mutableStateOf(open) }
    SideEffect {
        if (open && !previouslyOpen) motion.reopen()
        previouslyOpen = open
        if (!enabled) interrupt()
    }
    NavigationBackHandler(
        back,
        isBackEnabled = enabled,
        onBackCancelled = { if (motion.givenUp) motion.on(BackEvent.GestureEnd) else cancel() },
        onBackCompleted = LocalPageBack.current.acting {
            if (motion.givenUp) {
                motion.on(BackEvent.GestureEnd)
            } else if (enabledNow) {
                if (canCloseNow()) {
                    motion.finish(true, travelNow(), commitNow)
                } else {
                    cancel()
                    onRefuse()
                }
            }
        },
    )
    val resistancePx = with(LocalDensity.current) { resistance.toPx() }
    MarkFrames(action) {
        motion.active || motion.moving || (enabledNow && !motion.givenUp && back.transitionState is NavigationEventTransitionState.InProgress)
    }
    LaunchedEffect(back, motion) {
        val gesture = {
            if (enabledNow && !motion.givenUp && !motion.closing) (back.transitionState as? NavigationEventTransitionState.InProgress)?.latestEvent else null
        }
        val running = { gesture() != null || motion.moving || motion.pendingClose }
        while (true) {
            snapshotFlow { running() }.first { it }
            while (running()) {
                val scale = coroutineContext[MotionDurationScale]?.scaleFactor ?: 1f
                val arrived = withFrameNanos { nanos ->
                    val target = gesture()?.let { motion.target(it.progress, travelNow(), canCloseNow(), resistancePx) }
                    motion.frame(nanos, scale, target)
                }
                if (arrived) closedNow()
            }
        }
    }
}
