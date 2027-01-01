package app.fresence.ui.factory

import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileWishView
import kotlin.test.Test
import kotlin.test.assertEquals

class OldTileAskedTest {
    private fun tile(wish: TileWishView?) = CustomTile("cups", "Cups", setup = null, versions = emptyList(), wish = wish, trouble = null)

    private fun failed(tile: String) = TileRun.Failed(tile, "Helper", outOfTime = false)

    @Test
    fun aTileWhoseAskingFailedCanBeAskedAgain() {
        val working = tile(TileWishView.Working("cups"))

        assertEquals(false, tile(null).isAsked(null))
        assertEquals(true, working.isAsked(null))
        assertEquals(true, working.isAsked(failed("water")))
        assertEquals(false, working.isAsked(failed("cups")))
        assertEquals(false, tile(TileWishView.Failed("cups")).isAsked(null))
    }
}
