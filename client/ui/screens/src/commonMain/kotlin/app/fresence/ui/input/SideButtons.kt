package app.fresence.ui.input

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerButtons
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isBackPressed
import androidx.compose.ui.input.pointer.isForwardPressed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner

private class SideButtonBack : NavigationEventInput() {
    fun back() = dispatchOnBackCompleted()
}

internal fun PointerButtons.sideStep(): Int? = when {
    isBackPressed -> -1
    isForwardPressed -> 1
    else -> null
}

@Composable
internal fun Modifier.onSideButtons(onStep: (Int) -> Unit): Modifier {
    val latest by rememberUpdatedState(onStep)
    return pointerInput(Unit) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                if (event.type != PointerEventType.Press || event.changes.any { it.isConsumed }) continue
                val step = event.buttons.sideStep() ?: continue
                latest(step)
                event.changes.forEach { it.consume() }
            }
        }
    }
}

@Composable
fun Modifier.backOnSideButton(): Modifier {
    val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
    val input = remember { SideButtonBack() }
    DisposableEffect(dispatcher) {
        dispatcher?.addInput(input)
        onDispose { dispatcher?.removeInput(input) }
    }
    return onSideButtons { if (it < 0) input.back() }
}
