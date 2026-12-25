package app.fresence.ui.editor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private fun anchors(gridsHeight: Float = 600f) = SheetAnchors(1000f, gridsHeight, peekMin = 160f, collapsed = 48f)

class SheetAnchorsTest {
    @Test
    fun stopsAreOrderedAndInsideTheArea() {
        for (grids in listOf(100f, 600f, 950f, 2400f)) {
            val a = anchors(grids)
            assertTrue(a.collapsed <= a.open && a.open <= a.tall && a.tall < 1000f, "grids $grids: ${a.collapsed} ${a.open} ${a.tall}")
        }
    }

    @Test
    fun collapsedKeepsTheGridsAboveTheSheetWhileTheyFit() {
        assertEquals(400f, anchors(600f).collapsed)
        assertEquals(48f, anchors(980f).collapsed)
    }

    @Test
    fun openLeavesThePeekBelowTheGridsAndKeepsItsMinimum() {
        assertEquals(400f, anchors(600f).open)
        assertEquals(160f, anchors(950f).open)
    }

    @Test
    fun aReleaseSettlesToTheNearestStopByPositionAndSpeed() {
        val a = anchors(900f)
        assertEquals(SheetStop.Open, a.nearest(a.open + 5f))
        assertEquals(SheetStop.Open, a.released(a.open + 5f, velocity = -100f, speed = 500f))
        assertEquals(SheetStop.Tall, a.released(a.open + 5f, velocity = -2000f, speed = 500f))
        assertEquals(SheetStop.Collapsed, a.released(a.open - 5f, velocity = 2000f, speed = 500f))
    }

    @Test
    fun aFastReleaseAtTheEndStopStaysThere() {
        val a = anchors(900f)
        assertEquals(SheetStop.Tall, a.released(a.tall, velocity = -2000f, speed = 500f))
        assertEquals(SheetStop.Collapsed, a.released(a.collapsed, velocity = 2000f, speed = 500f))
    }

    @Test
    fun theDraggableAnchorsPlaceEveryStopAtMinusItsHeight() {
        val a = anchors(900f)
        val resting = listOf(SheetStop.Collapsed, SheetStop.Open, SheetStop.Tall)
        val draggable = a.draggable()
        resting.forEach { assertEquals(-a.height(it), draggable.positionOf(it)) }
        assertFalse(draggable.hasPositionFor(SheetStop.Carry), "a sheet that never carried has a carry stop")
        val carried = a.carrying(300f).draggable()
        (resting + SheetStop.Carry).forEach { assertEquals(-a.carrying(300f).height(it), carried.positionOf(it)) }
        assertEquals(-300f, carried.positionOf(SheetStop.Carry))
    }
}
