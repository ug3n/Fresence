package app.fresence.desktop.journey

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.gridPlace
import app.fresence.model.AccountId
import app.fresence.model.scene.programTiles
import app.fresence.ui.editor.GRID_TAG
import kotlin.test.Test

private const val CANVAS_VIEW = """tile({
  api: 2,
  name: "Dot",
  sample: {},
  render: () => [
    canvas(8, 8, 40, 40, c => c.fill(circle(20, 20, 16), "primary"), { id: "dot" }),
    text("dot", 16, 64, 12),
  ],
});"""

class TileDrawingJourneyTest {
    @Test
    fun aFriendSeesTheDrawingOfATileUntilItIsTakenOffTheCard() = journey(
        "a drawing of a tile on a friend's card",
        computer("ann"),
        computer("bob"),
    ) { (ann, bob) ->
        ann.installsAnAgentThatStaysAtWork()
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.hasFriend(bob)
        ann.usesATileWithACanvas(UsersAgent(ann))

        val author = checkNotNull(ann.model.me).account

        bob.seesTheDrawingOf(author)
        ann.closesTheApp()
        bob.restartsTheApp()
        bob.seesTheDrawingOf(author)

        ann.opensTheAppAgain()
        ann.opensTheEditor()
        ann.choosesTheOwnTileOnTheCard()
        ann.removesTheChosenTile()
        bob.stopsSeeingTheTileOf(author)
        bob.restartsTheApp()
        bob.stopsSeeingTheTileOf(author)
    }

    @Test
    fun aTilePlacedFromTheGalleryByHandIsAProgramWidgetUntilItIsTakenOff() = journey(
        "a tile of the new api placed by hand",
        computer("ann"),
        computer("bob"),
    ) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.hasFriend(bob)
        val tile = ann.makes(CANVAS_VIEW)
        ann.opensTheGallery()
        ann.placesTheOfferedTile(tile)
        ann.leavesTheEditor()

        val author = checkNotNull(ann.model.me).account

        bob.seesTheDrawingOf(author)
        bob.seesTheProgramWidgetOf(author, tile)
        ann.restartsTheApp()
        ann.seesTheProgramWidgetOnTheCard(tile)
        bob.restartsTheApp()
        bob.seesTheDrawingOf(author)

        ann.opensTheEditor()
        ann.choosesThePlacedTile(tile)
        ann.removesTheChosenTile()
        bob.stopsSeeingTheTileOf(author)
        bob.restartsTheApp()
        bob.stopsSeeingTheTileOf(author)
    }
}

private fun Device.choosesThePlacedTile(tile: String) = step("chooses the placed tile on the card") {
    val layout = checkNotNull(mainLayout())
    val (kind, widget) = listOf(GridKind.ROW to layout.row, GridKind.DETAIL to layout.detail)
        .firstNotNullOf { (kind, widgets) -> widgets.firstOrNull { it.program?.tile == tile }?.let { kind to it } }
    val at = widget.gridPlace
    touches(hasTestTag("$GRID_TAG:$kind")) {
        click(Offset(width * (at.col + at.cols / 2f) / GRID_COLUMNS, height * (at.row + at.rows / 2f) / kind.rows))
    }
}

private fun Device.placesTheOfferedTile(tile: String) {
    step("presses the offer of the made tile") { press(hasText("Dot") and hasClickAction()) }
    seesTheProgramWidgetOnTheCard(tile)
}

private fun Device.seesTheProgramWidgetOnTheCard(tile: String) = step("has the program widget of the tile on the card") {
    await("a program widget named Dot") {
        mainLayout()?.let { it.row + it.detail }.orEmpty().any { it.program?.tile == tile && it.label == "Dot" }
    }
}

private fun Device.usesATileWithACanvas(agent: UsersAgent) {
    servesAnAgent()
    opensTheEditor()
    asksInTheEditor("a dot")
    val card = wishes().keys.single()
    agent.namesACard(card)
    agent.draws(card, "main", CANVAS_VIEW)
    agent.puts(card, "Dot")
    isOfferedTheMadeCard()
    usesTheMadeCard()
    await("main card of the set") { mainLayout() == savedCards()[card]?.layout }
}

private fun Device.canvasesOf(owner: AccountId) = engine { customTiles.canvases.value.keys.filter { it.owner == owner } }

private fun Device.cardsOf(owner: AccountId) = model.cards.values.mapNotNull { it[owner] }

private fun Device.tilesOf(owner: AccountId) = cardsOf(owner).flatMap { card -> card.elements.values.flatMap { it.values } }.filter { it.scene != null }

private fun Device.seesTheDrawingOf(owner: AccountId) = step("sees the drawing of the tile of the author") {
    await("a canvas of the drawing") { canvasesOf(owner).isNotEmpty() }
}

private fun Device.seesTheProgramWidgetOf(owner: AccountId, tile: String) = step("sees the tile on the card of the author") {
    await("a program widget of the tile") { cardsOf(owner).any { tile in it.card.programTiles() } }
}

private fun Device.stopsSeeingTheTileOf(owner: AccountId) = step("stops seeing the tile of the author") {
    await("the card of the author without the tile") {
        cardsOf(owner).isNotEmpty() && cardsOf(owner).all { it.card.programTiles().isEmpty() } && tilesOf(owner).isEmpty() && canvasesOf(owner).isEmpty()
    }
}
