package app.fresence.uikit.pointer

import androidx.compose.ui.input.pointer.PointerIcon
import java.awt.GraphicsEnvironment
import java.awt.Point
import java.awt.Toolkit
import java.awt.image.BufferedImage

private const val BLANK_SIDE = 16

actual val HiddenPointer: PointerIcon by lazy {
    if (GraphicsEnvironment.isHeadless()) {
        PointerIcon.Default
    } else {
        val blank = BufferedImage(BLANK_SIDE, BLANK_SIDE, BufferedImage.TYPE_INT_ARGB)
        PointerIcon(Toolkit.getDefaultToolkit().createCustomCursor(blank, Point(0, 0), "hidden"))
    }
}
