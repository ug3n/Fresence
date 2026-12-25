package app.fresence.ui.input

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

// Android honors at most this much excluded height per screen edge and drops the rest.
val SystemGestureExclusionLimit = 200.dp

expect fun Modifier.excludeSystemGestures(area: Density.(Size) -> Rect): Modifier

fun Modifier.excludeSystemGestures(margin: Dp): Modifier = this.excludeSystemGestures { size ->
    val px = margin.toPx()
    Rect(-px, -px, size.width + px, size.height + px)
}
