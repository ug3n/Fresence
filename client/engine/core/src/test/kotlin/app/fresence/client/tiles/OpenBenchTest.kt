package app.fresence.client.tiles

import app.fresence.model.savedAs
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.TileSize
import app.fresence.model.tileVersions
import app.fresence.protocol.SAVED_CARDS_MAX
import fresence.content.v1.Card
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.ZERO
import kotlin.time.Duration.Companion.seconds

private const val CUPS = "tile({ name: \"Cups\", sample: {}, render: () => ({ plate: \"#000000\", nodes: [] }) });"
private const val RUN = "run"
private const val ASKED = "r1"
private val onShow = Layout(
    detail = listOf(Widget(id = "w", place = Place(cols = 1, rows = 1), scene = SceneTile(ref = ElementRef(element = "tile_cups")))),
)

private class OpenWork(val scope: TestScope) {
    val held = Workbench(scope)
    val bench = held.bench
    val account get() = held.account.value!!
    val wishes get() = account.tile_wishes

    init {
        held.account.update { it!!.copy(main_card = Card(layout = onShow), tiles = mapOf("cups" to TileProgram(code = CUPS, tone = "green"))) }
    }

    suspend fun ask(over: Layout? = onShow, request: String = ASKED) {
        bench.open.ask(request, "bigger cups", over, "My card", CardMakeup.OWN)
        scope.advanceTimeBy(1.seconds)
    }

    suspend fun taken(): TileTaken = checkNotNull(bench.take(ASKED, RUN))

    suspend fun name(kind: RequestKind, taken: TileTaken? = null) = bench.open.name(ASKED, kind, RUN, taken)

    suspend fun named(kind: RequestKind, taken: TileTaken? = null) = assertIs<KindNamed.Named>(name(kind, taken)).wish

    fun save(vararg ids: String, layout: Layout? = null) = held.account.update {
        it!!.copy(saved_cards = it.saved_cards + ids.associateWith { id -> SavedCard(name = id, layout = layout) })
    }
}

class OpenBenchTest {
    @Test
    fun aRequestNamedATileBecomesAnOrdinaryTileWish() = runTest {
        val work = OpenWork(this)
        work.ask()
        assertTrue(work.bench.wishes(ZERO, RUN).single().open)

        assertEquals(TileWishHeld(ASKED, "bigger cups"), work.named(RequestKind.TILE))

        assertIs<TilePut.Added>(work.bench.put(ASKED, CUPS, session = RUN))
        assertEquals(1, work.account.tileVersions(ASKED).size)
        assertTrue(work.account.saved_cards.isEmpty())
    }

    @Test
    fun aRequestNamedACardBecomesACardRequestOfThePickedMakeup() = runTest {
        val work = OpenWork(this)
        work.ask()

        assertEquals(TileWishHeld(ASKED, "bigger cups", card = CardMakeup.OWN), work.named(RequestKind.CARD))

        assertIs<TilePut.Added>(work.bench.cards.putTile(ASKED, "main", TileSize(1, 1), CUPS, session = RUN))
        assertNull(work.bench.cards.request(ASKED)?.saved)
    }

    @Test
    fun aRequestNamedAChangeBecomesTheCorrectionOfTheSetOnShow() = runTest {
        val work = OpenWork(this)
        work.save("c1", layout = onShow)
        work.ask()

        assertEquals("c1", work.named(RequestKind.CHANGE).tile)

        assertEquals(setOf("c1"), work.wishes.keys)
        assertEquals(setOf("c1"), work.account.saved_cards.keys)
        assertEquals("bigger cups", work.bench.cards.request("c1")?.wish?.text)
    }

    @Test
    fun aChangeOfACardThatIsNoOwnSetKeepsItAsASetAndLeavesTheCardOnShow() = runTest {
        val work = OpenWork(this)
        val before = work.account
        work.ask()

        val set = work.named(RequestKind.CHANGE).tile

        val kept = work.account.saved_cards.getValue(set)
        assertEquals("My card", kept.name)
        assertEquals(onShow, kept.layout)
        assertEquals("green", kept.tiles.getValue("cups").tone)
        assertEquals(set, work.account.savedAs(onShow))
        assertEquals(before.main_card, work.account.main_card)
        assertEquals(before.tiles, work.account.tiles)
    }

    @Test
    fun theKindIsNamedOnceUnderEitherId() = runTest {
        val work = OpenWork(this)
        work.ask()
        val taken = work.taken()
        val set = work.named(RequestKind.CHANGE, taken).tile
        val after = work.account

        assertFalse(assertIs<KindNamed.Refused>(work.name(RequestKind.TILE, taken)).takenBack)
        assertIs<KindNamed.Refused>(work.name(RequestKind.TILE))
        assertIs<KindNamed.Refused>(work.bench.open.name(set, RequestKind.CARD, RUN))

        assertEquals(after, work.account)
    }

    @Test
    fun nothingIsStoredBeforeTheKindIsNamed() = runTest {
        val work = OpenWork(this)
        work.ask()
        val taken = work.taken()

        val refused = listOf(
            assertIs<TilePut.Refused>(work.bench.put(taken, CUPS)).reason,
            assertIs<TilePut.Refused>(work.bench.put(ASKED, CUPS, session = RUN)).reason,
            assertIs<TilePut.Refused>(work.bench.paste(ASKED, CUPS, null)).reason,
            assertIs<TilePut.Refused>(work.bench.cards.putTile(ASKED, "main", TileSize(1, 1), CUPS, session = RUN)).reason,
            assertIs<CardStored.Refused>(work.bench.cards.store(ASKED, "Tea", "", onShow, RUN)).reason,
        )

        refused.forEach { assertTrue("request_kind" in it, it) }
        assertTrue(work.account.tile_drafts.isEmpty() && work.account.saved_cards.isEmpty())
    }

    @Test
    fun aRunFollowsItsRequestToTheCardItChanges() = runTest {
        val work = OpenWork(this)
        work.ask()
        val taken = work.taken()

        val set = work.named(RequestKind.CHANGE, taken).tile

        assertEquals(set, work.bench.asked(taken)?.tile)
        assertEquals(emptyList(), work.bench.takenBack(RUN))
        assertIs<TilePut.Added>(work.bench.cards.putTile(set, "main", TileSize(1, 1), CUPS, session = RUN, taken = taken))
        work.bench.left(RUN)
        assertNull(work.wishes.getValue(set).taken_at)
    }

    @Test
    fun aRequestLeftBeforeItsKindIsNamedStaysOpenForTheNextRun() = runTest {
        val work = OpenWork(this)
        work.ask()
        work.taken()

        work.bench.putBackOnceLoaded(ASKED)

        assertNotNull(work.wishes.getValue(ASKED).open_)
        assertTrue(assertNotNull(work.bench.asked(work.taken())).open)
    }

    @Test
    fun aRequestIsTakenBackBeforeAndAfterItsKindIsNamed() = runTest {
        val work = OpenWork(this)
        work.ask()
        val early = work.taken()
        work.bench.stop(ASKED)
        assertTrue(assertIs<KindNamed.Refused>(work.name(RequestKind.CARD, early)).takenBack)

        work.ask()
        val late = work.taken()
        work.named(RequestKind.CHANGE, late)
        work.bench.stop(ASKED)

        assertNull(work.bench.asked(late))
        assertTrue(work.wishes.isEmpty())
    }

    @Test
    fun aKindTheAccountCannotTakeLeavesTheRequestOpen() = runTest {
        val work = OpenWork(this)
        work.ask(over = null)
        assertIs<KindNamed.Refused>(work.name(RequestKind.CHANGE))
        work.ask()
        work.save(*Array(SAVED_CARDS_MAX) { "c$it" })
        val before = work.account

        assertIs<KindNamed.Refused>(work.name(RequestKind.CARD))
        assertIs<KindNamed.Refused>(work.name(RequestKind.CHANGE))

        assertEquals(before, work.account)
        work.named(RequestKind.TILE)
    }

    @Test
    fun aChangeReplacesNoOtherRequestForTheSameCard() = runTest {
        val work = OpenWork(this)
        work.save("c1", layout = onShow)
        work.bench.cards.ask("c1", "a blue plate", CardMakeup.OWN)
        work.ask()

        assertIs<KindNamed.Refused>(work.name(RequestKind.CHANGE))

        assertEquals("a blue plate", work.wishes.getValue("c1").text)
        assertNotNull(work.wishes.getValue(ASKED).open_)
    }
}
