package app.fresence.desktop.journey

import app.fresence.model.AccountId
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

private fun Device.stopsSeeingTheTileOf(owner: AccountId) = step("stops seeing the tile of the author") {
    await("the card of the author without the tile") { cardsOf(owner).isNotEmpty() && tilesOf(owner).isEmpty() && canvasesOf(owner).isEmpty() }
}
