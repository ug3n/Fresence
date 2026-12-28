package app.fresence.desktop.journey

import app.fresence.desktop.tileagent.DRAWS
import kotlin.test.Test

class CardJourneyTest {
    @Test
    fun aCardAnAgentMadeIsUsedCorrectedAndUndone() = journey("a card by an agent", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        ann.servesAnAgent()
        val agent = UsersAgent(ann)
        ann.opensTheEditor()
        ann.asksInTheEditor("a quiet evening with tea and cats, ".repeat(20))
        val card = ann.wishes().keys.single()
        agent.namesACard(card)
        agent.draws(card, "main", DRAWS)
        agent.puts(card, "Tea")
        ann.isOfferedTheMadeCard()
        val before = ann.mainLayout()
        ann.usesTwiceInARow()
        ann.sees("Your main card now uses Tea")
        ann.await("main card of the set") { ann.mainLayout() == ann.savedCards()[card]?.layout }
        ann.undoes()
        ann.await("main card from before") { ann.mainLayout() == before }
        ann.choosesTheFirstTileOfTheCard()
        ann.removesTheChosenTile()
        ann.stopsSeeing("Last Tram Aquarium")
        ann.takesTheTileBack()
        ann.sees("Last Tram Aquarium")
        ann.await("the card with the tile back") { ann.mainLayout() == before }
        ann.leavesTheEditor()
        ann.opensTheEditor()
        ann.await("the same card in a new editor") { ann.mainLayout() == before }
    }
}
