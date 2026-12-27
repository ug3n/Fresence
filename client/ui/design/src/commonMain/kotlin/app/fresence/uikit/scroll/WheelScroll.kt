package app.fresence.uikit.scroll

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.ScrollableState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.pager.PagerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isAltPressed
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.isCtrlPressed
import androidx.compose.ui.input.pointer.isShiftPressed
import androidx.compose.ui.input.pointer.pointerInput
import app.fresence.uikit.rememberFocusOnShow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.sign

/** Compose passes the platform's own unit in scrollDelta: notches on the desktop, CSS pixels in a browser. */
val PointerInputChange.wheelNotches: Offset get() = scrollDelta / WheelNotch

internal expect val WheelNotch: Float

/** The desktop app gets the horizontal wheel as shift + vertical wheel (HorizontalWheel.kt), which scrollable ignores. */
fun Modifier.horizontalWheel(state: ScrollableState): Modifier = wheelDeltas(state) { delta, _ -> state.dispatchRawDelta(delta * WHEEL_PIXELS) }

fun Modifier.horizontalScrollWithWheel(state: ScrollState): Modifier = horizontalScroll(state).horizontalWheel(state)

fun Modifier.horizontalWheel(pager: PagerState): Modifier {
    var notches = 0f
    return wheelDeltas(pager) { delta, _ ->
        notches = if (pager.isScrollInProgress) {
            0f
        } else if (notches * delta < 0) {
            delta
        } else {
            notches + delta
        }
        if (abs(notches) >= PAGE_NOTCHES) {
            val target = pager.currentPage + notches.sign.toInt()
            notches = 0f
            if (target in 0 until pager.pageCount) pager.animateScrollToPage(target)
        }
    }
}

fun Modifier.stepPerWheelGesture(key: Any, step: (Int) -> Unit): Modifier {
    var notches = 0f
    var stepped = false
    var lastAt = 0L
    return wheelDeltas(key, plainVerticalToo = true) { delta, at ->
        if (at - lastAt > WHEEL_GESTURE_GAP_MS || notches * delta < 0) {
            notches = 0f
            stepped = false
        }
        lastAt = at
        notches += delta
        if (!stepped && abs(notches) >= PAGE_NOTCHES) {
            stepped = true
            step(notches.sign.toInt())
        }
    }
}

/** Once a scroll has stepped, later ones stay with this latch until the mouse moves, whatever ends up under it. */
class WheelLatch(private val step: (Int) -> Unit) {
    private val wheel = WheelNotches()
    private var seenAt = Offset.Unspecified
    private var latchedAt = Offset.Unspecified

    internal fun takes(at: Offset): Boolean {
        seenAt = at
        return at == latchedAt
    }

    internal fun movedTo(at: Offset) {
        if (at != latchedAt) latchedAt = Offset.Unspecified
    }

    internal fun scrolled(delta: Float) {
        latchedAt = seenAt
        val notches = wheel.add(delta)
        repeat(abs(notches)) { step(notches.sign) }
    }
}

fun Modifier.stepPerWheelNotch(latch: WheelLatch): Modifier =
    wheelDeltas(latch, plainVerticalToo = true, leavesCtrl = true) { delta, _ -> latch.scrolled(delta) }

/** Goes on an ancestor of both the latch's own node and of everything that may slide under the mouse. */
fun Modifier.keepsWheelLatched(key: Any, latch: () -> WheelLatch?): Modifier = pointerInput(key) {
    awaitPointerEventScope {
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val held = latch() ?: continue
            val change = event.changes.firstOrNull() ?: continue
            when (event.type) {
                PointerEventType.Move, PointerEventType.Enter -> held.movedTo(change.position)
                PointerEventType.Scroll -> {
                    if (event.keyboardModifiers.isCtrlPressed || change.isConsumed || !held.takes(change.position)) continue
                    val delta = change.wheelNotches
                    held.scrolled(if (delta.x != 0f) delta.x else delta.y)
                    change.consume()
                }
            }
        }
    }
}

/** Arrows, Page Up/Down, Home and End scroll the column like a browser page instead of moving focus between buttons. */
@Composable
fun Modifier.keyScroll(state: ScrollState, shown: Boolean = true): Modifier {
    val scope = rememberCoroutineScope()
    return focusRequester(rememberFocusOnShow(shown)).onKeyEvent { event ->
        if (event.type != KeyEventType.KeyDown || event.isAltPressed || event.isCtrlPressed || event.isMetaPressed) return@onKeyEvent false
        val page = state.viewportSize * PAGE_SHARE
        val delta = when (event.key) {
            Key.DirectionUp -> -KEY_PIXELS
            Key.DirectionDown -> KEY_PIXELS
            Key.PageUp -> -page
            Key.PageDown -> page
            Key.MoveHome -> -state.value.toFloat()
            Key.MoveEnd -> (state.maxValue - state.value).toFloat()
            else -> return@onKeyEvent false
        }
        scope.launch { state.animateScrollBy(delta) }
        true
    }.focusable()
}

private fun Modifier.wheelDeltas(
    key: Any,
    plainVerticalToo: Boolean = false,
    leavesCtrl: Boolean = false,
    onDelta: suspend (delta: Float, uptimeMillis: Long) -> Unit,
): Modifier = pointerInput(key) {
    coroutineScope {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Main)
                if (event.type != PointerEventType.Scroll) continue
                val change = event.changes.firstOrNull() ?: continue
                if (change.isConsumed || (leavesCtrl && event.keyboardModifiers.isCtrlPressed)) continue
                val delta = change.wheelNotches
                val amount = if (delta.x != 0f) {
                    delta.x
                } else if (plainVerticalToo || event.keyboardModifiers.isShiftPressed) {
                    delta.y
                } else {
                    continue
                }
                change.consume()
                val at = change.uptimeMillis
                launch { onDelta(amount, at) }
            }
        }
    }
}

private const val WHEEL_PIXELS = 64f
private const val PAGE_NOTCHES = 1f
private const val WHEEL_GESTURE_GAP_MS = 200L
private const val KEY_PIXELS = 80f
private const val PAGE_SHARE = 0.9f
