package app.fresence.desktop.flyout

import java.awt.Dimension
import java.awt.Point
import java.awt.Rectangle
import kotlin.test.Test
import kotlin.test.assertEquals

class FlyoutPlacementTest {
    private val size = Dimension(320, 200)
    private val belowTopBar = Rectangle(0, 45, 2560, 1395)

    @Test
    fun opensUnderTheIconOfATopBar() {
        assertEquals(Point(2130, 45), placeNear(Point(2290, 22), size, belowTopBar, margin = 12, barGap = 0))
    }

    @Test
    fun staysOnScreenForAnIconInTheCorner() {
        assertEquals(Point(2228, 45), placeNear(Point(2550, 22), size, belowTopBar, margin = 12, barGap = 0))
        assertEquals(Point(12, 45), placeNear(Point(5, 22), size, belowTopBar, margin = 12, barGap = 0))
    }

    @Test
    fun opensAboveABottomBar() {
        val aboveBottomBar = Rectangle(0, 0, 1920, 1032)
        assertEquals(Point(800, 832), placeNear(Point(960, 1060), size, aboveBottomBar, margin = 12, barGap = 0))
    }

    @Test
    fun keepsTheGapInTheTaskbarCorner() {
        val aboveTaskbar = Rectangle(0, 0, 1920, 1032)
        assertEquals(Point(1588, 820), placeNear(Point(1920, 1032), size, aboveTaskbar, margin = 12, barGap = 12))
    }
}
