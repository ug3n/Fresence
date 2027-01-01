package app.fresence.desktop.tileagent

import app.fresence.model.scene.CardMakeup
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MAIN =
    """{"kind":"own","id":"main","col":0,"row":0,"cols":4,"rows":2,"phrase":"cups today","source":"you tap"}"""
private const val CLOCK = """{"kind":"clock","col":0,"row":0,"cols":1,"rows":1,"phrase":"my time","source":"the phone"}"""

internal class CardPlanToolTest : ServedAgent() {
    private val session = listOf("Mcp-Session-Id: first")
    private val code = JsonPrimitive(DRAWS).toString()

    @BeforeTest
    fun ask() {
        connect()
        runBlocking { bench.cards.ask("c1", "tea", CardMakeup.MIX) }
    }

    private fun answer(tool: String, arguments: String) = call(tool, arguments, session).answer()

    private fun putMain() = answer("tile_put", """{"id":"main","card":"c1","size":"4x2","code":$code}""")

    private fun plan(row: String, detail: String, main: String = "main") =
        answer("plan_put", """{"id":"c1","main":"$main","row":[$row],"detail":[$detail]}""").text

    private fun wish() = account.value!!.tile_wishes.getValue("c1")

    private fun drawWhenShown(vararg struck: String, words: String = "") = scope.launch {
        account.first { it?.tile_wishes?.get("c1")?.waits_since != null }
        bench.cards.draw("c1", struck.toSet(), words)
    }

    @Test
    fun drawAnswersTheAgentWithThePlanAsThePersonLeftIt() {
        putMain()
        drawWhenShown("clock", words = "the kettle")

        val told = plan(CLOCK, MAIN)

        assertTrue("c1-main detail 0,0 4x2: cups today (from you tap)" in told, told)
        assertTrue("Struck out, do not make: clock (my time)" in told, told)
        assertTrue("They added: the kettle" in told, told)
        assertNull(wish().waits_since)
        assertEquals(listOf("clock" to 0, "c1-main" to 1), wish().plan!!.cells.map { it.id to it.place!!.row })
    }

    @Test
    fun aPlanThatWaitsIsKeptFromEveryAgentAndFromAnAppThatDoesNotKnowIt() {
        putMain()
        val waiting = scope.launch { plan(CLOCK, MAIN) }
        runBlocking { account.first { it?.tile_wishes?.get("c1")?.waits_since != null } }

        assertEquals(3, wish().given_up)
        assertNull(wish().taken_at)
        assertEquals(DRAWS, wish().plan?.program?.code)
        assertTrue(bench.cards.request("c1")!!.wish!!.waits)
        assertNotNull(runBlocking { bench.cards.drawing(wish().plan!!) })
        assertNull(runBlocking { bench.take("c1", "other") })
        assertTrue(runBlocking { bench.wishes(kotlin.time.Duration.ZERO, "other") }.isEmpty())
        runBlocking { bench.cards.draw("c1") }
        runBlocking { waiting.join() }
    }

    @Test
    fun aPlanDrawnAfterTheRunEndedReachesTheNextAgentWithItsMainTile() {
        putMain()
        drawWhenShown()
        plan(CLOCK, MAIN)
        runBlocking { bench.left("first") }

        val next = call("tile_list", """{"id":"c1"}""", listOf("Mcp-Session-Id: second")).answer().text

        assertTrue("The user tapped Draw" in next, next)
        assertTrue("c1-main" in bench.cards.tiles("c1", "second"), next)
        assertNotNull(wish().plan?.accepted_at)
        assertTrue("plan_put" !in next, next)
    }

    @Test
    fun theMainTileOfAPlanStaysOnTheDrawingPlateInARunAfterDraw() {
        putMain()
        drawWhenShown()
        plan(CLOCK, MAIN)
        runBlocking { bench.left("first") }

        assertNotNull(runBlocking { bench.take("c1", "second") })

        assertEquals(setOf("c1-main"), runBlocking { bench.cards.inWork("c1").first() }.keys)
    }

    @Test
    fun aNewCardIsSentToItsPlanBeforeTheRestIsStored() {
        val next = call("tile_list", """{"id":"c1"}""", session).answer().text

        assertTrue("plan_put with id c1" in next, next)
    }

    @Test
    fun aPlanWithoutItsMainTileOrWordsIsRefused() {
        val unput = plan(CLOCK, MAIN)
        val unworded = plan("""{"kind":"clock","col":0,"row":0,"cols":1,"rows":1}""", MAIN, main = "clock")

        assertTrue("the main tile c1-main is not put" in unput, unput)
        assertTrue("clock has no `phrase`" in unworded, unworded)
        assertNull(wish().waits_since)
    }
}
