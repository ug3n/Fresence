package app.fresence.card.tile

import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import fresence.content.v1.TileShape
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class BadgeSpotTest {
    @Test
    fun roundedTileKeepsTheBadgeInTheTopEndCorner() {
        val spot = badgeSpot(180.dp, 180.dp, TileShape.TILE_SHAPE_ROUNDED)
        assertEquals(BadgeCorner.TOP_END, spot.corner)
        assertEquals(3.dp, spot.inset)
    }

    @Test
    fun theNewerFormBadgeOfARoundedTileSitsOnTheContentInset() {
        val size = DpSize(20.dp, 20.dp)
        val spot = contentBadgeSpot(336.dp, 70.dp, TileShape.TILE_SHAPE_ROUNDED, size)
        assertEquals(BadgeCorner.TOP_END, spot.corner)
        assertEquals(tileInset(336.dp, 70.dp, TileShape.TILE_SHAPE_ROUNDED), spot.inset)
    }

    @Test
    fun theNewerFormBadgeOfANarrowTileKeepsTheCornerInset() {
        val spot = contentBadgeSpot(70.dp, 70.dp, TileShape.TILE_SHAPE_ROUNDED, DpSize(20.dp, 20.dp))
        assertEquals(3.dp, spot.inset)
    }

    @Test
    fun shapedTilesPutTheBadgeInsideTheContentSquare() {
        for (shape in listOf(TileShape.TILE_SHAPE_COOKIE, TileShape.TILE_SHAPE_CLOVER, TileShape.TILE_SHAPE_CIRCLE)) {
            val spot = badgeSpot(180.dp, 180.dp, shape)
            assertTrue(spot.inset <= tileInset(180.dp, 180.dp, shape), "$shape")
        }
    }
}
