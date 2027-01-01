package app.fresence.desktop.journey

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import app.fresence.model.scene.ownTileRef
import fresence.content.v1.Widget
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.test.Test

private const val CARD_WORDS = "a quiet evening with tea"
private const val NEW_FORMAT = "tile({ api: 2, name: \"Cups\", sample: {}, render: () => ({ plate: \"#102030\", nodes: [] }) });"

private fun oldRow(tile: String) = hasTestTag("old_tile:$tile")

private fun againOf(tile: String) = hasText("Make again") and hasClickAction() and hasAnyAncestor(oldRow(tile))

class OldTileJourneyTest {
    @Test
    fun aTileOfTheOldFormatIsMadeAgainFromItsWordsIntoItsPlace() = journey("an old tile made again", computer("ann")) { (ann) ->
        val agent = UsersAgent(ann)
        val tile = ann.usesACardMadeFor(agent)
        val place = ann.placeOf(tile)
        val first = ann.asksForTheTileAgain(tile)
        check(ann.wishes()[tile]?.text == CARD_WORDS) { "the words were not kept: ${ann.wishes()}" }
        ann.seesTheAgentLeave()
        check(ann.agentSecret.readText() == first) { "the double press started a second run" }
        val second = ann.asksForTheTileAgain(tile)
        agent.runs(second).draws(null, tile, NEW_FORMAT)
        ann.seesTheAgentLeave()
        ann.seesTheNewTileInThePlaceOfTheOld(tile, place)
    }
}

private fun Device.placeOf(tile: String): Widget = mainLayout()?.let { it.row + it.detail }.orEmpty().single { it.ownTileRef?.element?.endsWith(tile) == true }

private fun Device.asksForTheTileAgain(tile: String): String {
    agentSecret.deleteIfExists()
    step("presses Make again twice in a row") {
        scrollsTo(againOf(tile))
        clicksTwice(againOf(tile))
    }
    await("the agent started") { agentSecret.exists() }
    return agentSecret.readText()
}

private fun Device.seesTheNewTileInThePlaceOfTheOld(tile: String, place: Widget) = step("sees the new tile where the old one was") {
    await("no old tile left") { !shows(oldRow(tile)) }
    await("the new program on the card") { engine { customTiles.view.value.tiles.single { it.id == tile }.onCard } != null }
    check(placeOf(tile).place == place.place) { "the place of the tile moved: $place, now ${placeOf(tile)}" }
}
