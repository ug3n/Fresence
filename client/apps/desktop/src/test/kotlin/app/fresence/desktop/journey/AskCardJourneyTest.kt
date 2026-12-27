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
