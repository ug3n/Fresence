package app.fresence.uikit

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.awaitHorizontalTouchSlopOrCancellation
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.gestures.horizontalDrag
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.input.pointer.changedToDown
import androidx.compose.ui.input.pointer.changedToDownIgnoreConsumed
import androidx.compose.ui.input.pointer.changedToUp
import androidx.compose.ui.input.pointer.isSecondaryPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.input.pointer.util.VelocityTracker
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Velocity
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs

enum class GesturePhase { Idle, Charging, Holding, Dragging, Settling }

sealed interface GestureEvent {
    data object Down : GestureEvent
    data object Slop : GestureEvent
    data object Hold : GestureEvent
    data object Up : GestureEvent
    data object Cancel : GestureEvent
    data object SecondFinger : GestureEvent
    data object Settled : GestureEvent
}

enum class GestureEffect { None, Press, Catch, DragStart, Tapped, Held, Released, Cancelled }

data class GestureStep(val phase: GesturePhase, val effect: GestureEffect = GestureEffect.None)

/**
 * A pure edge table: every phase answers every event; a cancel, system or claimed by another, and a second finger on a touch that has not moved never end as a tap.
 * With [liftOnHold] the hold itself starts the drag and a travel past the slop before the hold ends the touch with no drag.
 */
fun GesturePhase.on(event: GestureEvent, liftOnHold: Boolean = false): GestureStep = when (this) {
    GesturePhase.Idle -> if (event == GestureEvent.Down) GestureStep(GesturePhase.Charging, GestureEffect.Press) else GestureStep(this)
    GesturePhase.Charging -> if (liftOnHold) lifting(event) else waiting(event)
    GesturePhase.Holding -> waiting(event)
    GesturePhase.Dragging -> dragging(event)
    GesturePhase.Settling -> settling(event)
}

private fun GesturePhase.lifting(event: GestureEvent): GestureStep = when (event) {
    GestureEvent.Hold -> GestureStep(GesturePhase.Dragging, GestureEffect.DragStart)
    GestureEvent.Slop -> GestureStep(GesturePhase.Idle, GestureEffect.Cancelled)
    else -> waiting(event)
}

private fun GesturePhase.waiting(event: GestureEvent): GestureStep = when (event) {
    GestureEvent.Slop -> GestureStep(GesturePhase.Dragging, GestureEffect.DragStart)
    GestureEvent.Hold -> if (this == GesturePhase.Charging) GestureStep(GesturePhase.Holding) else GestureStep(this)
    GestureEvent.Up -> GestureStep(GesturePhase.Idle, if (this == GesturePhase.Charging) GestureEffect.Tapped else GestureEffect.Held)
    GestureEvent.Cancel, GestureEvent.SecondFinger -> GestureStep(GesturePhase.Idle, GestureEffect.Cancelled)
    GestureEvent.Down, GestureEvent.Settled -> GestureStep(this)
}

private fun GesturePhase.dragging(event: GestureEvent): GestureStep = when (event) {
    GestureEvent.Up -> GestureStep(GesturePhase.Settling, GestureEffect.Released)
    GestureEvent.Cancel -> GestureStep(GesturePhase.Settling, GestureEffect.Cancelled)
    else -> GestureStep(this)
}

private fun GesturePhase.settling(event: GestureEvent): GestureStep = when (event) {
    GestureEvent.Down -> GestureStep(GesturePhase.Charging, GestureEffect.Catch)
    GestureEvent.Settled -> GestureStep(GesturePhase.Idle)
    else -> GestureStep(this)
}

/** Compose sends bring-into-view, the wheel and semantics scrolls as `UserInput` too: only a finger that drags makes one a drag. */
class FingerDrag {
    private val downs = mutableMapOf<PointerId, Float>()

    var dragged = false
        private set

    /** Takes every event of the Initial pass. A finger landing on content [moving] already drags it, with no slop to pass. */
    fun track(event: PointerEvent, slop: Float, moving: Boolean = false) {
        val fingers = event.changes.filter { it.pressed && it.type != PointerType.Mouse }
        if (fingers.none { it.previousPressed }) {
            downs.clear()
            dragged = moving && fingers.isNotEmpty()
        }
        fingers.forEach { if (abs(it.position.y - downs.getOrPut(it.id) { it.position.y }) >= slop) dragged = true }
    }
}

/** Stops what is left of a scroll no finger drags, before a Material sheet above takes it for a drag of its own. */
class FingerOnlyLeftover : NestedScrollConnection {
    private val finger = FingerDrag()

    val modifier = Modifier.pointerInput(this) {
        awaitPointerEventScope { while (true) finger.track(awaitPointerEvent(PointerEventPass.Initial), viewConfiguration.touchSlop) }
    }.nestedScroll(this)

    override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource) =
        if (source == NestedScrollSource.UserInput && !finger.dragged) available else Offset.Zero
}

enum class GestureAxis { Both, Horizontal }

private const val MouseSlopRatio = 0.125f / 18f

class GestureState {
    var phase = GesturePhase.Idle
        private set
    internal var record: ((GestureEvent, GesturePhase, GesturePhase) -> Unit)? = null

    internal fun apply(event: GestureEvent, liftOnHold: Boolean = false): GestureEffect {
        val old = phase
        val step = old.on(event, liftOnHold)
        phase = step.phase
        record?.invoke(event, old, step.phase)
        return step.effect
    }
}

class GestureTouch internal constructor(val pointer: PointerId, val down: Offset, private val tracker: VelocityTracker) {
    var position = down
        internal set
    var uptimeMillis = 0L
        internal set
    var step = Offset.Zero
        internal set
    var fingerTravel = Offset.Zero
        private set
    var dragging = false
        internal set
    var caught = false
        internal set

    val travel get() = position - down

    fun velocity(): Velocity = tracker.calculateVelocity()

    internal fun follow(change: PointerInputChange) {
        tracker.addPosition(change.uptimeMillis, change.position)
        position = change.position
        uptimeMillis = change.uptimeMillis
        step = change.positionChange()
        fingerTravel += step
    }
}

class GestureHandlers(
    val onPress: (GestureTouch) -> Unit = {},
    val onDragStart: (GestureTouch) -> Unit = {},
    val onDrag: (GestureTouch) -> Unit = {},
    val onTap: (GestureTouch) -> Unit = {},
    val onEnd: (GestureEffect, GestureTouch) -> Unit = { _, _ -> },
)

/**
 * The one place that tells a tap from a hold from a drag and sees a second finger and a cancel. A finger that stays within the touch slop and lifts is a
 * tap at any length of hold unless [holds] is set, then it is a hold after the long press timeout and no tap. Before a drag a second finger, a cancel or a
 * change another node consumed ends the touch with no tap; a system cancel mid-drag ends it as [GestureEffect.Cancelled], so the site always settles. [settling]
 * says whether the move after a release still runs, so a press during it is [GestureTouch.caught]. [liftOnHold] is asked at each press: when it says yes the
 * long press timeout starts the drag at once ([GestureHandlers.onDragStart]) and a travel past the slop before it ends the touch as
 * [GestureEffect.Cancelled] with no drag ([GestureTouch.dragging] stays false). [claims] reads the touch before its children and, once it drags, consumes every
 * change of it, the release included, so no child sees a click. [mouseSlop] shrinks the slop of a mouse to the one of `detectDragGestures`, so a mouse drags at
 * once. [GestureTouch.step] is the finger's move since the last call in the frame of the modifier, right when the node moves under the finger. [enabled] is asked at each press; a press it refuses is not seen at all.
 */
@Composable
fun Modifier.gestureOwner(
    key: Any?,
    handlers: GestureHandlers,
    axis: GestureAxis = GestureAxis.Both,
    holds: Boolean = false,
    requireUnconsumed: Boolean = true,
    claims: Boolean = false,
    mouseSlop: Boolean = false,
    enabled: () -> Boolean = { true },
    liftOnHold: (PointerType) -> Boolean = { false },
    settling: () -> Boolean = { false },
    state: GestureState = remember { GestureState() },
): Modifier {
    val latest by rememberUpdatedState(handlers)
    val latestSettling by rememberUpdatedState(settling)
    val latestEnabled by rememberUpdatedState(enabled)
    val latestLift by rememberUpdatedState(liftOnHold)
    return pointerInput(key, axis, holds, requireUnconsumed, claims, mouseSlop, state) {
        awaitEachGesture {
            val first = awaitFirstDown(requireUnconsumed = requireUnconsumed)
            if (!latestEnabled()) return@awaitEachGesture
            if (state.phase == GesturePhase.Settling && !latestSettling()) state.apply(GestureEvent.Settled)
            val lifts = latestLift(first.type)
            val tracker = VelocityTracker().apply { addPosition(first.uptimeMillis, first.position) }
            val touch = GestureTouch(first.id, first.position, tracker).apply { uptimeMillis = first.uptimeMillis }
            val touching = Touching(state, touch, { latest }, axis, lifts, claims, mouseSlop)
            touching.send(GestureEvent.Down)
            try {
                with(touching) { loop(first.id, first.uptimeMillis, holds || lifts) }
            } finally {
                if (!touching.ended()) touching.send(GestureEvent.Cancel)
            }
        }
    }
}

private class Touching(
    private val state: GestureState,
    private val touch: GestureTouch,
    private val handlers: () -> GestureHandlers,
    private val axis: GestureAxis,
    private val liftOnHold: Boolean,
    private val claims: Boolean,
    private val mouseSlop: Boolean,
) {
    fun ended() = state.phase == GesturePhase.Idle || state.phase == GesturePhase.Settling

    fun send(event: GestureEvent) {
        val effect = state.apply(event, liftOnHold)
        val on = handlers()
        when (effect) {
            GestureEffect.Press, GestureEffect.Catch -> {
                touch.caught = effect == GestureEffect.Catch
                on.onPress(touch)
            }
            GestureEffect.DragStart -> {
                touch.dragging = true
                touch.step = Offset.Zero
                on.onDragStart(touch)
            }
            GestureEffect.Tapped -> {
                on.onTap(touch)
                on.onEnd(effect, touch)
            }
            GestureEffect.Held, GestureEffect.Released, GestureEffect.Cancelled -> on.onEnd(effect, touch)
            GestureEffect.None -> Unit
        }
    }

    suspend fun AwaitPointerEventScope.loop(id: PointerId, downAt: Long, holds: Boolean) {
        var left = viewConfiguration.longPressTimeoutMillis
        val pass = if (claims) PointerEventPass.Initial else PointerEventPass.Main
        while (!ended()) {
            val event = if (holds && state.phase == GesturePhase.Charging) withTimeoutOrNull(left) { awaitPointerEvent(pass) } else awaitPointerEvent(pass)
            if (event == null) {
                send(GestureEvent.Hold)
                continue
            }
            if (event.changes.any { it.id != id && it.changedToDown() }) send(GestureEvent.SecondFinger)
            val change = event.changes.firstOrNull { it.id == id }
            if (change != null && !ended() && change.pressed) left = viewConfiguration.longPressTimeoutMillis - (change.uptimeMillis - downAt)
            follow(change)
        }
    }

    private fun AwaitPointerEventScope.follow(change: PointerInputChange?) {
        val cancelled = change?.cancelledUp == true
        if (claims && state.phase == GesturePhase.Dragging) change?.consume()
        when {
            change == null -> send(GestureEvent.Cancel)
            ended() -> Unit
            !change.pressed -> send(if (cancelled) GestureEvent.Cancel else GestureEvent.Up)
            !touch.dragging && change.isConsumed -> send(GestureEvent.Cancel)
            else -> move(change)
        }
    }

    private fun AwaitPointerEventScope.move(change: PointerInputChange) {
        touch.follow(change)
        val slop = if (mouseSlop && change.type == PointerType.Mouse) viewConfiguration.touchSlop * MouseSlopRatio else viewConfiguration.touchSlop
        val past = if (axis == GestureAxis.Horizontal) abs(touch.fingerTravel.x) > slop else touch.fingerTravel.getDistance() > slop
        if (!touch.dragging && past) send(GestureEvent.Slop)
        if (state.phase == GesturePhase.Dragging) {
            change.consume()
            handlers().onDrag(touch)
        }
    }
}

// Compose answers ACTION_CANCEL, sent when a system back swipe takes the touch, with an already consumed release.
val PointerInputChange.cancelledUp: Boolean get() = !pressed && isConsumed

private const val FINGERS_LAND_MS = 250L
private const val FINGERS_TAP_MS = 400L
private const val FINGERS_DRIFT = 2f

// Consuming on the initial pass is what cancels the stroke or drag the first finger has begun below.
fun Modifier.fingerTaps(key: Any?, enabled: Boolean, onTap: (fingers: Int) -> Unit): Modifier = pointerInput(key, enabled) {
    if (enabled) awaitEachGesture { awaitFingerTap()?.let(onTap) }
}

private suspend fun AwaitPointerEventScope.awaitFingerTap(): Int? {
    val first = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
    val landed = mutableMapOf(first.id to first.position)
    var lifted = false
    while (true) {
        val changes = awaitPointerEvent(PointerEventPass.Initial).changes
        val passed = changes.maxOf { it.uptimeMillis } - first.uptimeMillis
        val landing = changes.filter { it.changedToDownIgnoreConsumed() }
        val late = landing.isNotEmpty() && (lifted || passed > FINGERS_LAND_MS)
        if (late || changes.any { it.cancelledUp }) return null
        landing.forEach { landed[it.id] = it.position }
        lifted = lifted || changes.any { !it.pressed }
        if (landed.size > 1) {
            changes.forEach { it.consume() }
            val drifted = changes.any { (it.position - landed.getValue(it.id)).getDistance() > viewConfiguration.touchSlop * FINGERS_DRIFT }
            if (drifted || passed > FINGERS_TAP_MS) return null
        }
        if (changes.none { it.pressed }) return landed.size.takeIf { it > 1 }
    }
}

fun Modifier.blockTouches(enabled: Boolean = true, onPress: () -> Unit = {}): Modifier = pointerInput(enabled) {
    if (enabled) {
        awaitEachGesture {
            awaitFirstDown().consume()
            onPress()
        }
    }
}

suspend inline fun AwaitPointerEventScope.dragUntilUp(down: PointerInputChange, onMove: (PointerInputChange) -> Unit): Boolean {
    var cancelled = false
    while (true) {
        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
        cancelled = change.cancelledUp
        change.consume()
        if (!change.pressed) break
        onMove(change)
    }
    return cancelled
}

private val ClickKeys = setOf(Key.Enter, Key.NumPadEnter, Key.Spacebar, Key.DirectionCenter)

// A clicked control keeps the focus it took, so the text typed next would land nowhere.

/** Follows a finger from its horizontal slop until it leaves; a tap stays the child's. [onEnd] runs on a cancel too. */
fun Modifier.followsSideDrag(key: Any, onStart: () -> Unit, onMove: Density.(x: Float) -> Unit, onEnd: () -> Unit): Modifier = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        val drag = awaitHorizontalTouchSlopOrCancellation(down.id) { change, _ -> change.consume() } ?: return@awaitEachGesture
        // Not onDragCancel: a removed node cancels the coroutine itself.
        try {
            onStart()
            onMove(drag.position.x)
            horizontalDrag(drag.id) {
                onMove(it.position.x)
                it.consume()
            }
        } finally {
            onEnd()
        }
    }
}

@Composable
fun Modifier.returnsFocus(to: FocusRequester, active: () -> Boolean): Modifier {
    var keyClicks by remember { mutableIntStateOf(0) }
    val stillActive by rememberUpdatedState(active)
    LaunchedEffect(keyClicks) { if (keyClicks > 0 && stillActive()) to.requestFocus() }
    return pointerInput(to, active) {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
            val wasActive = active()
            do {
                val event = awaitPointerEvent(PointerEventPass.Final)
            } while (event.changes.any { it.pressed })
            if (wasActive && active()) to.requestFocus()
        }
    }.onPreviewKeyEvent { event ->
        // The control clicks on this same event, after the preview, so the request waits for the effect.
        if (event.type == KeyEventType.KeyUp && event.key in ClickKeys) keyClicks++
        false
    }
}

@Composable
fun Modifier.reportsUserActed(): Modifier {
    val acted = LocalPageBack.current.userActed
    return onPreviewKeyEvent {
        if (it.type == KeyEventType.KeyDown) acted()
        false
    }.pointerInput(acted) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (event.type == PointerEventType.Scroll || event.changes.any { it.changedToDownIgnoreConsumed() }) acted()
            }
        }
    }
}

// For a wait that is input timing, not motion: it keeps its length when the system turns animations off.
object UnscaledTime : MotionDurationScale {
    override val scaleFactor = 1f
}

fun Modifier.onPressAt(action: (Offset) -> Unit): Modifier = pointerInput(action) {
    awaitEachGesture { action(awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial).position) }
}

fun Modifier.onTap(key: Any, action: () -> Unit): Modifier = pointerInput(key) { detectTapGestures { action() } }

// [onTap] gets the point as a fraction of the node; [onLift] runs when the last finger of a touch leaves or the node goes away under it.
fun Modifier.tapAndPinch(key: Any, onTap: (Offset) -> Unit, onPinch: (Float) -> Unit, onLift: () -> Unit): Modifier =
    pointerInput(key) { detectTapGestures { onTap(Offset(it.x / size.width, it.y / size.height)) } }
        .pointerInput(key) { detectTransformGestures { _, _, zoom, _ -> onPinch(zoom) } }
        .pointerInput(key) {
            awaitEachGesture {
                awaitFirstDown(requireUnconsumed = false)
                try {
                    do {
                        val pressed = awaitPointerEvent().changes.any { it.pressed }
                    } while (pressed)
                } finally {
                    onLift()
                }
            }
        }

fun Modifier.closesOnTapOutside(key: Any, inside: (Offset) -> Boolean, close: () -> Unit): Modifier = pointerInput(key) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false)
        if (inside(down.position)) return@awaitEachGesture
        while (true) {
            val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            if (change.isConsumed || (change.position - down.position).getDistance() > viewConfiguration.touchSlop) return@awaitEachGesture
            if (change.changedToUp()) {
                if (!inside(change.position)) close()
                return@awaitEachGesture
            }
        }
    }
}

fun Modifier.onMouseHover(key: Any, moved: (position: Offset, inside: Boolean, uptimeMillis: Long) -> Unit): Modifier = onMouse(key) { change, inside ->
    if (!change.pressed) moved(change.position, inside, change.uptimeMillis)
}

fun Modifier.onMouse(key: Any, moved: (change: PointerInputChange, inside: Boolean) -> Unit): Modifier = pointerInput(key) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val inside = event.type != PointerEventType.Exit
            if (inside && event.type != PointerEventType.Move && event.type != PointerEventType.Enter) continue
            val change = event.changes.firstOrNull { it.type == PointerType.Mouse } ?: continue
            moved(change, inside)
        }
    }
}

fun Modifier.onSecondaryPress(action: () -> Unit): Modifier = pointerInput(action) {
    awaitPointerEventScope {
        while (true) {
            val press = awaitPointerEvent()
            if (press.type == PointerEventType.Press && press.buttons.isSecondaryPressed) action()
        }
    }
}
