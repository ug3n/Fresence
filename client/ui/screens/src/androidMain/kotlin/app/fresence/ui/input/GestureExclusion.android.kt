package app.fresence.ui.input

import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.toSize

@Suppress("ktlint:compose:modifier-composed-check")
actual fun Modifier.excludeSystemGestures(area: Density.(Size) -> Rect): Modifier = composed {
    val density = LocalDensity.current
    systemGestureExclusion { density.area(it.size.toSize()) }
}
