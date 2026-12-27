package app.fresence.ui.app

import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.uikit.KeyboardInsets
import app.fresence.uikit.StoodHeight

internal class SlidingKeyboard(comesOnFocus: Boolean = true) {
    var height by mutableIntStateOf(0)
    var rest by mutableIntStateOf(0)
    val insets = KeyboardInsets(now = Bottom { height }, rest = Bottom { rest }, stood = StoodHeight(), comesOnFocus)

    fun stand(height: Int) {
        rest = height
        this.height = height
    }

    fun slideTo(rest: Int, frames: Int, frame: (Int) -> Unit) {
        val from = height
        this.rest = rest
        (1..frames).forEach {
            height = from + (rest - from) * it / frames
            frame(it)
        }
    }

    private class Bottom(private val height: () -> Int) : WindowInsets {
        override fun getLeft(density: Density, layoutDirection: LayoutDirection) = 0
        override fun getTop(density: Density) = 0
        override fun getRight(density: Density, layoutDirection: LayoutDirection) = 0
        override fun getBottom(density: Density) = height()
    }
}
