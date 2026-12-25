package app.fresence.uikit

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.onGloballyPositioned

@Suppress("ktlint:compose:modifier-composed-check")
fun Modifier.keepClearIn(areas: MutableMap<Any, Rect>): Modifier = composed {
    val owner = remember { Any() }
    DisposableEffect(areas, owner) { onDispose { areas.remove(owner) } }
    onGloballyPositioned {
        val bounds = it.boundsInWindow()
        if (bounds.isEmpty) {
            areas.remove(owner)
        } else if (areas[owner] != bounds) {
            areas[owner] = bounds
        }
    }
}
