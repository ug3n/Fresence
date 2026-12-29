package app.fresence.desktop

import app.fresence.model.scene.TileLineLeft
import app.fresence.model.scene.TileRun
import app.fresence.ui.rooms.RunEnding
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class RunNewsTest {
    private val drawing = TileRun.Drawing("cups", "Helper", Instant.fromEpochSeconds(0))
    private val tile = TileRun.Made("cups", "Helper", card = false)
    private val failed = TileRun.Failed("cups", "Helper", outOfTime = false)

    private fun news(before: TileRun?, now: TileRun?, editorInFront: Boolean = false) = runNews(before, now, editorInFront)

    @Test
    fun aTileACardAndAFailureAreEachTold() {
        assertEquals(RunEnding.TILE_READY, news(drawing, tile))
        assertEquals(RunEnding.CARD_READY, news(drawing, TileRun.Made("c1", "Helper", card = true)))
        assertEquals(RunEnding.FAILED, news(drawing, failed))
    }

    @Test
    fun aTileWhoseLineNeverRanIsNotToldAsReady() {
        assertEquals(RunEnding.TILE_UNALLOWED, news(drawing, tile.copy(line = TileLineLeft.UNALLOWED)))
        assertEquals(RunEnding.TILE_BROKEN, news(drawing, tile.copy(line = TileLineLeft.BROKEN)))
        assertEquals(RunEnding.TILE_UNALLOWED, news(drawing, tile.copy(card = true, line = TileLineLeft.UNALLOWED)))
    }

    @Test
    fun nothingIsToldWhileTheEditorIsInFront() {
        assertNull(news(drawing, tile, editorInFront = true))
        assertNull(news(drawing, failed, editorInFront = true))
    }

    @Test
    fun aStoppedRunAndARunStillAtWorkTellNothing() {
        assertNull(news(drawing, null))
        assertNull(news(drawing, drawing.copy(looking = true)))
    }

    @Test
    fun theSameEndSeenTwiceIsToldOnce() {
        assertNull(news(tile, tile))
        assertNull(news(failed, failed))
    }

    @Test
    fun anEndThatIsThereWhenTheAppStartsIsNotTold() {
        assertNull(news(null, tile))
        assertNull(news(null, failed))
    }
}
