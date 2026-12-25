package app.fresence.ui.input

import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density

actual fun Modifier.excludeSystemGestures(area: Density.(Size) -> Rect): Modifier = this
