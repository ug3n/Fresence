package app.fresence.desktop.journey

import app.fresence.desktop.tileagent.DRAWS
import kotlin.test.Test

class CardJourneyTest {
    @Test
    fun aCardAnAgentMadeIsUsedCorrectedAndUndone() = journey("a card by an agent", computer("ann")) { (ann) ->
        ann.opensTheApp()
        ann.servesAnAgent()
        val agent = UsersAgent(ann)
        agent.looks()
        ann.opensTheEditor()
        ann.opensTheCardFactory()
        val theme = "a quiet evening with tea and cats, ".repeat(20)
        ann.type(theme)
        ann.await("asked card") { ann.wishes().size == 1 }
        val card = ann.wishes().keys.single()
        agent.draws(card, "main", DRAWS)
        agent.puts(card, "Tea")
        ann.sees("Tea")
        val before = ann.mainLayout()
        ann.usesTwiceInARow()
        ann.sees("Your main card now uses Tea")
        ann.await("main card of the set") { ann.mainLayout() == ann.savedCards()[card]?.layout }
        ann.undoes()
        ann.await("main card from before") { ann.mainLayout() == before }
    }
}
