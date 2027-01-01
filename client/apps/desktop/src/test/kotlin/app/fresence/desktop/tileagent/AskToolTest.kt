package app.fresence.desktop.tileagent

import fresence.content.v1.PlanKind
import fresence.content.v1.WishAnswer
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

private const val WHAT = """{"id":"what","text":"What does it say?","options":[{"id":"cups","label":"Cups today"},{"id":"kind","label":"The tea"}]}"""
private const val FROM = """{"id":"from","text":"Where from?","options":[{"id":"phone","label":"The phone"},{"id":"tap","label":"You tap"}]}"""
private const val LOOK = """{"id":"look","text":"Which look?","options":[{"id":"a","label":"Calm"},{"id":"b","label":"Loud"}]}"""

private val ANSWERS = mapOf(
    "what" to WishAnswer(option = "cups"),
    "from" to WishAnswer(words = "my kettle"),
    "look" to WishAnswer(decide = true),
)

internal class AskToolTest : ServedAgent() {
    private val session = listOf("Mcp-Session-Id: first")
    private val code = JsonPrimitive(OLD_DRAWS).toString()

    @BeforeTest
    fun wishForTea() {
        connect()
        runBlocking { bench.wish("t1", "tea") }
    }

    private fun answer(tool: String, arguments: String) = call(tool, arguments, session).answer()

    private fun ask(vararg questions: String = arrayOf(WHAT, FROM, LOOK)) = answer("ask", """{"id":"t1","questions":[${questions.joinToString(",")}]}""").text

    private fun wish() = account.value!!.tile_wishes.getValue("t1")

    private fun whenAsked(then: suspend () -> Unit) = scope.launch {
        account.first { it?.tile_wishes?.get("t1")?.waits_since != null }
        then()
    }

    @Test
    fun theAnswersReturnToTheAgentThatWaits() {
        whenAsked { bench.questions.answer("t1", ANSWERS) }

        val told = ask()

        assertTrue("What does it say? Cups today" in told, told)
        assertTrue("Where from? In their words: my kettle" in told, told)
        assertTrue("Which look? They left it to you, decide yourself." in told, told)
        assertNull(wish().waits_since)
        assertNull(runBlocking { bench.take("t1", "other") })
    }

    @Test
    fun aRequestThatAsksIsKeptFromEveryOtherAgentAndNothingIsMadeForIt() {
        val waiting = scope.async { ask() }
        runBlocking { account.first { it?.tile_wishes?.get("t1")?.waits_since != null } }

        assertEquals(3, wish().given_up)
        assertNull(wish().taken_at)
        assertNull(runBlocking { bench.take("t1", "other") })
        assertTrue(runBlocking { bench.wishes(Duration.ZERO, "other") }.isEmpty())
        val put = answer("tile_put", """{"id":"t1","code":$code}""")
        assertTrue("Still waiting" in put.text, put.text)
        assertTrue(bench.list().isEmpty())
        runBlocking { bench.questions.answer("t1", ANSWERS) }
        runBlocking { waiting.await() }
    }

    @Test
    fun anAnswerAfterTheRunEndedStartsTheNextRunWithQuestionsAndAnswers() {
        askNobodyAnswers(WHAT, FROM, LOOK)
        runBlocking {
            bench.left("first")
            assertTrue(bench.questions.answer("t1", ANSWERS))
        }

        val next = call("tile_wishes", "{}", listOf("Mcp-Session-Id: second")).answer().text

        assertTrue("What does it say? Cups today" in next, next)
        assertTrue("Where from? In their words: my kettle" in next, next)
        val again = call("ask", """{"id":"t1","questions":[$WHAT]}""", listOf("Mcp-Session-Id: second")).answer().text
        assertTrue("asked already" in again, again)
    }

    @Test
    fun aCallThatWaitsTooLongTellsTheAgentToStop() {
        val told = askNobodyAnswers(WHAT)

        assertEquals(STILL_ASKING, told.text)
        assertTrue(bench.questions.waits("t1"))
        assertEquals(listOf("what"), wish().asked.map { it.id })
    }

    private fun askNobodyAnswers(vararg questions: String): ToolResult {
        val arguments = Json.parseToJsonElement("""{"id":"t1","questions":[${questions.joinToString(",")}]}""").jsonObject
        return runBlocking { AskTool(bench).ask(arguments, "first", null, Duration.ZERO) }
    }

    @Test
    fun anAnswerThatLeavesAQuestionOpenIsNotStored() {
        askNobodyAnswers(WHAT, FROM)

        assertFalse(runBlocking { bench.questions.answer("t1", mapOf("what" to WishAnswer(option = "cups"))) })
        assertFalse(runBlocking { bench.questions.answer("t1", mapOf("what" to WishAnswer(option = "coffee"), "from" to WishAnswer(decide = true))) })
        assertTrue(bench.questions.waits("t1"))
    }

    private fun sketched(fields: String) = WHAT.replace(""""label":"Cups today"""", """"label":"Cups today",$fields""")

    @Test
    fun anOptionKeepsWhatItShowsAndItsIcon() {
        askNobodyAnswers(sketched(""""shows":"number","icon":"local_cafe""""), FROM.replace("\"You tap\"", "\"You tap\",\"icon\":\"touch_app\""))

        val (what, from) = wish().asked
        assertEquals(PlanKind.PLAN_KIND_NUMBER to "local_cafe", what.options[0].shows to what.options[0].icon)
        assertEquals(PlanKind.PLAN_KIND_UNSPECIFIED to "", what.options[1].shows to what.options[1].icon)
        assertEquals(PlanKind.PLAN_KIND_UNSPECIFIED to "touch_app", from.options[1].shows to from.options[1].icon)
    }

    @Test
    fun anOptionOfAnUnknownKindNeedsAnIcon() {
        val told = ask(sketched(""""shows":"hologram""""))

        assertTrue("question what, option cups: `shows` has no `hologram`" in told, told)
        assertNull(wish().waits_since)
        askNobodyAnswers(sketched(""""shows":"hologram","icon":"local_cafe""""))
        assertEquals(PlanKind.PLAN_KIND_UNSPECIFIED to "local_cafe", wish().asked.single().options[0].let { it.shows to it.icon })
    }

    @Test
    fun moreThanThreeQuestionsAreNotAsked() {
        val told = ask(WHAT, FROM, LOOK, WHAT.replace("\"what\"", "\"more\""))

        assertTrue("1-3 questions" in told, told)
        assertNull(wish().waits_since)
    }
}
