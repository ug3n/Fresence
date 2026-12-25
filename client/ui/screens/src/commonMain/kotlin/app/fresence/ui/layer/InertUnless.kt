package app.fresence.ui.layer

import androidx.compose.foundation.focusGroup
import androidx.compose.runtime.State
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput

internal fun Modifier.inertUnless(top: State<Boolean>): Modifier = this
    .clearSemanticsWhile { !top.value }
    .focusProperties { onEnter = { if (!top.value) cancelFocusChange() } }
    .focusGroup()
    .pointerInput(top) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (!top.value) event.changes.forEach { it.consume() }
            }
        }
    }
