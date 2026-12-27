package app.fresence.ui.factory

import app.fresence.model.ClientError
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileWishView
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import fresence.content.v1.Layout
import fresence.content.v1.SceneDrawing
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant

private val ASKED_AT = Instant.parse("2026-01-15T12:00:00Z")
private const val NEW_TILE = "steps"
private const val CARD = "c01"
private const val THEME = "Marathon"
private val AGENT = TileAgentProgram("opencode", "OpenCode", starts = true, picked = true)

private class Cards(vararg held: CustomCard) : CustomCards {
    override val cards = MutableStateFlow(held.toList())
    val asked = mutableListOf<Triple<String, String, CardMakeup>>()
    val removed = mutableListOf<String>()
    var refusal: ClientError? = null

    override fun newCustomCard() = CARD

    override suspend fun askForCard(card: String, text: String, makeup: CardMakeup) {
        refusal?.let { throw it }
        asked += Triple(card, text, makeup)
        hold(card, TileWishView.Waiting(text, ASKED_AT))
    }

    fun hold(card: String, wish: TileWishView?) = cards.update { all ->
        val held = all.firstOrNull { it.id == card } ?: CustomCard(card, "", null, CardMakeup.MIX, ASKED_AT, null, theme = wish?.text.orEmpty())
        listOf(held.copy(wish = wish)) + all.filter { it.id != card }
    }

    override fun cardDrawings(card: String): Flow<Map<String, SceneDrawing>> = flowOf(emptyMap())

    override suspend fun renameCard(card: String, name: String) = Unit

    override suspend fun removeCard(card: String) {
        removed += card
    }
}

private fun made(used: Boolean = false, name: String = "") =
    CustomCard(CARD, name, Layout(), CardMakeup.OWN, ASKED_AT, wish = null, theme = THEME, usedOrCorrected = used)

@OptIn(ExperimentalCoroutinesApi::class)
class FactoryCardStateTest : MainClockTest() {
    private fun TestScope.factory(tiles: Tiles, cards: Cards, id: String = NEW_TILE) = closing(
        FactoryState(
            tiles,
            id,
            TileSize(2, 2),
            object : Clock {
                override fun now() = ASKED_AT
            },
            cards = cards,
        ),
    ).also { runCurrent() }

    private fun computer() = Tiles(Host().also { it.found = listOf(AGENT) })

    private fun asking(state: FactoryState) = assertIs<FactoryPage.CardAsk>(state.page.value)

    private fun done(state: FactoryState) = assertIs<FactoryPage.CardDone>(state.page.value)

    @Test
    fun aCardIsAskedForWithItsThemeAndMakeup() = runTestOnMain {
        val tiles = computer()
        val cards = Cards()
        val state = factory(tiles, cards)
        state.text = THEME
        state.makeCard(true)
        state.choose(CardMakeup.OWN)
        runCurrent()
        assertNull(asking(state).wish)
        assertEquals(THEME, state.text)

        state.ask()?.await()
        runCurrent()

        assertEquals(listOf(Triple(CARD, THEME, CardMakeup.OWN)), cards.asked)
        assertEquals(emptyList(), tiles.asked)
        assertEquals(FirstWish(THEME, FactoryLine.Unclaimed), asking(state).wish)
        assertEquals("", state.text)
    }

    @Test
    fun theThemeStaysInTheFieldWhenEverySetIsTaken() = runTestOnMain {
        val cards = Cards().also { it.refusal = ClientError.Limit("cards_full", null) }
        val state = factory(computer(), cards)
        state.makeCard(true)
        state.text = THEME
        runCurrent()

        assertFailsWith<ClientError.Limit> { state.ask()?.await() }
        runCurrent()

        assertEquals(THEME, state.text)
        assertNull(asking(state).wish)
    }

    @Test
    fun theTapThatNamesAnAgentDrawsTheCard() = runTestOnMain {
        val host = Host().also { it.found = listOf(AGENT) }
        val cards = Cards()
        val state = factory(Tiles(host), cards)
        state.makeCard(true)
        state.text = THEME
        runCurrent()

        state.drawWith(AGENT)?.await()
        runCurrent()

        assertEquals(listOf(CARD to AGENT.id), host.started)
        assertEquals(FactoryLine.Drawing(AGENT.name), asking(state).wish?.line)
    }

    @Test
    fun aPhoneWithNoAgentAnywhereOffersTheConnectionAndAsksNothing() = runTestOnMain {
        val cards = Cards()
        val state = factory(Tiles(tileAgentHost = null), cards)
        state.makeCard(true)
        state.text = THEME
        runCurrent()
        assertTrue(asking(state).needsAgent)
        assertFalse(state.page.value.handsOut)

        assertNull(state.ask())
        runCurrent()

        assertIs<FactoryPage.Connecting>(state.page.value)
        assertEquals(emptyList(), cards.asked)
        assertEquals(THEME, state.text)
    }

    @Test
    fun aStoppedRequestReturnsItsThemeToTheField() = runTestOnMain {
        val tiles = computer()
        val cards = Cards().also { it.hold(CARD, TileWishView.Failed(THEME)) }
        val state = factory(tiles, cards, id = CARD)
        assertFalse(state.switches)

        state.retry()?.await()
        runCurrent()
        assertEquals(listOf(CARD to THEME), cards.asked.map { it.first to it.second })

        state.stop()
        runCurrent()
        assertEquals(listOf(CARD), tiles.stopped)
        assertEquals(THEME, state.text)
    }

    @Test
    fun aCorrectionGoesUnderTheSameCard() = runTestOnMain {
        val cards = Cards(made())
        val state = factory(computer(), cards, id = CARD)
        assertNull(done(state).line)
        state.text = "no clock"

        state.ask()?.await()
        runCurrent()

        assertEquals(listOf(CARD to "no clock"), cards.asked.map { it.first to it.second })
        assertEquals(FactoryLine.Unclaimed, done(state).line)
        assertEquals(FactoryButton.TAKE_BACK, done(state).button)
        assertEquals("", state.text)
    }

    @Test
    fun aSetNobodyUsedIsThrownAwayAtOnce() = runTestOnMain {
        val cards = Cards(made())
        val state = factory(computer(), cards, id = CARD)

        assertNotNull(state.throwAway()).await()

        assertEquals(listOf(CARD), cards.removed)
    }

    @Test
    fun aUsedSetIsNamedBeforeItIsThrownAway() = runTestOnMain {
        val cards = Cards(made(used = true, name = "Spring"))
        val state = factory(computer(), cards, id = CARD)

        assertNull(state.throwAway())
        runCurrent()
        assertEquals("Spring", done(state).throwing)
        assertEquals(emptyList(), cards.removed)

        state.keepCard()
        runCurrent()
        assertNull(done(state).throwing)

        assertNull(state.throwAway())
        assertNotNull(state.throwAway()).await()
        assertEquals(listOf(CARD), cards.removed)
    }

    @Test
    fun aRunForACardIsNamedByItsThemeOnAnotherPage() = runTestOnMain {
        val host = Host().also { it.found = listOf(AGENT) }
        val tiles = Tiles(host)
        tiles.hold("one", wish = TileWishView.Waiting("smaller fish", ASKED_AT))
        val cards = Cards().also { it.hold(CARD, TileWishView.Working(THEME)) }
        host.run.value = TileRun.Drawing(CARD, AGENT.name, ASKED_AT)

        val state = factory(tiles, cards)

        assertEquals(FactoryLine.Busy(AGENT.name, THEME, card = true), assertIs<FactoryPage.Stage>(state.page.value).line)
    }
}
