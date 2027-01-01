package app.fresence.desktop.journey

import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import app.fresence.desktop.tileagent.OLD_DRAWS
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.ownTileRef
import fresence.content.v1.ElementRef
import fresence.content.v1.SceneTile
import fresence.content.v1.TileProgram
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
        ann.hasItFromAnOlderApp(tile)
        val place = ann.placeOf(tile)
        val first = ann.asksForTheTileAgain(tile)
        check(ann.wishes()[tile]?.text == CARD_WORDS) { "the words were not kept: ${ann.wishes()}" }
        ann.seesTheAgentLeave()
        check(ann.agentSecret.readText() == first) { "the double press started a second run" }
        val second = ann.asksForTheTileAgain(tile)
        ann.leavesTheEditor()
        agent.runs(second).draws(null, tile, NEW_FORMAT)
        ann.seesTheAgentLeave()
        ann.restartsTheApp()
        ann.opensTheEditor()
        ann.seesTheNewTileInThePlaceOfTheOld(tile, place)
    }
}

private fun Widget.fromAnOlderApp(tile: String) =
    if (program?.tile == tile) copy(program = null, scene = SceneTile(ref = ElementRef(element = TILE_PREFIX + tile))) else this

/** This app takes no program of the old format any more, so the account gets one as an older app left it. */
private fun Device.hasItFromAnOlderApp(tile: String) = step("has the tile from an older app") {
    engine {
        editAccount(null) { held ->
            val made = held.custom_tiles.getValue(tile)
            val layout = held.main_card?.layout
            held.copy(
                custom_tiles = held.custom_tiles - tile,
                tile_versions = held.tile_versions.filterKeys { it.substringBeforeLast('/') != tile },
                tiles = held.tiles + (tile to TileProgram(name = made.name, request = made.request, code = OLD_DRAWS)),
                main_card = held.main_card?.copy(
                    layout = layout?.copy(row = layout.row.map { it.fromAnOlderApp(tile) }, detail = layout.detail.map { it.fromAnOlderApp(tile) }),
                ),
            )
        }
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
    await("the new program on the card") {
        engine { customTiles.view.value.tiles.single { it.id == tile }.let { it.onCard == it.versions.last().number } }
    }
    check(placeOf(tile).place == place.place) { "the place of the tile moved: $place, now ${placeOf(tile)}" }
}
