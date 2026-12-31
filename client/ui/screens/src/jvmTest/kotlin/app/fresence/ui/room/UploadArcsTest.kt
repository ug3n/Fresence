package app.fresence.ui.room

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertTrue

private const val CAP = 3.5f
private const val LARGEST_GROWTH = 0.4f

class UploadArcsTest {
    @Test
    fun theFrontNeverGoesBackWhenAShotJoinsAndTheRingSplitsAgain() {
        for (tenth in 0..10) {
            val total = tenth / 10f
            val front = RingFront()
            val tips = (20..40).map { front.at(total, ringArcs(it / 10f), CAP) }

            assertTrue(tips.zipWithNext().all { (a, b) -> b >= a }, "the front went back at $total: $tips")
        }
    }

    @Test
    fun theFrontSpendsNoTimeInAGap() {
        val arcs = ringArcs(3f)
        val front = RingFront()
        val tips = (0..100).map { front.at(it / 100f, arcs, CAP) }

        assertTrue(tips.zipWithNext().all { (a, b) -> b > a }, "the front stood: $tips")
    }

    @Test
    fun noDotPopsUpWhenTheLineStartsTheNextArc() {
        val front = RingFront()
        val inked = (300..370).map { ink(it / 1000f, front) }

        val growth = inked.zipWithNext { a, b -> b - a }.max()
        val dot = Math.PI.toFloat() * 4
        assertTrue(growth < dot * LARGEST_GROWTH, "$growth pixels of line appeared at once: $inked")
        assertTrue(inked.last() > inked.first() + dot, "the line never reached the next arc: $inked")
    }

    private fun ink(total: Float, front: RingFront): Int {
        val side = FabRingSize.value.roundToInt()
        val image = ImageBitmap(side, side)
        val size = Size(side.toFloat(), side.toFloat())
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), size) {
            uploadArcs(3f, total, front, Color.Red, Color.Transparent)
        }
        val pixels = image.toPixelMap()
        return (0 until side).sumOf { x -> (0 until side).count { y -> pixels[x, y].alpha > 0.5f } }
    }
}
