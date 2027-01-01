package app.fresence.ui.factory

import app.fresence.model.scene.CustomTile
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileWishView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class OldTileAskedTest {
    private fun tile(wish: TileWishView?) = CustomTile("cups", "Cups", setup = null, versions = emptyList(), wish = wish, trouble = null)

    private fun failed(tile: String) = TileRun.Failed(tile, "Helper", outOfTime = false)

    private fun drawing(tile: String) = TileRun.Drawing(tile, "Helper", Instant.fromEpochSeconds(0))

    private val waiting = tile(TileWishView.Waiting("cups", Instant.fromEpochSeconds(0)))

    private fun CustomTile.asked(run: TileRun? = null, starting: Boolean = false, canStart: Boolean = true) = isAsked(run, starting, canStart)

    @Test
    fun aTileWhoseAskingFailedCanBeAskedAgain() {
        val working = tile(TileWishView.Working("cups"))

        assertEquals(false, tile(null).asked())
        assertEquals(true, working.asked())
        assertEquals(true, working.asked(failed("water")))
        assertEquals(false, working.asked(failed("cups")))
        assertEquals(false, tile(TileWishView.Failed("cups")).asked())
    }

    @Test
    fun aWaitingTileNobodyHoldsCanBeAskedAgain() {
        assertEquals(false, waiting.asked())
        assertEquals(false, waiting.asked(failed("water")))
        assertEquals(false, waiting.asked(drawing("water")))
        assertEquals(true, waiting.asked(drawing("cups")))
        assertEquals(true, waiting.asked(starting = true))
        assertEquals(true, waiting.asked(canStart = false))
    }
}
