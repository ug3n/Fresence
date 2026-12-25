package app.fresence.web

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.withFrameNanos
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import kotlinx.browser.document
import kotlinx.browser.window
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.w3c.dom.BeforeUnloadEvent
import org.w3c.dom.events.Event

private const val POP_STATE = "popstate"
private const val TRAP_STATE = "fresence_back"
private const val BEFORE_UNLOAD = "beforeunload"
private const val BROKEN_BAR_ID = "broken"

@Composable
internal fun LeaveWarning() {
    DisposableEffect(Unit) {
        val onBeforeUnload: (Event) -> Unit = { event ->
            if (!graphicsLost && document.getElementById(BROKEN_BAR_ID) == null) {
                event.preventDefault()
                event.unsafeCast<BeforeUnloadEvent>().returnValue = ""
            }
        }
        window.addEventListener(BEFORE_UNLOAD, onBeforeUnload)
        onDispose { window.removeEventListener(BEFORE_UNLOAD, onBeforeUnload) }
    }
}

@Composable
internal fun BrowserBack() {
    val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher ?: return
    val scope = rememberCoroutineScope()
    DisposableEffect(dispatcher) {
        val input = BrowserBackInput(scope)
        dispatcher.addInput(input)
        onDispose { dispatcher.removeInput(input) }
    }
}

/**
 * Holds one extra history entry while the app can go back itself, so the browser back gesture
 * closes the screen instead of leaving the demo. Chrome marks the current entry as skipped by
 * back when an entry is pushed without a user gesture, and back then jumps over the demo to the
 * landing. So the entry is pushed once, on a tap, and later the app steps onto it with forward()
 * and off it with back().
 */
private class BrowserBackInput(private val scope: CoroutineScope) : NavigationEventInput() {
    private var enabled = false
    private var trapped = false
    private var trapAhead = false
    private var stepping = false
    private var leaving = false
    private val onPopState: (Event) -> Unit = { popped() }

    override fun onAdded(dispatcher: NavigationEventDispatcher) = window.addEventListener(POP_STATE, onPopState)

    override fun onRemoved() = window.removeEventListener(POP_STATE, onPopState)

    override fun onHasEnabledHandlersChanged(hasEnabledHandlers: Boolean) {
        enabled = hasEnabledHandlers
        sync()
    }

    private fun popped() {
        stepping = false
        val wasTrapped = trapped
        trapped = (window.history.state as? JsString)?.toString() == TRAP_STATE
        if (trapped) return sync()
        trapAhead = true
        if (leaving) {
            leaving = false
            return sync()
        }
        if (!wasTrapped) return
        dispatchOnBackCompleted()
        scope.launch { syncAfterRecomposition() }
    }

    private suspend fun syncAfterRecomposition() {
        repeat(2) { withFrameNanos { } }
        sync()
    }

    private fun sync() {
        if (stepping) return
        if (enabled && !trapped) {
            if (trapAhead) {
                stepping = true
                window.history.forward()
            } else {
                window.history.pushState(TRAP_STATE.toJsString(), "")
                trapped = true
            }
        } else if (!enabled && trapped) {
            stepping = true
            leaving = true
            window.history.back()
        }
    }
}
