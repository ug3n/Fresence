package app.fresence.desktop.journey

import app.fresence.desktop.tileagent.DRAWS
import java.awt.Color
import kotlin.test.Test
import kotlin.test.assertEquals

class AskCardJourneyTest {
    @Test
    fun aCardAskedForInTheEditorWaitsThereUntilItIsUsed() = journey("a card asked for in the editor", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        ann.servesAnAgent()
        val agent = UsersAgent(ann)
        ann.opensTheEditor()
        val request = "a quiet evening with tea and cats"
        val run = agent.runs(ann.asksTheAgentItStarts(request))
        val card = ann.wishes().keys.single()
        ann.seesInTheAskField("Reading the request")
        ann.seesNoPlaceForATile()
        run.readsTheGuide()
        ann.seesInTheAskField("Reading the request")
        ann.leavesTheEditor()
        ann.seesTheSign("Reading the request")
        ann.opensTheEditor()
        run.namesACard(card)
        ann.seesThePlaceOfTheCard()
        ann.leavesTheEditor()
        ann.seesTheSign("Drawing a card")
        ann.opensTheEditor()
        ann.seesInTheAskField(request)
        ann.leavesTheEditor()
        run.draws(card, "main", DRAWS)
        run.puts(card, "Tea")
        ann.opensTheEditor()
        ann.seesThePlaceOfTheCard()
        ann.seesTheAgentLeave()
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
    fun theAgentGetsThePhotosOfTheRequestAfterARestart() = journey("a request with photos", computer("ann")) { (ann) ->
        ann.installsAnAgentThatStaysAtWork()
        ann.opensTheApp()
        ann.opensTheEditor()
        ann.addsAPhotoToTheRequest(somePhoto())
        ann.addsAPhotoToTheRequest(somePhoto(Color.RED))
        ann.leavesTheEditor()
        ann.opensTheEditor()
        assertEquals(2, ann.photosOfTheRequest(), "the photos went with the closed editor")
        ann.asksInTheEditor("a card in the style of the photos")
        val card = ann.wishes().keys.single()
        ann.restartsTheApp()
        ann.servesAnAgent()
        val agent = UsersAgent(ann)
        assertEquals(listOf(640, 640), agent.widthsOfThePicturesWith(card))
        agent.draws(card, "main", DRAWS)
        agent.puts(card, "Red and blue")
        ann.opensTheEditor()
        ann.isOfferedTheMadeCard()
        ann.usesTheMadeCard()
        assertEquals(0, ann.photosOfTheRequest(), "the photos of an answered request are in the next one")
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
