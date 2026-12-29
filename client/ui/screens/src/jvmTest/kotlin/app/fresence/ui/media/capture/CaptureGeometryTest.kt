package app.fresence.ui.media.capture

import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.width
import kotlin.math.abs
import kotlin.math.log2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val Finger = 48.dp
private val Slack = 0.01.dp
private val Zoom = 0.6f..5f

class CaptureGeometryTest {
    private fun of(width: Int, height: Int, top: Dp = 24.dp, bottom: Dp = 0.dp) = CaptureGeometry(DpSize(width.dp, height.dp), top, bottom, Zoom, lenses = 4)

    private val screens = buildList {
        for (width in 320..480 step 20) for (height in 640..1000 step 24) for (bar in listOf(0, 24, 48)) add(Triple(width, height, bar))
        for (width in 640..960 step 40) for (height in 360..480 step 24) add(Triple(width, height, 0))
        add(Triple(800, 1280, 24))
        add(Triple(1280, 800, 24))
    }

    private fun everyScreen(check: CaptureGeometry.(screen: DpSize) -> Unit) {
        for ((width, height, bar) in screens) {
            val screen = DpSize(width.dp, height.dp)
            try {
                of(width, height, bottom = bar.dp).check(screen)
            } catch (e: AssertionError) {
                throw AssertionError("$width x $height, bottom bar $bar: ${e.message}", e)
            }
        }
    }

    private fun assertNear(expected: DpRect, actual: DpRect, what: String) {
        val off = listOf(expected.left - actual.left, expected.top - actual.top, expected.right - actual.right, expected.bottom - actual.bottom)
        assertTrue(off.all { abs(it.value) <= 1f }, "$what: expected $expected, was $actual")
    }

    private fun at(x: Int, y: Int, width: Int, height: Int) = DpRect(x.dp, y.dp, (x + width).dp, (y + height).dp)

    private infix fun DpRect.overlaps(other: DpRect) =
        left + Slack < other.right && other.left + Slack < right && top + Slack < other.bottom && other.top + Slack < bottom

    private infix fun DpRect.within(outer: DpRect) =
        left >= outer.left - Slack && top >= outer.top - Slack && right <= outer.right + Slack && bottom <= outer.bottom + Slack

    @Test
    fun aUsualPhoneGetsThePickedLook() {
        val g = of(390, 844)
        assertNear(at(8, 100, 374, 728), g.card, "card")
        assertNear(at(20, 112, 350, 350), g.frame, "frame")
        assertNear(at(20, 470, 111, 109), g.sent, "sent")
        assertNear(at(20, 585, 111, 46), g.undo, "undo")
        assertNear(at(20, 639, 111, 57), g.flash, "flash")
        assertNear(at(139, 470, 112, 226), g.lensColumn, "lenses")
        assertNear(at(259, 470, 111, 226), g.mode, "mode")
        assertNear(at(20, 704, 111, 112), g.left, "left")
        assertNear(at(139, 704, 112, 112), g.shutter, "shutter")
        assertNear(at(259, 704, 111, 112), g.right, "right")
        assertNear(at(20, 470, 350, 109), g.strip, "strip")
        assertNear(at(125, 482, 85, 85), g.stripCell(1), "second in the strip")
        assertNear(at(199, 644, 171, 52), g.roomPill(3), "fourth room")
        assertNear(at(254, 587, 103, 97), g.gridCell(5), "last in the grid")
        assertEquals(57f, (g.lensCenter(0) - g.lensCenter(1)).value, 0.1f)
        assertEquals(64.dp, g.zoomDoubling)
    }

    @Test
    fun everythingStaysOnTheScreen() = everyScreen { screen ->
        assertTrue(card within DpRect(0.dp, 24.dp, screen.width, screen.height), "card $card")
        val tiles = listOf(frame, sent, undo, flash, lensColumn, mode, left, shutter, right, strip, roomsArea) + List(6, ::gridCell) + List(4, ::roomPill)
        tiles.forEach { assertTrue(it within card, "$it leaves the card $card") }
    }

    @Test
    fun tilesDoNotOverlap() = everyScreen {
        val resting = listOf(frame, sent, undo, flash, lensColumn, mode, left, shutter, right)
        val opened = listOf(frame, strip, left, shutter, right) + List(4, ::roomPill)
        val grid = listOf(frame, left, shutter, right) + List(6, ::gridCell)
        for (tiles in listOf(resting, opened, grid)) {
            tiles.forEachIndexed { i, one -> tiles.drop(i + 1).forEach { assertTrue(!(one overlaps it), "$one overlaps $it") } }
        }
    }

    @Test
    fun aFingerHitsEveryTile() = everyScreen {
        val touched = listOf(sent, undo, flash, lensColumn, mode, left, shutter, right, stripCell(0)) + List(4, ::roomPill) + List(6, ::gridCell)
        touched.forEach { assertTrue(it.width >= Finger - Slack && it.height >= Finger - Slack, "$it is under 48 dp") }
        assertTrue(lensCenter(0) - lensCenter(1) >= Finger - Slack, "lenses ${lensCenter(0) - lensCenter(1)} apart")
    }

    @Test
    fun theWholeZoomFitsUnderTheFrameAtFullStep() = everyScreen {
        val top = if (frame.right <= shutter.left) card.top else frame.bottom
        val travel = (shutter.top + shutter.bottom) / 2 - top
        val pull = ZoomSlop + zoomDoubling * log2(Zoom.endInclusive / Zoom.start)
        assertTrue(pull <= travel + Slack, "a pull of $pull has $travel")
        assertEquals(64.dp, zoomDoubling)
    }

    @Test
    fun theFrameIsSquareAndStaysAsLargeAsTheScreenAllows() {
        everyScreen { assertEquals(frame.width.value, frame.height.value, 0.01f) }
        assertEquals(350f, of(390, 844).frame.width.value, 0.1f)
        assertEquals(372f, of(412, 915).frame.width.value, 0.1f)
        assertTrue(of(360, 640).frame.width >= 256.dp, "frame ${of(360, 640).frame.width}")
    }

    @Test
    fun aLongZoomRangeShortensItsStepInsteadOfReachingTheFrame() {
        val g = CaptureGeometry(DpSize(360.dp, 640.dp), 24.dp, zoom = 0.5f..10f, lenses = 4)
        val pull = ZoomSlop + g.zoomDoubling * log2(20f)
        assertTrue(g.zoomDoubling < 64.dp)
        assertTrue(pull <= (g.shutter.top + g.shutter.bottom) / 2 - g.frame.bottom + Slack)
    }
}
