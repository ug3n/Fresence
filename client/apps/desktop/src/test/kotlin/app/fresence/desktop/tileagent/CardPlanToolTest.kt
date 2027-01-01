package app.fresence.desktop.tileagent

import app.fresence.model.scene.CardMakeup
import fresence.content.v1.PlanAct
import fresence.content.v1.PlanActKind
import fresence.content.v1.PlanCell
import fresence.content.v1.PlanKind
import fresence.content.v1.TileWish
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import okio.Buffer
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val MAIN =
    """{"kind":"own","id":"main","col":0,"row":0,"cols":4,"rows":2,"phrase":"cups today","source":"you tap"}"""
private const val CLOCK = """{"kind":"clock","col":0,"row":0,"cols":1,"rows":1,"phrase":"my time","source":"the phone"}"""
private const val SHOWS_TAG = 7 shl 3
private const val LATER_KIND = 100

internal class CardPlanToolTest : ServedAgent() {
    private val session = listOf("Mcp-Session-Id: first")
    private val code = JsonPrimitive(OLD_DRAWS).toString()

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
        assertEquals(OLD_DRAWS, wish().plan?.program?.code)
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

    private fun sketched(fields: String) = CLOCK.removeSuffix("}") + ",$fields}"

    private fun stored() = TileWish.ADAPTER.decode(wish().encode())

    @Test
    fun theSketchOfATileIsStoredAndStillThereAfterDraw() {
        putMain()
        drawWhenShown("clock")

        plan(
            sketched(""""shows":"time_left","icon":"schedule""""),
            MAIN.removeSuffix("}") + ""","shows":"number","act":{"kind":"tap","words":"Tap: +1"}}""",
        )

        val (clock, main) = stored().plan!!.cells
        assertEquals(PlanKind.PLAN_KIND_TIME_LEFT to "schedule", clock.shows to clock.icon)
        assertNull(clock.act)
        assertEquals(PlanKind.PLAN_KIND_NUMBER, main.shows)
        assertEquals(PlanAct(PlanActKind.PLAN_ACT_KIND_TAP, "Tap: +1"), main.act)
    }

    @Test
    fun theAgentReadsTheSketchBackInTheDrawnPlan() {
        putMain()
        drawWhenShown()

        val told = plan(sketched(""""shows":"list","icon":"music_note","act":{"kind":"open","words":"Open"}"""), MAIN)

        assertTrue("my time (from the phone), shows list, icon music_note, open \"Open\"" in told, told)
    }

    @Test
    fun aKindTheAppDoesNotKnowFallsBackToTheIcon() {
        putMain()
        drawWhenShown()

        plan(sketched(""""shows":"hologram","icon":"schedule""""), MAIN)

        val clock = stored().plan!!.cells.first()
        assertEquals(PlanKind.PLAN_KIND_UNSPECIFIED to "schedule", clock.shows to clock.icon)
        assertEquals("my time", clock.phrase)
    }

    @Test
    fun aSketchThatCannotBeDrawnIsRefused() {
        putMain()

        val unknown = plan(sketched(""""shows":"hologram""""), MAIN)
        val icon = plan(sketched(""""icon":"Tea cup""""), MAIN)
        val act = plan(sketched(""""act":{"kind":"swipe","words":"${"long ".repeat(9)}"}"""), MAIN)

        assertTrue("`shows` has no `hologram`, take one of number, goal, by_days" in unknown, unknown)
        assertTrue("there is no icon `Tea cup`" in icon, icon)
        assertTrue("the `kind` of `act` is one of tap, write, open" in act, act)
        assertTrue("at most 24" in act, act)
        assertNull(wish().waits_since)
    }

    /** What an app of a later version adds to the kinds reaches the next device through this one. */
    @Test
    fun aKindOfALaterAppPassesThroughThisOne() {
        val later = PlanCell(id = "songs", phrase = "songs", icon = "music_note").encodeByteString()
        val sent = Buffer().write(later).writeByte(SHOWS_TAG).writeByte(LATER_KIND).readByteString()

        val read = PlanCell.ADAPTER.decode(sent)
        val passed = Buffer().write(read.copy(struck = true).encodeByteString())

        assertEquals(PlanKind.PLAN_KIND_UNSPECIFIED, read.shows)
        assertEquals("music_note", read.icon)
        assertTrue(passed.indexOf(Buffer().writeByte(SHOWS_TAG).writeByte(LATER_KIND).readByteString()) >= 0)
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
