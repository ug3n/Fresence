package app.fresence.card.cat

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.card.tile.RoundedTile
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals

private const val SIDE = 200
private const val DENSITY = 2f
private const val TILE = 128f
private const val WIDEST_HEAD_UP = 26f
private const val UNDER_THE_CHEEKS = 30f
private const val BELOW_THE_EDGE = 30
private const val STRAIGHT_EDGE = 16f
private const val DARK = 0.03f
private val BlackCat = CatInk(Color.Black, Color.Black, Color.Black, Color.Black)

class TileEdgeTest {
    private fun drawn(shape: Shape, edgeY: Float): PixelMap {
        val bitmap = ImageBitmap(SIDE, SIDE)
        val tile = Size(TILE, TILE)
        val seat = Offset(SIDE / 2f, edgeY)
        CanvasDrawScope().draw(Density(DENSITY), LayoutDirection.Ltr, Canvas(bitmap), Size(SIDE.toFloat(), SIDE.toFloat())) {
            val outline = shape.createOutline(tile, layoutDirection, this)
            drawRect(Color.White)
            translate(seat.x - TILE / 2, seat.y) { drawOutline(outline, Color.Black) }
            val pose = CatBody(Look(up = WIDEST_HEAD_UP)).pose()
            val behind = TileEdge(outline, tile, TILE / 2, PEEK_SCALE * DENSITY).behind()
            inCat(seat, PEEK_SCALE) { peekingCat(pose, BlackCat, behind) }
        }
        return bitmap.toPixelMap()
    }

    private fun PixelMap.gaps(edgeY: Float, within: Float): List<Int> {
        val reach = (within * PEEK_SCALE * DENSITY).roundToInt()
        return (SIDE / 2 - reach..SIDE / 2 + reach).filter { x ->
            val column = (0 until edgeY.toInt() + BELOW_THE_EDGE).map { y -> this[x, y].luminance() < DARK }
            column.dropWhile { !it }.any { !it }
        }
    }

    @Test
    fun noGapShowsBetweenTheCatAndTheCornersOfItsTile() = listOf(RoundedTile, CircleShape).forEach { shape ->
        assertEquals(emptyList(), drawn(shape, edgeY = 100f).gaps(edgeY = 100f, within = UNDER_THE_CHEEKS), "background under the cat on $shape")
    }

    @Test
    fun noPaleLineShowsWhereTheTileEndsBetweenPixels() =
        assertEquals(emptyList(), drawn(RoundedTile, edgeY = 100.5f).gaps(edgeY = 100.5f, within = STRAIGHT_EDGE), "background under the cat")
}
