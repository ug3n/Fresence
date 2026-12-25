package app.fresence.card.tile

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.media.EdgeTrack
import fresence.content.v1.TileShape
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

class StepsRimHeartTest {
    private val density = Density(3f)
    private val side = 240f
    private val inset = 15f

    private fun outline(shape: TileShape): Outline = shape.wholeOutline().createOutline(Size(side, side), LayoutDirection.Ltr, density)

    private fun boundsOf(outline: Outline) = Path().apply { addOutline(outline) }.getBounds()

    private fun Path.addOutline(outline: Outline) {
        when (outline) {
            is Outline.Generic -> addPath(outline.path)
            is Outline.Rounded -> addRoundRect(outline.roundRect)
            is Outline.Rectangle -> addRect(outline.rect)
        }
    }

    @Test
    fun theHeartRimRunsAroundBothLobes() {
        val heart = outline(TileShape.TILE_SHAPE_HEART)
        val track = EdgeTrack.inside(heart, Size(side, side), inset)!!
        val whole = boundsOf(heart)
        val rim = track.path.getBounds()
        assertTrue(rim.width > whole.width - 3 * inset, "rim ${rim.width} wide inside a heart ${whole.width} wide")
        assertTrue(rim.left < whole.center.x - whole.width / 4 && rim.right > whole.center.x + whole.width / 4, "rim spans $rim, heart $whole")
    }

    @Test
    fun theHeartRimDoesNotCrossTheSeamGap() {
        val heart = outline(TileShape.TILE_SHAPE_HEART)
        val track = EdgeTrack.inside(heart, Size(side, side), inset)!!
        val centre = boundsOf(heart).center.x
        val stroke = 8f * density.density
        val gap = (4f * density.density + stroke) / track.length
        val drawn = Path()
        track.around(0.5f, (1f - 2 * gap) * track.length, drawn)
        val measure = PathMeasure().apply { setPath(drawn, false) }
        val seam = 3f * density.density
        val crossing = (0..400).map { measure.getPosition(measure.length * it / 400) }.filter { abs(it.x - centre) < seam && it.y < boundsOf(heart).center.y }
        assertTrue(crossing.isEmpty(), "drawn rim crosses the seam gap at $crossing")
    }
}
