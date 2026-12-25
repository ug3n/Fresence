@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.runDesktopOnMainClock
import fresence.content.v1.Form
import fresence.content.v1.MediaTile
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import fresence.content.v1.Color as WireColor

@OptIn(ExperimentalTestApi::class)
class EditorCatalogReplaceTest : EditorCatalogScenes() {
    @Test
    fun aCatalogLookDroppedOnATileOfItsKindReplacesTheLookAndKeepsTheTileSettings() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_TALL_HEIGHT) {
        val face = clockTile(col = 1, row = 1, cols = 2, rows = 2, label = "Home").copy(forms = listOf(Form.FORM_FACE), color = WireColor.COLOR_TERTIARY)
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = listOf(face), commands = emptyList()) }
        mainClock.autoAdvance = false
        openGallery(agent)
        onNode(hasScrollToKeyAction()).performScrollToKey(GalleryGroup.TIME.name)
        mainClock.advanceTimeBy(HOVER_MS)
        dragOffer("Clock", to = grids().detail.cellCenter(col = 1, row = 1, cols = 2, rows = 2))
        settleAndSave()
        val tile = assertNotNull(agent.layout().detail.singleOrNull(), "the drop added a tile instead of replacing: ${agent.layout().detail}")
        assertEquals(listOf(Form.FORM_CLOCK), tile.forms, "the dropped look did not replace the look")
        assertEquals(Pair(1, 1), tile.gridPlace.col to tile.gridPlace.row, "the replaced tile moved")
        assertEquals("Home" to WireColor.COLOR_TERTIARY, tile.label to tile.color, "the replaced tile lost its settings")
    }

    @Test
    fun aWideCatalogLookHeldOverASmallerTileOfItsKindInTheCornerReplacesItInsteadOfAddingANewTile() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_TALL_HEIGHT) {
        val small = clockTile(label = "Home").copy(forms = listOf(Form.FORM_FACE))
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = listOf(small), commands = emptyList()) }
        mainClock.autoAdvance = false
        openGallery(agent)
        onNode(hasScrollToKeyAction()).performScrollToKey(GalleryGroup.TIME.name)
        mainClock.advanceTimeBy(HOVER_MS)
        dragOffer("Clock", to = grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1))
        settleAndSave()
        val tile = assertNotNull(agent.layout().detail.singleOrNull(), "the drop added a tile instead of replacing: ${agent.layout().detail}")
        assertEquals(listOf(Form.FORM_CLOCK), tile.forms, "the dropped look did not replace the look")
        assertEquals("Home", tile.label, "the replaced tile lost its settings")
    }

    @Test
    fun theWidePlayerLookDroppedOnAOneCellVinylInTheTopRowReplacesTheVinyl() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_TALL_HEIGHT) {
        val vinyl = WireWidget(media = MediaTile(), forms = listOf(Form.FORM_VINYL)).at(col = 0, row = 0)
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = listOf(vinyl), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent, platform = DesktopSourcesPlatform)
        onRoot().performTouchInput { click(grids().row.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        onNode(hasScrollToKeyAction()).performScrollToKey(GalleryGroup.ACTIVITY.name)
        mainClock.advanceTimeBy(HOVER_MS)
        dragOffer("Music and video", to = grids().row.cellCenter(col = 0, row = 0, cols = 1, rows = 1))
        settleAndSave()
        val tile = assertNotNull(agent.layout().row.singleOrNull(), "the drop added a tile instead of replacing: ${agent.layout().row}")
        assertEquals(listOf(Form.FORM_PLAYER), tile.forms, "the dropped look did not replace the look")
    }
}
