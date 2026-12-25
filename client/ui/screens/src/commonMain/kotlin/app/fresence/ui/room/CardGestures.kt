package app.fresence.ui.room

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.ModifierNodeElement
import kotlinx.coroutines.withTimeoutOrNull

internal fun Modifier.clickOnlyOnTap(): Modifier = pointerInput(Unit) {
    awaitEachGesture {
        val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
        val tapped = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) { awaitStillUp(down) }
        if (tapped == true || (tapped == false && takenByOthers(down))) return@awaitEachGesture
        // A swipe's release is swallowed on Main, after the card's content had it: this modifier must sit inside `clickable`.
        val pass = if (tapped == null) PointerEventPass.Initial else PointerEventPass.Main
        do {
            val change = awaitPointerEvent(pass).changes.firstOrNull { it.id == down.id } ?: return@awaitEachGesture
            if (!change.pressed) {
                change.consume()
            } else if (takenByOthers(down)) {
                return@awaitEachGesture
            }
        } while (change.pressed)
    }
}

private suspend fun AwaitPointerEventScope.takenByOthers(down: PointerInputChange): Boolean =
    awaitPointerEvent(PointerEventPass.Final).changes.any { it.id == down.id && it.isConsumed }

private suspend fun AwaitPointerEventScope.awaitStillUp(down: PointerInputChange): Boolean {
    while (true) {
        val change = awaitPointerEvent(PointerEventPass.Initial).changes.firstOrNull { it.id == down.id } ?: return true
        if (!change.pressed) return true
        if ((change.position - down.position).getDistance() > viewConfiguration.touchSlop) return false
    }
}

/**
 * A card's own move takes its chevron and bottom away from a still finger, and `clickable` takes such a release out of bounds as a
 * cancel. This clicks on a release no one consumed when the finger stayed within the touch slop of the card, so a tap still lands,
 * while a list scroll or a room pull that carries the card under the finger moves it past the slop and clicks nothing.
 */
internal fun Modifier.clickMovedAway(enabled: Boolean, onClick: () -> Unit): Modifier = if (enabled) this then ClickMovedAwayElement(onClick) else this

private data class ClickMovedAwayElement(val onClick: () -> Unit) : ModifierNodeElement<ClickMovedAwayNode>() {
    override fun create() = ClickMovedAwayNode(onClick)

    override fun update(node: ClickMovedAwayNode) {
        node.onClick = onClick
    }
}

private class ClickMovedAwayNode(var onClick: () -> Unit) : DelegatingNode() {
    init {
        delegate(
            SuspendingPointerInputModifierNode {
                awaitEachGesture {
                    val down = awaitFirstDown(pass = PointerEventPass.Initial)
                    awaitPointerEvent(PointerEventPass.Final)
                    var still = true
                    while (true) {
                        val change = awaitPointerEvent(PointerEventPass.Final).changes.firstOrNull { it.id == down.id } ?: break
                        val moved = (change.position - down.position).getDistance() > viewConfiguration.touchSlop
                        if (moved || (change.pressed && change.isConsumed)) still = false
                        if (!change.pressed) {
                            if (still && !change.isConsumed) {
                                change.consume()
                                onClick()
                            }
                            break
                        }
                    }
                }
            },
        )
    }
}
