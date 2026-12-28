package app.fresence.desktop.journey

import app.fresence.desktop.tileagent.DRAWS
import kotlin.test.Test

class AskCardJourneyTest {
    @Test
    fun aCardAskedForInTheEditorWaitsThereUntilItIsUsed() = journey("a card asked for in the editor", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        ann.servesAnAgent()
        val agent = UsersAgent(ann)
        ann.opensTheEditor()
        val request = "a quiet evening with tea and cats"
        ann.asksInTheEditor(request)
        val card = ann.wishes().keys.single()
        ann.seesInTheAskField("is drawing")
        ann.leavesTheEditor()
        ann.opensTheEditor()
        ann.seesInTheAskField(request)
        ann.leavesTheEditor()
        agent.namesACard(card)
        agent.draws(card, "main", DRAWS)
        agent.puts(card, "Tea")
        ann.opensTheEditor()
        ann.isOfferedTheMadeCard()
        ann.leavesTheEditor()
        ann.restartsTheApp()
        ann.opensTheEditor()
        ann.isOfferedTheMadeCard()
        ann.usesTheMadeCard()
        ann.await("main card of the set") { ann.mainLayout() == ann.savedCards()[card]?.layout }
        ann.stopsSeeing("Keep mine")
        ann.choosesTheOwnTileOnTheCard()
        ann.seesInTheAskField("What to change in the tile?")
        ann.letsGoOfTheOwnTile()
        ann.seesInTheAskField("Ask for a tile or a whole card")
    }

    @Test
    fun theAgentIsChosenOverTheCardAndTheTextStays() = journey("a choice of the agent in the editor", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        ann.opensTheEditor()
        ann.typesInTheAskField("   ")
        ann.cannotSend()
        val draft = "a long walk by the sea, ".repeat(20)
        ann.typesInTheAskField(draft)
        ann.opensTheChoiceOfAgents()
        ann.sees("Helper picks the model itself")
        ann.pressesTheAgentInTheChoice()
        ann.closesTheChoiceOfAgents()
        ann.seesInTheAskField(draft.trim())
    }

    @Test
    fun aRequestWithNoAgentOnTheComputerWaitsInTheField() = journey("a request with no agent", computer("ann")) { (ann) ->
        ann.opensTheApp()
        ann.opensTheEditor()
        val request = "rain on the window"
        ann.asksInTheEditor(request)
        ann.seesInTheAskField(request)
        ann.seesInTheAskField("Waiting for the agent")
    }

    @Test
    fun aRequestTypedAndNotSentStays() = journey("a draft in the editor", computer("ann")) { (ann) ->
        ann.opensTheApp()
        ann.opensTheEditor()
        val draft = "rain on the window"
        ann.typesInTheAskField(draft)
        ann.leavesTheEditor()
        ann.opensTheEditor()
        ann.seesInTheAskField(draft)
        ann.leavesTheEditor()
        ann.restartsTheApp()
        ann.opensTheEditor()
        ann.seesInTheAskField(draft)
    }
}
