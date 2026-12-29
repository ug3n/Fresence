package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import app.fresence.desktop.tileagent.DRAWS
import kotlin.test.Test

private val Canvas = hasTestTag("tile_canvas")
private val FoldCanvas = hasTestTag("tile_fold")
private val TileSign = hasTestTag("tile_sign")

class AskTileJourneyTest {
    @Test
    fun aTileBeingDrawnIsWaitedOnACanvasThatFoldsAndUnfoldsFromTheHeader() = journey("a wait for a tile", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        ann.servesAnAgent()
        ann.opensTheEditor()
        val secret = ann.asksTheAgentItStarts("cups of coffee today")
        val tile = ann.wishes().keys.single()
        ann.waitsOnTheCanvas()
        ann.foldsTheCanvas()
        ann.seesInTheAskField("is drawing")
        ann.leavesTheEditor()
        ann.opensTheSignOfTheTile("Drawing a tile")
        ann.waitsOnTheCanvas()
        ann.draws(secret, tile)
        ann.seesTheAgentLeave()
        ann.seesTheCanvasGo()
        ann.leavesTheEditor()
        ann.seesNoSignOfATile()
    }

    @Test
    fun aTileDrawnWhileTheUserWasAwayIsAnnouncedInTheHeader() = journey("a tile drawn behind", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        ann.servesAnAgent()
        ann.opensTheEditor()
        val secret = ann.asksTheAgentItStarts("cups of coffee today")
        val tile = ann.wishes().keys.single()
        ann.foldsTheCanvas()
        ann.leavesTheEditor()
        ann.draws(secret, tile)
        ann.seesTheAgentLeave()
        ann.opensTheSignOfTheTile("is ready")
        ann.seesTheCanvasGo()
        ann.leavesTheEditor()
        ann.seesNoSignOfATile()
    }

    @Test
    fun aTileStoppedOnTheCanvasLeavesTheFieldFree() = journey("a wait stopped", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        ann.servesAnAgent()
        ann.opensTheEditor()
        ann.asksTheAgentItStarts("cups of coffee today")
        ann.waitsOnTheCanvas()
        ann.press(hasText("Stop") and hasClickAction())
        ann.seesTheCanvasGo()
        ann.typesInTheAskField("rain on the window")
        ann.leavesTheEditor()
        ann.seesNoSignOfATile()
    }
}

private fun Device.draws(secret: String, tile: String) {
    val agent = UsersAgent(this).runs(secret)
    agent.namesATile(tile)
    agent.draws(null, tile, DRAWS)
}

private fun Device.waitsOnTheCanvas() = step("waits on the canvas") { await("the canvas") { shows(Canvas) } }

private fun Device.foldsTheCanvas() = step("folds the canvas") {
    press(FoldCanvas)
    seesTheCanvasGo()
}

private fun Device.seesTheCanvasGo() = step("sees the canvas go") { await("no canvas") { !shows(Canvas) } }

private fun Device.opensTheSignOfTheTile(words: String) = step("opens the sign \"$words\"") {
    await("the sign") { count(hasText(words, substring = true)) > 0 }
    press(TileSign)
}

private fun Device.seesNoSignOfATile() = step("sees no sign of a tile") { await("no sign") { !shows(TileSign) } }
