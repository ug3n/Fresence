package app.fresence.model

import app.fresence.protocol.TILE_DRAFTS_MAX
import fresence.content.v1.AccountEntry
import fresence.content.v1.Card
import fresence.content.v1.CustomTile
import fresence.content.v1.ElementRef
import fresence.content.v1.FieldValue
import fresence.content.v1.Layout
import fresence.content.v1.ProgramTile
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import fresence.content.v1.TileDraft
import fresence.content.v1.TileProgram
import fresence.content.v1.TileSetup
import fresence.content.v1.TileVersion
import fresence.content.v1.Widget
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class StoredTileTest {
    private val now = Instant.parse("2027-01-01T12:00:00Z")
    private val kept = KeptCard("mine", "My card")
    private val water = CustomTile(name = "Water", request = "count my water", code = "water".encodeUtf8())
    private val bluer = water.copy(request = "make it blue", code = "bluer".encodeUtf8())
    private val goal = TileSetup(settings = mapOf("goal" to FieldValue(number = 8.0)), knobs = mapOf("wave" to FieldValue(on = true)), day_starts = 240)
    private val shown = Layout(detail = listOf(Widget(id = "w", label = "Water", program = ProgramTile(tile = "water"))))
    private val hello = Layout(row = listOf(Widget(id = "r", text = TextTile(text = "hi"))))
    private val placed = AccountContent(main_card = Card(layout = shown)).withStoredTile("water", StoredTile.New(water, goal))

    private fun stamp(digit: Char) = digit.toString().repeat(16)

    private fun AccountContent.put(tile: CustomTile, digit: Char, at: Int = 0, replaces: Int? = null) =
        withVersion("water", NewVersion(StoredTile.New(tile), "", (now + at.seconds).toWire(), stamp(digit)), replaces)

    private fun AccountContent.numbered() = heldVersions("water").map { it.number to it.stored }

    private fun AccountContent.restarted() = assembleEntries(entries.values.map { AccountEntry.ADAPTER.decode(AccountEntry.ADAPTER.encode(it)) })

    private fun bothWays(base: AccountContent, one: AccountContent, other: AccountContent): AccountContent {
        val merged = mergeContent(base, one, other)
        assertEquals(merged, mergeContent(base, other, one))
        return merged
    }

    @Test
    fun `a tile added on each of two devices is there on both`() {
        val one = AccountContent().withStoredTile("water", StoredTile.New(water, goal))
        val other = AccountContent().withStoredTile("sun", StoredTile.New(bluer))

        assertEquals(
            mapOf("water" to StoredTile.New(water, goal), "sun" to StoredTile.New(bluer)),
            bothWays(AccountContent(), one, other).storedTiles,
        )
    }

    @Test
    fun `a new program of one device keeps the goal another set meanwhile`() {
        val wider = goal.copy(settings = mapOf("goal" to FieldValue(number = 10.0)))
        val programmed = placed.withStoredTile("water", StoredTile.New(bluer, goal))

        assertEquals(StoredTile.New(bluer, wider), bothWays(placed, programmed, placed.copy(tile_setups = mapOf("water" to wider))).storedTile("water"))
    }

    @Test
    fun `a tile removed on one device stays removed over an edit of another`() {
        val before = placed.put(water, 'a')
        val removed = before.copy(custom_tiles = emptyMap()).withoutLeftovers(before)
        val edited = before.withStoredTile("water", StoredTile.New(bluer, goal))

        val merged = bothWays(before, removed, edited)

        assertEquals(emptyMap(), merged.storedTiles)
        assertEquals(emptyList(), merged.heldVersions("water"))
        assertEquals(emptyMap(), merged.tile_setups)
    }

    @Test
    fun `versions two devices put under one number both stay and are told apart`() {
        val first = AccountContent().put(water, 'a')
        val merged = bothWays(first, first.put(bluer, 'c', at = 1), first.put(water.copy(name = "Cups"), 'b', at = 2))

        assertEquals(
            listOf(1 to StoredTile.New(water), 2 to StoredTile.New(bluer), 3 to StoredTile.New(water.copy(name = "Cups"))),
            merged.numbered(),
        )
        assertEquals(4, merged.put(bluer, 'd', at = 3).heldVersions("water").last().number)
    }

    @Test
    fun `the program the setup and the versions survive a restart`() {
        val held = placed.put(water, 'a').put(bluer, 'b', at = 1)

        assertEquals(held, held.restarted())
        assertEquals(held.numbered(), held.restarted().numbered())
    }

    @Test
    fun `versions of both formats count on and a rewritten one keeps its number`() {
        val old = TileProgram(name = "Water", request = "count my cups", code = "old")
        val held = AccountContent().withDraft("water", draft(old)).put(water, 'a', at = 1)

        assertEquals(listOf(1 to StoredTile.Old(old), 2 to StoredTile.New(water)), held.numbered())
        assertEquals("count my cups\ncount my water", held.ownerWords("water"))
        assertEquals(listOf(1 to StoredTile.Old(old), 2 to StoredTile.New(bluer)), held.put(bluer, 'b', replaces = 2).numbered())
        assertEquals(listOf(1 to StoredTile.New(bluer), 2 to StoredTile.New(water)), held.put(bluer, 'b', replaces = 1).numbered())
    }

    @Test
    fun `the oldest versions of both formats make room together`() {
        val old = AccountContent().withDraft("water", draft(TileProgram(code = "old")))
        val full = (1..TILE_DRAFTS_MAX).fold(old) { held, at ->
            held.withVersion("sun", NewVersion(StoredTile.New(water.copy(name = "$at")), "", (now + at.seconds).toWire(), "$at".padStart(16, '0')))
        }

        assertEquals(TILE_DRAFTS_MAX, full.tile_drafts.size + full.tile_versions.size)
        assertEquals(emptyList(), full.heldVersions("water"))
    }

    @Test
    fun `a tile put away with its card comes back with its setup`() {
        val away = placed.bringing(hello, null, shown, kept, now).content

        assertEquals(emptyMap(), away.storedTiles)
        assertEquals(mapOf("water" to StoredTile.New(water, goal)), away.saved_cards.getValue("mine").storedTiles)
        assertEquals(StoredTile.New(water, goal), away.restarted().bringing("mine", null, hello, KeptCard("other", "Other"), now).content.storedTile("water"))
    }

    @Test
    fun `a card on show that holds an older program of a tile brings a copy beside the one of another room`() {
        val set = placed.keeping(kept, shown, now)
        val later = set.copy(room_cards = mapOf("aa" to Card(layout = shown))).withStoredTile("water", StoredTile.New(bluer, goal))

        val brought = later.bringing("mine", null, null, KeptCard("other", "Other"), now)

        val copy = brought.layout.customTiles.single()
        assertEquals("water", copy.tileOrigin)
        assertEquals(mapOf("water" to StoredTile.New(bluer, goal), copy to StoredTile.New(water, goal)), brought.content.storedTiles)
        assertEquals(later.storedTiles, brought.content.takingBack(brought.replaced, left = later).storedTiles)
    }

    @Test
    fun `a version of the other format takes the place of the tile in the account on the cards and in the sets`() {
        val old = TileProgram(name = "Water", code = "old")
        val scene = Layout(detail = listOf(Widget(id = "w", scene = SceneTile(ref = ElementRef(element = "tile_water")))))
        val before = AccountContent(main_card = Card(layout = scene), tiles = mapOf("water" to old)).keeping(kept, scene, now)
        fun AccountContent.placing(next: StoredTile, name: String?) = TileRebinding("water", next, TileReads.ANY, ByteString.EMPTY, null, programName = name)
            .onEveryCard(writtenToSets("water", storedTile("water"), next).withStoredTile("water", next))

        val moved = before.placing(StoredTile.New(water, goal), "Water")
        val back = moved.placing(StoredTile.Old(old), null)

        assertEquals(mapOf("water" to StoredTile.New(water, goal)), moved.storedTiles)
        assertEquals(emptyMap(), moved.tiles)
        assertEquals(listOf(shown, shown), listOf(moved.main_card?.layout, moved.saved_cards.getValue("mine").layout))
        assertEquals(mapOf("water" to StoredTile.New(water, goal)), moved.saved_cards.getValue("mine").storedTiles)
        assertEquals(mapOf("water" to StoredTile.Old(old)), back.storedTiles)
        assertEquals(mapOf("water" to goal), back.tile_setups)
        assertEquals(listOf(scene, scene), listOf(back.main_card?.layout, back.saved_cards.getValue("mine").layout))
    }

    @Test
    fun `a colour set on one device joins a correction of the saved card on another`() {
        val base = placed.keeping(kept, shown, now).saved_cards.getValue("mine")
        val coloured = base.withStoredTiles(mapOf("water" to StoredTile.New(water.copy(tone = "blue"), goal)))
        val corrected = base.withStoredTiles(mapOf("water" to StoredTile.New(bluer, goal))).copy(corrected = true)
        val both = mapOf("water" to StoredTile.New(bluer.copy(tone = "blue"), goal))

        assertEquals(both, mergeSavedCard(base, coloured, corrected).storedTiles)
        assertEquals(both, mergeSavedCard(base, corrected, coloured).storedTiles)
    }

    @Test
    fun `an old tile is a placed program of the old format that is no look and has no newer format`() {
        fun held(source: String) = AccountContent(tiles = mapOf("cups" to TileProgram(code = "tile({})", source = source)))
        val plain = held("source({ shell: 'look: now' });")

        assertEquals(listOf(true, true), listOf(plain, held("")).map { it.isOldTile("cups") })
        val looks = listOf("source({ look: 'battery' });", "source({\n  \"look\": \"media\",\n});", "source( {look:'air'} )")
        assertEquals(listOf(false, false, false), looks.map { held(it).isOldTile("cups") })
        assertEquals(false, plain.isOldTile("water"))
        assertEquals(false, plain.copy(custom_tiles = mapOf("cups" to water)).isOldTile("cups"))
        val remade = mapOf("cups/2" to TileVersion(number = 2, tile = water))
        assertEquals(false, plain.copy(tile_versions = remade).isOldTile("cups"))
    }

    private fun draft(program: TileProgram) = TileDraft(program = program, put_at = now.toWire())
}
