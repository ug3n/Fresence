package app.fresence.card.tile

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val GAP = 8f
private const val STROKE = 4f
private const val BAR_PX = 200
private const val HEIGHT_PX = 12
private const val WAVELENGTH_PX = 24f
private const val FILLED_BELOW = 0.5f
private const val BLANK_ABOVE = 0.95f

class LinearMeterTrackTest {
    private val heads = (0..200).map { it * 0.1f }

    private fun row(head: Float): List<Float> {
        val image = ImageBitmap(BAR_PX, HEIGHT_PX)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(BAR_PX.toFloat(), HEIGHT_PX.toFloat())) {
            drawRect(Color.White)
            drawLinearMeter(head, GAP, peak = 0f, WAVELENGTH_PX, phase = 0f, Color.Black, STROKE)
        }
        val map = image.toPixelMap()
        return (0 until BAR_PX).map { map[it, HEIGHT_PX / 2].red }
    }

    @Test
    fun theTrackDoesNotJumpWhenTheBarLeavesOrReachesZero() {
        val empty = row(0f)
        val started = row(heads[1])
        empty.indices.filter { empty[it] < BLANK_ABOVE }.forEach {
            assertTrue(started[it] < BLANK_ABOVE, "px $it of the track turned blank as the bar left zero")
        }
        heads.drop(1).zipWithNext().forEach { (a, b) ->
            val move = trackStart(visibleFillEnd(b, STROKE), GAP, STROKE) - trackStart(visibleFillEnd(a, STROKE), GAP, STROKE)
            assertTrue(move in 0f..2 * (b - a) + 1e-4f, "track start moved $move px for a fill move of ${b - a} px at $a")
        }
        assertEquals(STROKE / 2, trackStart(visibleFillEnd(0f, STROKE), GAP, STROKE))
        assertEquals(50f + GAP + STROKE / 2, trackStart(visibleFillEnd(50f, STROKE), GAP, STROKE))
    }

    @Test
    fun aBarThatJustStartedShowsItsFillInsteadOfATrackCutShortOnTheLeft() {
        heads.drop(1).forEach { head ->
            val filled = row(head).takeWhile { it < FILLED_BELOW }.size
            assertTrue(filled >= STROKE.toInt() - 1, "only $filled px are filled at the left end of a bar $head px in")
        }
    }
}
