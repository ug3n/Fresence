package app.fresence.model

import app.fresence.protocol.SAVED_CARDS_MAX
import app.fresence.protocol.SAVED_CARD_MAX_BYTES
import app.fresence.protocol.SAVED_CARD_TILES_MAX
import app.fresence.protocol.TILE_CODE_MAX_BYTES
import app.fresence.protocol.TILE_PROGRAMS_MAX
import app.fresence.protocol.TILE_PROGRAM_MAX_BYTES
import fresence.content.v1.AccountEntry
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.ProgramTile
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import fresence.content.v1.TileProgram
import fresence.content.v1.TileState
import fresence.content.v1.TileWish
import fresence.content.v1.Widget
import okio.ByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

// MaxMessageBytes of the server.
private const val SERVER_MESSAGE_MAX_BYTES = 320 * 1024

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
        val after = account(shown, mapOf("cups" to cups), "tokyo" to tokyo).use("tokyo", shown)

        val mine = after.saved_cards.getValue("mine")
        assertEquals("My card", mine.name)
        assertEquals(shown, mine.layout)
        assertEquals(mapOf("cups" to cups), mine.tiles)
        assertEquals(mapOf("tower" to tower), after.tiles)
    }

    @Test
    fun theStyleOfACardStaysWithItWhenItIsPutAwayAndBroughtBack() {
        val shown = shows("cups").copy(style = "material@1")
        val styled = tokyo.copy(layout = tokyo.layout!!.copy(style = "material@1"))

        val brought = account(shows("cups"), mapOf("cups" to cups), "tokyo" to styled).bringing("tokyo", null, shown, kept, now)

        assertEquals("material@1", brought.layout.style)
        assertEquals("material@1", brought.content.saved_cards.getValue("mine").layout?.style)
    }

    @Test
    fun aCardThatIsASetAlreadyIsNotKeptTwice() {
        val shown = noodles.layout!!.let { it.copy(detail = it.detail.map { tile -> tile.copy(id = "another") }) }
        val after = account(shown, mapOf("ramen" to ramen), "tokyo" to tokyo, "noodles" to noodles).use("tokyo", shown)

        assertEquals(setOf("tokyo", "noodles"), after.saved_cards.keys)
        assertEquals(setOf("tower"), after.tiles.keys)
    }

    @Test
    fun anEmptyCardIsNotKept() {
        assertEquals(setOf("tokyo"), account(Layout(), emptyMap(), "tokyo" to tokyo).use("tokyo", Layout()).saved_cards.keys)
    }

    @Test
    fun aTileOnTheCardOfARoomStaysWhenTheMainCardChanges() {
        val shown = noodles.layout!!
        val before = account(shown, mapOf("ramen" to ramen), "tokyo" to tokyo, "noodles" to noodles)
            .copy(room_cards = mapOf("aa" to Card(layout = shows("ramen", text = "room"))))

        assertEquals(setOf("ramen", "tower"), before.use("tokyo", shown).tiles.keys)
    }

    @Test
    fun whatTheUserSetOnATileComesBackWithTheCard() {
        val tuned = ramen.copy(tone = "blue")
        val shown = noodles.layout!!
        val away = account(shown, mapOf("ramen" to tuned), "tokyo" to tokyo, "noodles" to noodles).use("tokyo", shown)
        val back = away.copy(main_card = Card(layout = tokyo.layout)).use("noodles", tokyo.layout!!)

        assertEquals(tuned, back.tiles.getValue("ramen"))
    }

    @Test
    fun usingACardAgainShowsWhatTheAgentChangedInIt() {
        val changed = tower.copy(code = "taller tower")
        val shown = tokyo.layout!!
        val after = account(shown, mapOf("tower" to tower), "tokyo" to tokyo.copy(tiles = mapOf("tower" to changed))).use("tokyo", shown)

        assertEquals(changed, after.tiles.getValue("tower"))
    }

    @Test
    fun takingACardBackReturnsTheTilesThatWereThere() {
        val shown = shows("cups")
        val before = account(shown, mapOf("cups" to cups), "tokyo" to tokyo)
        val after = before.use("tokyo", shown)

        val brought = before.bringing("tokyo", null, shown, kept, now)
        val later = brought.content.copy(tiles = brought.content.tiles + ("new" to cups))

        assertEquals(mapOf("cups" to cups), after.copy(tiles = before.tiles).tiles)
        assertEquals(before.tiles + ("new" to cups), later.takingBack(brought.replaced).tiles)
    }

    @Test
    fun aCountedCupIsRememberedWhileASetHoldsItsTile() {
        val shown = shows("cups")
        val before = account(shown, mapOf("cups" to cups), "tokyo" to tokyo).copy(tile_states = mapOf("cups" to TileState()))
        val after = before.use("tokyo", shown).withoutLeftovers(before)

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

    private val room = RoomId(ByteString.of(0xaa.toByte()))

    private fun AccountContent.use(card: String, shown: Layout?, room: RoomId? = null) = bringing(card, room, shown, kept, now).content

    private fun AccountContent.showing(layout: Layout, room: RoomId? = null) =
        if (room == null) copy(main_card = Card(layout = layout)) else copy(room_cards = room_cards + (room.bytes.hex() to Card(layout = layout)))

    private val taller = tower.copy(code = "taller tower")
    private val corrected = tokyo.copy(tiles = mapOf("tower" to taller), used = tokyo.layout)

    @Test
    fun aRoomThatInheritsReplacesNothingOfTheMainCard() {
        val before = account(noodles.layout!!, mapOf("ramen" to ramen), "tokyo" to tokyo, "noodles" to noodles)
        val after = before.use("tokyo", null, room)

        assertEquals(setOf("ramen", "tower"), after.tiles.keys)
        assertEquals(setOf("tokyo", "noodles"), after.saved_cards.keys)
    }

    @Test
    fun aCardOfTwelveTilesIsKeptAndAnotherOfTwelveComesIn() {
        val mine = (1..12).associate { "m$it" to cups.copy(code = "m$it") }
        val theirs = (1..12).associate { "t$it" to tower.copy(code = "t$it") }
        val shown = shows(*mine.keys.toTypedArray())
        val big = SavedCard(name = "Big", layout = shows(*theirs.keys.toTypedArray()), tiles = theirs)
        val before = account(shown, mine, "big" to big)
        val after = before.use("big", shown)

        assertEquals(mine, after.saved_cards.getValue("mine").tiles)
        assertEquals(theirs, after.tiles)
        assertNull(tileRefusal(before, after))
    }

    @Test
    fun tilesOfSavedCardsDoNotFillTheTwelveOfTheAccount() {
        val loose = (1..TILE_PROGRAMS_MAX).associate { "l$it" to cups }
        val before = AccountContent(tiles = loose, saved_cards = mapOf("tokyo" to tokyo))

        assertNull(tileRefusal(before, before.copy(tiles = loose + ("tower" to tower))))
        assertEquals("tiles_full", tileRefusal(before, before.copy(tiles = loose + ("one more" to tower))))
    }

    @Test
    fun atTwentyFourSetsACardThatNeedsKeepingIsRefusedAndASavedOneIsNot() {
        val sets = (1..SAVED_CARDS_MAX).associate { "c$it" to tokyo }
        val byHand = account(shows("cups"), mapOf("cups" to cups)).copy(saved_cards = sets)
        val saved = account(tokyo.layout!!, mapOf("tower" to tower)).copy(saved_cards = sets)

        assertEquals("cards_full", tileRefusal(byHand, byHand.use("c1", shows("cups"))))
        assertNull(tileRefusal(saved, saved.use("c1", tokyo.layout)))
    }

    @Test
    fun aCorrectionOfTheCardOnShowReplacesItAndKeepsWhatTheUserSet() {
        val shown = tokyo.layout!!
        val before = account(shown, mapOf("tower" to tower.copy(tone = "blue")), "tokyo" to corrected.copy(layout = shows("tower", text = "new")))
        val brought = before.bringing("tokyo", null, shown, kept, now)

        assertEquals(setOf("tokyo"), brought.content.saved_cards.keys)
        assertEquals(taller.copy(tone = "blue"), brought.content.tiles.getValue("tower"))
        assertEquals(shows("tower", text = "new"), brought.layout)
        assertEquals(brought.layout, brought.content.saved_cards.getValue("tokyo").used)
        assertEquals(before.tiles, brought.content.takingBack(brought.replaced).tiles)
    }

    @Test
    fun aCardWithTilesNotBroughtYetIsStillOfItsSet() {
        val shown = shows("tower")
        val moved = corrected.copy(layout = shows("tower", "ramen"), used = shown)

        assertEquals("tokyo", account(shown, emptyMap(), "tokyo" to moved).savedAs(shown))
    }

    @Test
    fun aCorrectedSetUsedInARoomLeavesTheMainCardAsItWas() {
        val shown = tokyo.layout!!
        val before = account(shown, mapOf("tower" to tower), "tokyo" to corrected)
        val brought = before.bringing("tokyo", room, null, kept, now)
        val copy = brought.layout.customTiles.single()

        assertEquals("tower", copy.tileOrigin)
        assertEquals(mapOf("tower" to tower, copy to taller), brought.content.tiles)
        assertEquals(brought.layout, brought.content.saved_cards.getValue("tokyo").used)
        assertEquals(setOf("tower"), brought.content.saved_cards.getValue("tokyo").tiles.keys)

        val both = brought.content.showing(brought.layout, room)
        assertNull(tileRefusal(before, both))
        val onMain = both.use("tokyo", shown)
        assertEquals(setOf("tokyo"), onMain.saved_cards.keys)
        assertEquals(taller, onMain.tiles.getValue("tower"))

        val left = onMain.showing(shown).copy(saved_cards = onMain.saved_cards + ("noodles" to noodles)).use("noodles", brought.layout, room)
        assertEquals(setOf("tokyo", "noodles"), left.saved_cards.keys)
        assertEquals(setOf("tower", "ramen"), left.tiles.keys)
    }

    @Test
    fun aTileThatComesInAsACopyRemembersWhatItsOriginDid() {
        val counted = TileState(acted_at = now.toWire())
        val before = account(tokyo.layout!!, mapOf("tower" to tower), "tokyo" to corrected).copy(tile_states = mapOf("tower" to counted))
        val brought = before.bringing("tokyo", room, null, kept, now)
        val copy = brought.layout.customTiles.single()

        assertEquals(mapOf("tower" to counted, copy to counted), brought.content.tile_states)

        val since = TileState(acted_at = (now + 1.minutes).toWire())
        val again = brought.content.copy(tile_states = brought.content.tile_states + (copy to since)).bringing("tokyo", room, null, kept, now)
        assertEquals(since, again.content.tile_states.getValue(copy))
    }

    @Test
    fun aProgramWidgetThatComesInAsACopyNamesTheCopy() {
        val shown = Layout(detail = listOf(Widget(id = "w", label = "Tower", program = ProgramTile(tile = "tower"))))
        val saved = corrected.copy(layout = shown)
        val brought = account(shown, mapOf("tower" to tower), "tokyo" to saved).bringing("tokyo", room, null, kept, now)
        val copy = (brought.content.tiles.keys - "tower").single()

        assertEquals(listOf(Widget(id = "w", label = "Tower", program = ProgramTile(tile = copy))), brought.layout.detail)
        assertEquals(setOf(copy), brought.layout.customTiles)
    }

    @Test
    fun aSettingChangedOnOneDeviceKeepsTheCorrectionOfAnother() {
        val tuned = tokyo.copy(tiles = mapOf("tower" to tower.copy(tone = "blue")))
        val expected = corrected.copy(tiles = mapOf("tower" to taller.copy(tone = "blue")))

        assertEquals(expected, mergeSavedCard(tokyo, tuned, corrected))
        assertEquals(expected, mergeSavedCard(tokyo, corrected, tuned))
    }

    @Test
    fun aLiveTileOfEqualCodeKeepsItsSettings() {
        val tuned = ramen.copy(tone = "blue")
        val before = account(shows("tower"), mapOf("tower" to tower), "tokyo" to tokyo, "noodles" to noodles)
            .copy(tiles = mapOf("tower" to tower, "ramen" to tuned), room_cards = mapOf("aa" to Card(layout = shows("ramen"))))

        assertEquals(tuned, before.use("noodles", tokyo.layout).tiles.getValue("ramen"))
    }

    @Test
    fun runTwiceTheSecondTimeOverItsOwnResultNothingChanges() {
        val shown = shows("cups")
        val before = account(shown, mapOf("cups" to cups), "tokyo" to tokyo)
        val first = before.bringing("tokyo", null, shown, kept, now)
        val second = first.content.showing(first.layout).bringing("tokyo", null, shown, kept, now)

        assertEquals(first.layout, second.layout)
        assertEquals(first.content.saved_cards, second.content.saved_cards)
        assertEquals(first.content.tiles, second.content.tiles)
    }

    @Test
    fun aRefOfADeviceThatLeftTheAccountIsBoundAgain() {
        val gone = ByteString.of(1)
        val here = ByteString.of(2)
        val layout = Layout(detail = listOf(Widget(scene = SceneTile(ref = ElementRef(element = "tile_tower", device = gone)))))
        val before = AccountContent(devices = listOf(Device(device_id = here)), saved_cards = mapOf("tokyo" to tokyo.copy(layout = layout)))
        val after = before.bringing("tokyo", null, null, kept, now) { here }

        assertEquals(here, after.layout.detail.single().scene?.ref?.device)
        assertEquals("tokyo", after.content.savedAs(layout))
    }

    @Test
    fun aRenameAndACorrectionOfOneCardBothStay() {
        val renamed = tokyo.copy(name = "Night")
        val merged = mergeSavedCard(tokyo, renamed, corrected)

        assertEquals("Night", merged.name)
        assertEquals(corrected.tiles, merged.tiles)
        assertEquals(merged, mergeSavedCard(tokyo, corrected, renamed))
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
    fun aSavedCardOfTheLargestProgramsFitsOneMessageOfTheServer() {
        val program = TileProgram(code = "a".repeat(TILE_CODE_MAX_BYTES), request = "r".repeat(TILE_PROGRAM_MAX_BYTES - TILE_CODE_MAX_BYTES - 16))
        val tiles = (1..SAVED_CARD_TILES_MAX).associate { "card-tile-$it" to program }
        val layout = shows(*tiles.keys.toTypedArray())
        val card = SavedCard(name = "n".repeat(40), layout = layout, used = layout, tiles = tiles, plan = "p".repeat(2000))
        val content = AccountContent(saved_cards = mapOf("a" to card))

        assertNull(tileRefusal(AccountContent(), content))
        assertTrue(AccountEntry.ADAPTER.encodedSize(content.entries.values.single()) < SERVER_MESSAGE_MAX_BYTES - 16 * 1024)
    }
}
