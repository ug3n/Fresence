package app.fresence.card.tile

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.media.EdgeTrack
import fresence.content.v1.TileShape
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class StepsRimClearanceTest {
    private val side = 83f
    private val stroke = 8f
    private val trackInset = 3f + stroke / 2
    private val countRows = -7f..19f

    private fun clearHalfWidth(shape: TileShape): Float {
        val size = Size(side, side)
        val outline = shape.wholeOutline().createOutline(size, LayoutDirection.Ltr, Density(1f))
        val track = EdgeTrack.inside(outline, size, trackInset)!!
        val reach = (0 until 4000).map { track.pointAt(it / 4000f) }.filter { it.y - side / 2 in countRows }.minOf { abs(it.x - side / 2) }
        return reach - stroke / 2
    }

    @Test
    fun theStepsCountStaysClearOfTheRimInEveryShape() {
        listOf(TileShape.TILE_SHAPE_ROUNDED, TileShape.TILE_SHAPE_COOKIE, TileShape.TILE_SHAPE_CLOVER).forEach { shape ->
            val column = side / 2 - stepsInset(shape).value
            val clear = clearHalfWidth(shape)
            assertTrue(column <= clear, "$shape count column half width $column reaches into the rim, clear half width $clear")
        }
    }
}
