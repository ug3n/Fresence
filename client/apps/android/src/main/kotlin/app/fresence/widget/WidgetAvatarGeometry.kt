package app.fresence.widget

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.unit.Dp
import kotlin.math.roundToInt

internal fun px(size: Dp, density: Float): Int = (size.value * density).roundToInt().coerceAtLeast(1)

internal fun avatarSourceRect(width: Int, height: Int): Rect {
    val side = minOf(width, height).toFloat()
    val left = (width - side) / 2f
    val top = (height - side) / 2f
    return Rect(left, top, left + side, top + side)
}
