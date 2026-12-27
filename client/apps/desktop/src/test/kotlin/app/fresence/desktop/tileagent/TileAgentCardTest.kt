package app.fresence.desktop.tileagent

import app.fresence.model.scene.CardMakeup
import app.fresence.model.tileVersions
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val LAYOUT_HEAD = "Layout, as card_put takes it:\n"
private val MAIN = """{"kind":"own","id":"main","col":0,"row":0,"cols":4,"rows":2}"""

internal class TileAgentCardTest : ServedAgent() {
    private val session = listOf("Mcp-Session-Id: first")
    private val code = JsonPrimitive(DRAWS).toString()

    @BeforeTest
    fun ask() {
        connect()
        runBlocking { bench.cards.ask("c1", "tea", CardMakeup.MIX) }
    }

    private fun answer(tool: String, arguments: String) = call(tool, arguments, session).answer()

    private fun putMain() = answer("tile_put", """{"id":"main","card":"c1","size":"4x2","code":$code}""")

    private fun putCard(row: String, vararg detail: String) =
        answer("card_put", """{"id":"c1","name":"Tea","plan":"cups","row":[$row],"detail":[${detail.joinToString()}]}""").text

    /** A built-in tile in the last of the forms that stands one row high, so it is not the one taken by default. */
    private fun otherClock(): String {
        val forms = builtinKinds().lines().first { it.startsWith("- `clock`") }.substringAfter(". ").split("; ")
        assertTrue(forms.size > 1, forms.toString())
        val (form, size) = forms.drop(1).firstNotNullOf { Regex("`(\\w+)`.*?(\\dx1)").find(it) }.destructured
        val (cols, rows) = size.split("x")
        return """{"kind":"clock","form":"$form","col":0,"row":0,"cols":$cols,"rows":$rows}"""
    }

    @Test
    fun theGuideOfACardNamesItsIdAndTheKindsOnOffer() {
        val guide = answer("card_guide", """{"id":"c1"}""").text

        assertTrue("This card is `c1`" in guide, guide)
        assertTrue(builtinKinds() in guide, guide)
        assertTrue("No card `zz`" in answer("card_guide", """{"id":"zz"}""").text)
    }

    @Test
    fun aTilePutIntoACardIsDrawnAndKeptWithTheCardOnly() {
        val put = putMain()

        assertTrue("Put tile c1-main for card c1, 4x2" in put.text, put.text)
        assertNotNull(put.png)
        assertEquals(emptyList(), account.value!!.tileVersions("c1-main"))
        val listed = answer("tile_list", """{"id":"c1"}""").text
        assertTrue("Put and not stored in the card yet: c1-main 4x2" in listed, listed)
    }

    @Test
    fun theLayoutOfAStoredCardGoesBackIntoCardPutUnchanged() {
        putMain()
        val stored = putCard(otherClock(), MAIN)
        assertTrue("Stored card c1" in stored, stored)
        val layout = account.value!!.saved_cards.getValue("c1").layout

        val listed = answer("tile_list", """{"id":"c1"}""").text
        assertTrue("Put and not stored" !in listed, listed)
        val line = listed.substringAfter(LAYOUT_HEAD).lineSequence().first()
        val again = answer("card_put", """{"id":"c1",${line.removePrefix("{")}""").text

        assertTrue("Stored card c1" in again, again)
        assertEquals(layout, account.value!!.saved_cards.getValue("c1").layout)
        assertNotEquals(emptyList(), layout!!.row.single().forms)
    }

    @Test
    fun aRefusedCardLeavesItsReasonOnTheRequest() {
        val refused = putCard("", MAIN)

        assertTrue("Not stored" in refused, refused)
        val problem = account.value!!.tile_wishes.getValue("c1").problem
        assertTrue("the row is empty" in problem, problem)
        assertEquals(null, account.value!!.saved_cards["c1"])
    }

    @Test
    fun theIdOfACardTakesNoTileOfItsOwn() {
        val put = answer("tile_put", """{"id":"c1","code":$code}""")

        assertEquals("true", put.result.getValue("isError").toString(), put.text)
        assertEquals(emptyList(), account.value!!.tileVersions("c1"))
    }

    @Test
    fun anAgentAtWorkOnAWithdrawnCardIsToldItWasTakenBack() {
        answer("tile_wishes", "{}")
        runBlocking { bench.stop("c1") }

        val tile = putMain().text
        val card = putCard(otherClock(), MAIN)
        val next = answer("tile_wishes", """{"wait":true}""").text

        assertTrue("took back the request for card c1" in tile, tile)
        assertTrue("took back the request for card c1" in card, card)
        assertTrue("took back the request for c1." in next, next)
    }
}
