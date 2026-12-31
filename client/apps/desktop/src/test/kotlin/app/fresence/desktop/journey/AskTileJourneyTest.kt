package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import app.fresence.desktop.tileagent.DRAWS
import kotlin.test.Test

private val TileSign = hasTestTag("agent_sign")

class AskTileJourneyTest {
    @Test
    fun aTileBeingDrawnIsWaitedInTheFieldAndAnnouncedInTheHeader() = journey("a wait for a tile", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        ann.servesAnAgent()
        ann.opensTheEditor()
        val secret = ann.asksTheAgentItStarts("cups of coffee today")
        val tile = ann.wishes().keys.single()
        ann.seesInTheAskField("Reading the request")
        ann.leavesTheEditor()
        ann.seesTheSign("Reading the request")
        ann.namesTheRequestATile(secret, tile)
        ann.opensTheSignOfTheTile("Drawing a tile")
        ann.drawsTheNamedTile(secret, tile)
        ann.seesTheAgentLeave()
        ann.seesTheTileLand()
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
        ann.leavesTheEditor()
        ann.draws(secret, tile)
        ann.seesTheAgentLeave()
        ann.opensTheSignOfTheTile("is ready")
        ann.leavesTheEditor()
        ann.seesNoSignOfATile()
    }

    @Test
    fun anAppClosedWhileATileIsDrawnSetsTheAgentToItAgain() = journey("closed in the middle of a tile", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        ann.servesAnAgent()
        ann.opensTheEditor()
        val first = ann.asksTheAgentItStarts("cups of coffee today")
        val tile = ann.wishes().keys.single()
        ann.leavesTheEditor()
        ann.restartsTheApp()
        val secret = ann.seesTheAgentStartAgain(first)
        ann.seesTheSign("Reading the request")
        ann.draws(secret, tile)
        ann.seesTheAgentLeave()
        ann.opensTheSignOfTheTile("is ready")
    }

    @Test
    fun aStoppedTileLeavesTheFieldFree() = journey("a wait stopped", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        ann.servesAnAgent()
        ann.opensTheEditor()
        ann.asksTheAgentItStarts("cups of coffee today")
        ann.press(hasContentDescription("Stop") and hasClickAction())
        ann.typesInTheAskField("rain on the window")
        ann.leavesTheEditor()
        ann.seesNoSignOfATile()
    }
}

private fun Device.namesTheRequestATile(secret: String, tile: String) {
    UsersAgent(this).runs(secret).namesATile(tile)
}

private fun Device.draws(secret: String, tile: String) {
    namesTheRequestATile(secret, tile)
    drawsTheNamedTile(secret, tile)
}

private fun Device.drawsTheNamedTile(secret: String, tile: String) {
    UsersAgent(this).runs(secret).draws(null, tile, DRAWS)
}

private fun Device.seesTheTileLand() = step("sees the tile land") {
    await("the tile in its cell") { tags("offer_tile:Cups").isNotEmpty() && !shows(hasTestTag("tile_flight")) }
}

private fun Device.opensTheSignOfTheTile(words: String) = step("opens the sign \"$words\"") {
    await("the sign") { shows(TileSign and hasContentDescription(words, substring = true)) }
    press(TileSign)
}

private fun Device.seesNoSignOfATile() = step("sees no sign of a tile") { await("no sign") { !shows(TileSign) } }
