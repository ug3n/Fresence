package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isNotEnabled
import androidx.compose.ui.test.isSelected
import app.fresence.desktop.tileagent.DRAWS
import fresence.content.v1.PlanKind
import kotlinx.serialization.json.JsonArrayBuilder
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WHAT = "What does it say?"
private const val FROM = "Where does it come from?"
private const val LOOK = "Which look?"
private val LongLabel = "a very long way to name the cups of tea ".repeat(3).trim()
private val LongWords = "my own kettle, ".repeat(100)
private const val WORDS_KEPT = 1000
private val Next = hasText("Next") and hasClickAction()
private val Done = hasText("Done") and hasClickAction()
private val Dots = hasTestTag("ask-question-dots")

class CardQuestionsJourneyTest {
    @Test
    fun theAgentThatWaitsGetsTheAnswersAndMakesTheCard() = journey("questions answered while the agent waits", computer("ann")) { (ann) ->
        val (run, card) = ann.asksForACard()
        val answer = run.startsAsking(card, questions())
        ann.seesTheQuestions()
        assertTrue(!answer.isDone, "the questions did not wait")
        ann.cannotGoOn()

        ann.picks("what", "kind")
        ann.picks("what", "cups")
        ann.goesOnTo("from")
        ann.decides("from")
        ann.decides("from")
        ann.cannotGoOn()
        ann.decides("from")
        ann.goesOnTo("look")
        ann.typesInTheAskField(LongWords)
        ann.picks("look", "calm")
        ann.typesInTheAskField(LongWords)
        ann.answersTwiceInARow()

        val told = answer.get()
        assertTrue("$WHAT Cups today" in told, told)
        assertTrue("$FROM They left it to you, decide yourself." in told, told)
        assertTrue("$LOOK In their words: ${LongWords.take(WORDS_KEPT).trim()}" in told, told)
        ann.await("no questions left") { !ann.shows(Dots) }
        run.draws(card, "main", DRAWS)
        run.puts(card, "Tea")
        ann.seesTheAgentLeave()
        ann.isOfferedTheMadeCard()
    }

    @Test
    fun answersGivenAfterTheAgentLeftStartTheNextRun() = journey("questions answered after the agent left", computer("ann")) { (ann) ->
        val (run, card, secret) = ann.asksForACard()
        run.startsAsking(card, questions())
        ann.seesTheQuestions()
        ann.seesTheAgentLeave()

        ann.picks("what", "cups")
        ann.goesOnTo("from")
        ann.typesInTheAskField("my kettle")
        ann.leavesTheEditor()
        ann.opensTheEditor()
        ann.seesInTheAskField("my kettle")
        ann.goesBackTo("what")
        ann.seesThePicked("what", "cups")
        ann.goesOnTo("from")
        ann.answersByTypingAndEnter("my own kettle")
        ann.decides("look")
        ann.answers()

        val next = UsersAgent(ann).runs(ann.seesTheAgentStartAgain(secret))
        val told = next.listsTiles(card)
        assertTrue("$WHAT Cups today" in told, told)
        assertTrue("$FROM In their words: my own kettle" in told, told)
        assertTrue("$LOOK They left it to you, decide yourself." in told, told)
        next.draws(card, "main", DRAWS)
        next.puts(card, "Tea")
        ann.seesTheAgentLeave()
        ann.isOfferedTheMadeCard()
    }

    @Test
    fun anAnswerFromThePhoneTheNextMorningStartsTheRunOnTheComputer() =
        journey("questions answered on the phone", phone("ann.phone"), computer("ann")) { (phone, ann) ->
            ann.installsAnAgentThatStaysAtWork()
            listOf(phone, ann).forEach(Device::opensTheApp)
            ann.saysIAlreadyUseFresence()
            phone.opensDevices()
            phone.linksTheComputer(ann)
            val (run, card, secret) = ann.asksForACardAtHome()
            run.startsAsking(card, questions())
            ann.seesTheQuestions()
            ann.seesTheAgentLeave()
            ann.restartsTheApp()
            UsersAgent(ann).findsNoWish()

            phone.restartsTheApp()
            phone.opensTheEditor()
            phone.seesTheQuestions()
            phone.holdsTheSketchOfCups(card)
            phone.picks("what", "cups")
            phone.goesOnTo("from")
            phone.decides("from")
            phone.goesOnTo("look")
            phone.picks("look", "calm")
            phone.answers()
            phone.seesTheRequestGoOn()

            val next = UsersAgent(ann).runs(ann.seesTheAgentStartAgain(secret))
            val told = next.listsTiles(card)
            assertTrue("$WHAT Cups today" in told, told)
            next.draws(card, "main", DRAWS)
            next.puts(card, "Tea")
            ann.seesTheAgentLeave()
        }
}

private data class AskedCard(val run: UsersAgent, val card: String, val secret: String)

private fun Device.asksForACard(): AskedCard {
    installsAnAgentThatStaysAtWork()
    opensTheApp()
    return asksForACardAtHome()
}

private fun Device.asksForACardAtHome(): AskedCard {
    servesAnAgent()
    opensTheEditor()
    val secret = asksTheAgentItStarts("a card about tea")
    val run = UsersAgent(this).runs(secret)
    val card = wishes().keys.single()
    run.namesACard(card)
    return AskedCard(run, card, secret)
}

private fun Device.seesTheRequestGoOn() = step("sees the request go on without its questions") {
    await("no questions") { !shows(Dots) }
    seesInTheAskField("a card about tea")
}

private fun UsersAgent.findsNoWish() {
    val told = waitingWishes()
    assertTrue("No wishes are waiting" in told, told)
}

private fun questions() = buildJsonArray {
    question("what", WHAT, "cups" to "Cups today", "kind" to LongLabel)
    question("from", FROM, "phone" to "The phone", "tap" to "You tap the tile")
    question("look", LOOK, "calm" to "Calm", "loud" to "Loud")
}

private fun JsonArrayBuilder.question(id: String, text: String, vararg options: Pair<String, String>) = addJsonObject {
    put("id", id)
    put("text", text)
    putJsonArray("options") {
        for ((option, label) in options) {
            addJsonObject {
                put("id", option)
                put("label", label)
                if (option == "cups") {
                    put("shows", "number")
                    put("icon", "local_cafe")
                }
            }
        }
    }
}

private fun option(question: String, option: String) = hasTestTag("ask-option-$question-$option")

private fun Device.seesTheQuestions() = step("sees the questions") {
    seesThePlaceOfTheCard()
    await("the questions") { shows(option("what", "cups")) && !shows(hasText(LOOK)) }
    seesInTheAskField("Or say it your way")
}

private fun Device.holdsTheSketchOfCups(card: String) = step("holds what the option shows") {
    val cups = wishes().getValue(card).asked.first().options.first()
    assertEquals(PlanKind.PLAN_KIND_NUMBER to "local_cafe", cups.shows to cups.icon)
}

private fun Device.picks(question: String, option: String) = step("picks $option at $question") {
    scrollsToAndPresses(option(question, option))
    seesThePicked(question, option)
}

private fun Device.seesThePicked(question: String, option: String) = await("$option picked") { shows(option(question, option) and isSelected()) }

private fun Device.decides(question: String) = step("presses Decide yourself at $question") { scrollsToAndPresses(hasTestTag("ask-decide-$question")) }

private fun Device.answersByTypingAndEnter(words: String) = step("answers by typing and Enter") {
    replacesText(AskInput, words)
    pressesEnterIn(AskInput)
}

private fun Device.cannotGoOn() = step("cannot go on yet") { await("Next that is off") { shows(Next and isNotEnabled()) } }

private fun Device.goesOnTo(question: String) = step("goes on to $question") {
    scrollsToAndPresses(Next)
    await(question) { shows(hasTestTag("ask-decide-$question")) }
}

private fun Device.goesBackTo(question: String) = step("goes back to $question") {
    scrollsToAndPresses(Dots)
    await(question) { shows(hasTestTag("ask-decide-$question")) }
}

private fun Device.answers() = step("answers") { scrollsToAndPresses(Done) }

private fun Device.answersTwiceInARow() = step("presses Done twice in a row") { clicksTwice(Done) }
