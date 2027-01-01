package app.fresence.model

import app.fresence.protocol.TILE_CODE_MAX_BYTES
import app.fresence.protocol.TILE_DRAFTS_MAX
import app.fresence.protocol.TILE_PROGRAMS_MAX
import app.fresence.protocol.TILE_PROGRAM_MAX_BYTES
import app.fresence.protocol.TILE_STATE_MAX_BYTES
import app.fresence.protocol.TILE_WISHES_MAX
import app.fresence.protocol.TILE_WISH_MAX_CHARS
import com.squareup.wire.ofEpochSecond
import fresence.content.v1.Pack
import fresence.content.v1.TileAgentLink
import fresence.content.v1.TileDraft
import fresence.content.v1.TileProgram
import fresence.content.v1.TileState
import fresence.content.v1.TileWish
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AccountTilesTest {
    private val gpu = TileProgram(name = "GPU", code = "tile({})", living = false)
    private val cups = TileProgram(name = "Cups", code = "tile({})")

    @Test
    fun eachTileIsItsOwnObject() {
        val before = AccountContent(tiles = mapOf("gpu" to gpu, "cups" to cups))
        val after = before.copy(tiles = before.tiles + ("gpu" to gpu.copy(living = true)))

        val changed = after.entries.filter { (key, entry) -> before.entries[key] != entry }.keys

        assertEquals(setOf("account/tiles/gpu"), changed)
        assertEquals(after.tiles, assembleEntries(after.entries.values).tiles)
    }

    @Test
    fun tilesTwoDevicesEditedBothStay() {
        val base = AccountContent(tiles = mapOf("gpu" to gpu, "cups" to cups)).privateBlob
        val mine = base.copy(tiles = base.tiles + ("gpu" to gpu.copy(name = "Lava")))
        val theirs = base.copy(tiles = base.tiles - "cups")

        assertEquals(mapOf("gpu" to gpu.copy(name = "Lava")), mergePrivateBlob(base, mine, theirs).tiles)
    }

    @Test
    fun theFullSetOfTilesFitsOneMessageOfTheServer() {
        assertTrue(TILE_PROGRAMS_MAX * TILE_PROGRAM_MAX_BYTES <= 256 * 1024)
    }

    @Test
    fun onlyAGrowingEditIsRefused() {
        val code = gpu.copy(code = "a".repeat(TILE_CODE_MAX_BYTES + 1))
        val request = gpu.copy(request = "a".repeat(TILE_PROGRAM_MAX_BYTES))
        val over = (0..TILE_PROGRAMS_MAX).associate { "t$it" to gpu }

        assertEquals("tile_code_too_large", tileRefusal(AccountContent(), AccountContent(tiles = mapOf("gpu" to code))))
        assertEquals("tile_too_large", tileRefusal(AccountContent(), AccountContent(tiles = mapOf("gpu" to request))))
        assertEquals("tiles_full", tileRefusal(AccountContent(), AccountContent(tiles = over)))
        assertNull(tileRefusal(AccountContent(tiles = over), AccountContent(tiles = over + ("t0" to cups))))
        assertNull(tileRefusal(AccountContent(tiles = over), AccountContent(tiles = over - "t0")))
    }

    @Test
    fun aTapRewritesTheStateAndNotTheProgram() {
        val before = AccountContent(tiles = mapOf("cups" to cups), tile_states = mapOf("cups" to TileState(keys = mapOf("cups" to 1.0))))
        val after = before.copy(tile_states = mapOf("cups" to TileState(keys = mapOf("cups" to 2.0))))

        val changed = after.entries.filter { (key, entry) -> before.entries[key] != entry }.keys

        assertEquals(setOf("account/tile_states/cups"), changed)
        assertEquals(after.tile_states, assembleEntries(after.entries.values).tile_states)
    }

    @Test
    fun aRemovedTileTakesItsStateAndVersionsAlong() {
        val state = TileState(keys = mapOf("cups" to 1.0))
        val before = AccountContent(tiles = mapOf("gpu" to gpu, "cups" to cups), tile_states = mapOf("cups" to state, "not_here_yet" to state))
            .withDraft("cups", TileDraft(program = cups)).withDraft("gpu", TileDraft(program = gpu))

        val after = before.copy(tiles = before.tiles - "cups").withoutLeftovers(before)

        assertEquals(setOf("not_here_yet"), after.tile_states.keys)
        assertEquals(setOf("gpu/1"), after.tile_drafts.keys)
    }

    @Test
    fun aChangeOfATileThatCameWithACardKeepsWhatTheCardShows() {
        val onCard = AccountContent(tiles = mapOf("cups" to cups.copy(tone = "warm")))
        val greener = cups.copy(code = "tile({ greener })")

        val changed = onCard.withDraft("cups", TileDraft(program = greener))
        val again = changed.withDraft("cups", TileDraft(program = greener.copy(code = "tile({ greenest })")))

        assertEquals(listOf(1 to cups, 2 to greener), changed.tileVersions("cups").map { (number, draft) -> number to draft.program })
        assertEquals(listOf(1, 2, 3), again.tileVersions("cups").map { it.first })
        assertEquals(onCard.tiles, again.tiles)
    }

    private fun askedAs(vararg requests: String) = requests.foldIndexed(AccountContent()) { at, held, request ->
        held.withDraft("cups", TileDraft(program = cups.copy(request = request, code = "tile($at)"), put_at = ofEpochSecond(at.toLong(), 0)))
    }

    @Test
    fun theWordsOfATileHoldTheFirstRequestAndEveryChangeOnce() {
        val content = askedAs("count my coffee", "make it blue", "", "make it blue", " bigger digits ")
        val placed = content.copy(tiles = mapOf("cups" to cups.copy(request = "make it blue")))

        assertEquals("count my coffee\nmake it blue\nbigger digits", placed.ownerWords("cups"))
        assertEquals("steps", AccountContent(tiles = mapOf("walk" to cups.copy(request = "steps"))).ownerWords("walk"))
        assertEquals("", placed.ownerWords("gpu"))
    }

    @Test
    fun wordsTooLongForAWishKeepTheFirstRequestAndTheNewestChanges() {
        val long = "b".repeat(TILE_WISH_MAX_CHARS - 20)

        assertEquals("count my coffee\nblue", askedAs("count my coffee", long, "blue").ownerWords("cups"))
        assertEquals(TILE_WISH_MAX_CHARS, askedAs("a".repeat(TILE_WISH_MAX_CHARS), "blue").ownerWords("cups").length)
    }

    @Test
    fun theOldestVersionsMakeRoomForANewOne() {
        val versions = (1..TILE_DRAFTS_MAX + 2).toList()
        val content = versions.fold(AccountContent().withDraft("gpu", TileDraft(program = gpu, put_at = ofEpochSecond(0, 0)))) { held, at ->
            held.withDraft("cups", TileDraft(program = cups, note = "$at", put_at = ofEpochSecond(at.toLong(), 0)))
        }

        assertEquals(emptyList(), content.tileVersions("gpu"))
        assertEquals(versions.takeLast(TILE_DRAFTS_MAX).map { it to "$it" }, content.tileVersions("cups").map { (number, draft) -> number to draft.note })
        assertEquals(content.tile_drafts, assembleEntries(content.entries.values).tile_drafts)
    }

    @Test
    fun aStateOrAVersionPastItsLimitIsRefused() {
        val state = AccountContent(tile_states = mapOf("cups" to TileState(keys = mapOf("text" to "a".repeat(TILE_STATE_MAX_BYTES)))))
        val version = AccountContent().withDraft("cups", TileDraft(program = cups.copy(code = "a".repeat(TILE_CODE_MAX_BYTES + 1))))

        assertEquals("tile_state_too_large", tileRefusal(AccountContent(), state))
        assertEquals("tile_code_too_large", tileRefusal(AccountContent(), version))
        val half = "a".repeat(TILE_CODE_MAX_BYTES / 2 + 1)
        val parts = AccountContent(tiles = mapOf("gpu" to gpu.copy(code = half, source = half)))
        assertEquals("tile_code_too_large", tileRefusal(AccountContent(), parts))
        assertNull(tileRefusal(state, state))
    }

    @Test
    fun eachWishAndTheAgentLinkAreTheirOwnObjects() {
        val before = AccountContent(tile_wishes = mapOf("gpu" to TileWish(text = "lava")), tile_agent = TileAgentLink(client = "a"))
        val after = before.copy(tile_wishes = before.tile_wishes + ("cups" to TileWish(text = "cups")), tile_agent = TileAgentLink(client = "b"))

        val changed = after.entries.filter { (key, entry) -> before.entries[key] != entry }.keys
        val assembled = assembleEntries(after.entries.values)

        assertEquals(setOf("account/tile_wishes/cups", "account/tile_agent"), changed)
        assertEquals(after.tile_wishes to after.tile_agent, assembled.tile_wishes to assembled.tile_agent)
    }

    @Test
    fun wishesTwoDevicesMadeBothStayAndAStoppedOneStaysGone() {
        val base = AccountContent(tile_wishes = mapOf("gpu" to TileWish(text = "lava"), "cups" to TileWish(text = "cups"))).privateBlob
        val mine = base.copy(tile_wishes = base.tile_wishes + ("trip" to TileWish(text = "trip")))
        val theirs = base.copy(tile_wishes = base.tile_wishes - "cups")

        assertEquals(setOf("gpu", "trip"), mergePrivateBlob(base, mine, theirs).tile_wishes.keys)
    }

    @Test
    fun aWishPastItsLimitsIsRefused() {
        val long = AccountContent(tile_wishes = mapOf("gpu" to TileWish(text = "a".repeat(TILE_WISH_MAX_CHARS + 1))))
        val over = AccountContent(tile_wishes = (0..TILE_WISHES_MAX).associate { "t$it" to TileWish(text = "a") })

        assertEquals("tile_wish_too_long", tileRefusal(AccountContent(), long))
        assertEquals("tile_wishes_full", tileRefusal(AccountContent(), over))
        assertNull(tileRefusal(over, over.copy(tile_wishes = over.tile_wishes - "t0")))
    }

    @Test
    fun noCardOrPackCarriesAProgram() {
        val content = AccountContent(tiles = mapOf("gpu" to gpu.copy(code = "owner-only-7f3a")), packs = listOf(Pack(id = "p", name = "Set")))
        val shared = listOf(content.contentBlob.toString(), content.packs.toString(), content.entries.values.mapNotNull { it.content }.toString())

        assertTrue(shared.none { "owner-only-7f3a" in it })
    }
}
