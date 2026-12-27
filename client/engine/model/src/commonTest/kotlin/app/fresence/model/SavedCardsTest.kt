package app.fresence.model

import app.fresence.protocol.SAVED_CARDS_MAX
import app.fresence.protocol.SAVED_CARD_MAX_BYTES
import app.fresence.protocol.SAVED_CARD_TILES_MAX
import fresence.content.v1.Card
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import fresence.content.v1.TileProgram
import fresence.content.v1.TileState
import fresence.content.v1.TileWish
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class SavedCardsTest {
    private val now = Instant.parse("2026-12-27T12:00:00Z")
    private val kept = KeptCard("mine", "My card")
    private val tower = TileProgram(name = "Tower", code = "tower")
    private val ramen = TileProgram(name = "Ramen", code = "ramen")
    private val cups = TileProgram(name = "Cups", code = "cups")

    private fun shows(vararg tiles: String, text: String = "hi") = Layout(
        row = listOf(Widget(id = "r", text = TextTile(text = text))),
        detail = tiles.map { Widget(id = "w$it", scene = SceneTile(ref = ElementRef(element = "tile_$it"))) },
    )

    private val tokyo = SavedCard(name = "Tokyo", layout = shows("tower"), tiles = mapOf("tower" to tower))
    private val noodles = SavedCard(name = "Noodles", layout = shows("ramen"), tiles = mapOf("ramen" to ramen))

    private fun account(shown: Layout, tiles: Map<String, TileProgram> = emptyMap(), vararg saved: Pair<String, SavedCard>) =
        AccountContent(main_card = Card(layout = shown), tiles = tiles, saved_cards = saved.toMap())

    @Test
    fun aCardThatIsInNoSetIsKeptWithItsTilesBeforeAnotherTakesItsPlace() {
        val shown = shows("cups")
        val after = account(shown, mapOf("cups" to cups), "tokyo" to tokyo).bringing("tokyo", shown, kept, now)

        val mine = after.saved_cards.getValue("mine")
        assertEquals("My card", mine.name)
        assertEquals(shown, mine.layout)
        assertEquals(mapOf("cups" to cups), mine.tiles)
        assertEquals(mapOf("tower" to tower), after.tiles)
    }

    @Test
    fun aCardThatIsASetAlreadyIsNotKeptTwice() {
        val shown = noodles.layout!!.let { it.copy(detail = it.detail.map { tile -> tile.copy(id = "another") }) }
        val after = account(shown, mapOf("ramen" to ramen), "tokyo" to tokyo, "noodles" to noodles).bringing("tokyo", shown, kept, now)

        assertEquals(setOf("tokyo", "noodles"), after.saved_cards.keys)
        assertEquals(setOf("tower"), after.tiles.keys)
    }

    @Test
    fun anEmptyCardIsNotKept() {
        assertEquals(setOf("tokyo"), account(Layout(), emptyMap(), "tokyo" to tokyo).bringing("tokyo", Layout(), kept, now).saved_cards.keys)
    }

    @Test
    fun aTileOnTheCardOfARoomStaysWhenTheMainCardChanges() {
        val shown = noodles.layout!!
        val before = account(shown, mapOf("ramen" to ramen), "tokyo" to tokyo, "noodles" to noodles)
            .copy(room_cards = mapOf("aa" to Card(layout = shows("ramen", text = "room"))))

        assertEquals(setOf("ramen", "tower"), before.bringing("tokyo", shown, kept, now).tiles.keys)
    }

    @Test
    fun whatTheUserSetOnATileComesBackWithTheCard() {
        val tuned = ramen.copy(tone = "blue")
        val shown = noodles.layout!!
        val away = account(shown, mapOf("ramen" to tuned), "tokyo" to tokyo, "noodles" to noodles).bringing("tokyo", shown, kept, now)
        val back = away.copy(main_card = Card(layout = tokyo.layout)).bringing("noodles", tokyo.layout!!, kept, now)

        assertEquals(tuned, back.tiles.getValue("ramen"))
    }

    @Test
    fun usingACardAgainShowsWhatTheAgentChangedInIt() {
        val changed = tower.copy(code = "taller tower")
        val shown = tokyo.layout!!
        val after = account(shown, mapOf("tower" to tower), "tokyo" to tokyo.copy(tiles = mapOf("tower" to changed))).bringing("tokyo", shown, kept, now)

        assertEquals(changed, after.tiles.getValue("tower"))
    }

    @Test
    fun takingACardBackReturnsTheTilesThatWereThere() {
        val shown = shows("cups")
        val before = account(shown, mapOf("cups" to cups), "tokyo" to tokyo)
        val after = before.bringing("tokyo", shown, kept, now)

        assertEquals(before.tiles, after.takingBack(before.replacedBy("tokyo")).tiles)
    }

    @Test
    fun aCountedCupIsRememberedWhileASetHoldsItsTile() {
        val shown = shows("cups")
        val before = account(shown, mapOf("cups" to cups), "tokyo" to tokyo).copy(tile_states = mapOf("cups" to TileState()))
        val after = before.bringing("tokyo", shown, kept, now).withoutLeftovers(before)

        assertEquals(setOf("cups"), after.tile_states.keys)
        assertEquals(emptySet(), after.withoutSavedCard("mine").tile_states.keys)
    }

    @Test
    fun aDeletedCardTakesItsRequestAndLeavesTheOneOnShow() {
        val before = account(tokyo.layout!!, mapOf("tower" to tower), "tokyo" to tokyo).copy(tile_wishes = mapOf("tokyo" to TileWish(text = "at night")))
        val after = before.withoutSavedCard("tokyo")

        assertEquals(emptyMap(), after.saved_cards)
        assertEquals(emptyMap(), after.tile_wishes)
        assertEquals(mapOf("tower" to tower), after.tiles)
    }

    @Test
    fun cardsSavedOnTwoDevicesBothStay() {
        val base = AccountContent().privateBlob
        val merged = mergePrivateBlob(base, base.copy(saved_cards = mapOf("a" to tokyo)), base.copy(saved_cards = mapOf("b" to noodles)))

        assertEquals(setOf("a", "b"), merged.saved_cards.keys)
    }

    @Test
    fun eachCardIsItsOwnObject() {
        val content = AccountContent(saved_cards = mapOf("a" to tokyo, "b" to noodles))

        assertEquals(setOf("account/saved_cards/a", "account/saved_cards/b"), content.entries.keys)
        assertEquals(content.saved_cards, assembleEntries(content.entries.values).saved_cards)
    }

    @Test
    fun onlyAGrowingEditIsRefused() {
        val over = (0..SAVED_CARDS_MAX).associate { "c$it" to tokyo }
        val heavy = tokyo.copy(plan = "", tiles = (1..4).associate { "t$it" to tower.copy(code = "a".repeat(SAVED_CARD_MAX_BYTES / 4)) })
        val crowded = tokyo.copy(tiles = (0..SAVED_CARD_TILES_MAX).associate { "t$it" to tower })

        assertEquals("cards_full", tileRefusal(AccountContent(), AccountContent(saved_cards = over)))
        assertEquals("card_too_large", tileRefusal(AccountContent(), AccountContent(saved_cards = mapOf("a" to heavy))))
        assertEquals("card_too_large", tileRefusal(AccountContent(), AccountContent(saved_cards = mapOf("a" to crowded))))
        assertNull(tileRefusal(AccountContent(saved_cards = over), AccountContent(saved_cards = over - "c0")))
    }

    @Test
    fun usingACardFitsOneMessageOfTheServer() {
        assertTrue(SAVED_CARD_MAX_BYTES * 3 <= 256 * 1024)
    }
}
