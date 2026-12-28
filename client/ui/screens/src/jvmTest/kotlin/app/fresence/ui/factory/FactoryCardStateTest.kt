package app.fresence.ui.factory

import androidx.compose.runtime.saveable.SaverScope
import app.fresence.model.ClientError
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.WorkTile
import app.fresence.ui.app.HomeOpened
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import fresence.content.v1.Layout
import fresence.content.v1.SceneDrawing
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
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
import kotlin.time.Duration.Companion.milliseconds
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
    var gate: CompletableDeferred<Unit>? = null

    override fun newCustomCard() = CARD

    override suspend fun askForCard(card: String, text: String, makeup: CardMakeup, madeAt: Instant?) {
        gate?.await()
        refusal?.let { throw it }
        asked += Triple(card, text, makeup)
        hold(card, TileWishView.Waiting(text, ASKED_AT))
    }

    fun hold(card: String, wish: TileWishView?) = cards.update { all ->
        val held = all.firstOrNull { it.id == card } ?: CustomCard(card, "", null, CardMakeup.MIX, ASKED_AT, null, theme = wish?.text.orEmpty())
        listOf(held.copy(wish = wish)) + all.filter { it.id != card }
    }

    val inWork = MutableStateFlow(emptyList<WorkTile>())

    override fun cardDrawings(card: String): Flow<Map<String, SceneDrawing>> = flowOf(emptyMap())

    override fun cardInWork(card: String): Flow<List<WorkTile>> = inWork

    override suspend fun renameCard(card: String, name: String) = Unit

    override suspend fun removeCard(card: String) {
        removed += card
    }
}

private fun made(used: Boolean = false, name: String = "") =
    CustomCard(CARD, name, Layout(), CardMakeup.OWN, ASKED_AT, wish = null, theme = THEME, usedOrCorrected = used)

@OptIn(ExperimentalCoroutinesApi::class)
class FactoryCardStateTest : MainClockTest() {
    private fun TestScope.factory(tiles: Tiles, cards: Cards, id: String = NEW_TILE, draft: FactoryDraft? = null) = closing(
        FactoryState(
            tiles,
            id,
            TileSize(2, 2),
            object : Clock {
                override fun now() = ASKED_AT + currentTime.milliseconds
            },
            draft = draft,
            cards = cards,
        ),
    ).also { runCurrent() }

    private fun computer(picked: Boolean = true) = Tiles(Host().also { it.found = listOf(AGENT.copy(picked = picked)) })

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
    fun theArrowOfAnAgentTheAppCannotStartSendsTheThemeAndShowsItsLines() = runTestOnMain {
        val byHand = TileAgentProgram("gemini", "Gemini CLI", starts = false, picked = true)
        val host = Host().also { it.found = listOf(byHand) }
        val cards = Cards()
        val state = factory(Tiles(host), cards)
        state.makeCard(true)
        state.text = THEME
        runCurrent()

        state.drawTypedByHand(byHand)
        runCurrent()

        assertEquals(listOf(THEME), cards.asked.map { it.second })
        assertIs<FactoryPage.Connecting>(state.page.value)
        assertEquals(emptyList(), host.started)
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
    fun theStatusLineTellsTheCallsOfTheRunAndItsSilence() = runTestOnMain {
        val host = Host().also { it.found = listOf(AGENT) }
        val cards = Cards().also { it.hold(CARD, TileWishView.Working(THEME)) }
        val state = factory(Tiles(host), cards, id = CARD)
        fun work() = asking(state).wish?.work
        host.run.value = TileRun.Drawing(CARD, AGENT.name, ASKED_AT)
        runCurrent()
        assertEquals(CardWork(CardStage.Started), work())

        host.run.value = TileRun.Drawing(CARD, AGENT.name, ASKED_AT, calledAt = ASKED_AT)
        runCurrent()
        assertEquals(CardWork(CardStage.Reading), work())

        val tile = WorkTile("c01-sea", TileSize(2, 1), SceneDrawing(tile = "c01-sea"))
        cards.inWork.value = listOf(tile)
        advanceTimeBy(59_000)
        runCurrent()
        assertEquals(CardWork(CardStage.Drawing(1), minutes = 0, listOf(tile)), work())
        assertEquals(FactoryLine.Drawing(AGENT.name), asking(state).wish?.line)

        advanceTimeBy(1_001)
        runCurrent()
        assertEquals(CardWork(CardStage.Silent(AGENT.name, 1), minutes = 1, listOf(tile)), work())
        assertEquals(FactoryLine.Drawing(AGENT.name, silent = true), asking(state).wish?.line)

        advanceTimeBy(60_000)
        runCurrent()
        assertEquals(CardWork(CardStage.Silent(AGENT.name, 2), minutes = 2, listOf(tile)), work())
    }

    @Test
    fun aSentCorrectionStartsTheRememberedAgentWithNoSecondTap() = runTestOnMain {
        val host = Host().also { it.found = listOf(AGENT) }
        val cards = Cards(made())
        val state = factory(Tiles(host), cards, id = CARD)
        state.text = "no clock"

        state.ask()?.await()
        runCurrent()

        assertEquals(listOf(CARD to "no clock"), cards.asked.map { it.first to it.second })
        assertEquals(listOf(CARD to AGENT.id), host.started)
    }

    @Test
    fun aCorrectionThatReplacesAFailedOneIsSentBeforeTheAgentStarts() = runTestOnMain {
        val host = Host().also { it.found = listOf(AGENT) }
        val cards = Cards(made())
        cards.hold(CARD, TileWishView.Failed("bigger"))
        val state = factory(Tiles(host), cards, id = CARD)
        state.text = "no clock"

        state.ask()?.await()
        runCurrent()

        assertEquals(listOf("no clock"), cards.asked.map { it.second })
        assertEquals(listOf(CARD to AGENT.id), host.started)
    }

    @Test
    fun wordsTypedForAMadeTileAreThereOnTheNextVisit() = runTestOnMain {
        val tiles = computer().also { it.hold("first") }
        val opened = HomeOpened()
        val before = factory(tiles, Cards())
        before.text = "bigger digits"
        opened.keep(before)

        val after = factory(tiles, Cards(), draft = opened.draftOn(NEW_TILE))

        assertEquals("bigger digits", after.text)
    }

    @Test
    fun aCorrectionGoesUnderTheSameCard() = runTestOnMain {
        val cards = Cards(made())
        val state = factory(computer(picked = false), cards, id = CARD)
        assertNull(done(state).wish)
        state.text = "no clock"

        state.ask()?.await()
        runCurrent()

        assertEquals(listOf(CARD to "no clock"), cards.asked.map { it.first to it.second })
        assertEquals(FirstWish("no clock", FactoryLine.Unclaimed), done(state).wish)
        assertEquals(FactoryButton.TAKE_BACK, done(state).button)
        assertEquals("", state.text)
    }

    @Test
    fun useIsNotOfferedWhileASentCorrectionIsOnItsWay() = runTestOnMain {
        val cards = Cards(made())
        cards.gate = CompletableDeferred()
        val state = factory(computer(picked = false), cards, id = CARD)
        state.text = "no clock"

        state.ask()
        runCurrent()

        assertEquals(FactoryButton.TAKE_BACK, done(state).button)
        assertEquals("no clock", done(state).wish?.text)

        state.stop()
        runCurrent()
        assertEquals("no clock", state.text)
        assertEquals(FactoryButton.PLACE, done(state).button)
    }

    @Test
    fun useIsNotOfferedWhileANewCorrectionReplacesAFailedOne() = runTestOnMain {
        val cards = Cards(made())
        cards.hold(CARD, TileWishView.Failed("bigger"))
        cards.gate = CompletableDeferred()
        val state = factory(computer(picked = false), cards, id = CARD)
        state.text = "no clock"

        state.ask()
        runCurrent()

        assertEquals(FactoryButton.TAKE_BACK, done(state).button)
        assertEquals("no clock", done(state).wish?.text)

        state.stop()
        runCurrent()
        assertEquals("no clock", state.text)
    }

    private fun HomeOpened.keep(state: FactoryState) = keep(state.draft())

    private fun TestScope.revisit(cards: Cards, opened: HomeOpened, card: String = CARD) = factory(computer(), cards, id = card, draft = opened.draftOn(card))

    private fun HomeOpened.newTile(tiles: Tiles, cards: Cards) = factoryTile(FactoryVisit(null, TileSize(2, 2)), tiles.view.value, cards.cards.value)

    @Test
    fun aRefusedThemeReturnsAsACardWithItsMakeup() = runTestOnMain {
        val tiles = computer()
        val cards = Cards().also { it.refusal = ClientError.Limit("cards_full", null) }
        val before = factory(tiles, cards)
        before.makeCard(true)
        before.choose(CardMakeup.OWN)
        before.text = THEME
        runCurrent()
        assertFailsWith<ClientError.Limit> { before.ask()?.await() }
        runCurrent()
        val left = HomeOpened()
        left.keep(before)
        val opened = checkNotNull(HomeOpened.Saver.restore(checkNotNull(with(HomeOpened.Saver) { SaverScope { true }.save(left) })))
        assertEquals(NEW_TILE, opened.newTile(tiles, cards))

        val after = revisit(cards, opened, NEW_TILE)
        assertEquals(THEME, after.text)
        assertEquals(CardMakeup.OWN, asking(after).makeup)
        assertTrue(after.switches)
        cards.refusal = null
        after.ask()?.await()
        runCurrent()

        assertEquals(listOf(Triple(CARD, THEME, CardMakeup.OWN)), cards.asked)
        opened.keep(after)
        assertNull(opened.newTile(tiles, cards))
        assertEquals("", revisit(cards, opened).text)
    }

    @Test
    fun wordsForACardWithNoLayoutAreThereOnTheNextVisit() = runTestOnMain {
        val tiles = computer()
        val cards = Cards().also { it.hold(CARD, TileWishView.Failed(THEME)) }
        val opened = HomeOpened()
        val before = factory(tiles, cards, id = CARD)
        before.stop()
        cards.hold(CARD, null)
        before.text = "a calm sea"
        cards.refusal = ClientError.Limit("cards_full", null)
        runCurrent()
        assertFailsWith<ClientError.Limit> { before.ask()?.await() }
        runCurrent()
        opened.keep(before)

        assertEquals("a calm sea", revisit(cards, opened).text)
        assertNull(opened.newTile(tiles, cards))

        cards.cards.value = emptyList()
        assertEquals(CARD, opened.newTile(tiles, cards))
        val after = revisit(cards, opened)
        assertEquals("a calm sea", after.text)
        assertFalse(after.switches)
        asking(after)
    }

    @Test
    fun aCorrectionLeftInTheFieldIsThereOnTheNextVisitUntilItIsSent() = runTestOnMain {
        val cards = Cards(made())
        val opened = HomeOpened()
        val before = factory(computer(), cards, id = CARD)
        before.text = "no clock"
        opened.keep(before)

        val after = revisit(cards, opened)

        assertEquals("no clock", after.text)
        after.ask()?.await()
        runCurrent()
        opened.keep(after)
        assertEquals("", revisit(cards, opened).text)
    }

    @Test
    fun correctionsSurviveNextToAHandedDraftAndEachOtherAlsoAfterTheProcess() = runTestOnMain {
        val cards = Cards(made(), made().copy(id = "other"))
        val opened = HomeOpened()
        val handed = FactoryDraft("tile", "steps", handed = true)
        opened.keep(handed)
        val first = factory(computer(), cards, id = CARD)
        first.text = "no clock"
        opened.keep(first)
        val second = factory(computer(), cards, id = "other")
        second.text = "bigger"
        opened.keep(second)

        val saved = checkNotNull(with(HomeOpened.Saver) { SaverScope { true }.save(opened) })
        val restored = checkNotNull(HomeOpened.Saver.restore(saved))

        assertEquals(handed, restored.draftOn("tile"))
        assertEquals("no clock", revisit(cards, restored).text)
        assertEquals("bigger", revisit(cards, restored, "other").text)
    }

    @Test
    fun aCorrectionLeftWhileItIsBeingSentIsNotLostWhenTheSendThenFails() = runTestOnMain {
        val cards = Cards(made())
        cards.gate = CompletableDeferred()
        val opened = HomeOpened()
        val before = factory(computer(), cards, id = CARD)
        before.text = "no clock"
        before.ask()
        runCurrent()
        opened.keep(before)

        assertEquals("no clock", revisit(cards, opened).text)
    }

    @Test
    fun aSentCorrectionLeftWhileItWasOnItsWayIsNotOfferedAgain() = runTestOnMain {
        val cards = Cards(made())
        cards.gate = CompletableDeferred()
        val opened = HomeOpened()
        val before = factory(computer(), cards, id = CARD)
        before.text = "no clock"
        before.ask()
        runCurrent()
        opened.keep(before)
        cards.gate?.complete(Unit)
        runCurrent()

        assertEquals("", revisit(cards, opened).text)
    }

    @Test
    fun aCorrectionTakenBackDoesNotEndTheSendingOfTheNextOne() = runTestOnMain {
        val cards = Cards(made())
        val first = CompletableDeferred<Unit>()
        cards.gate = first
        val state = factory(computer(picked = false), cards, id = CARD)
        state.text = "no clock"
        state.ask()
        runCurrent()
        state.stop()
        runCurrent()
        cards.gate = CompletableDeferred()
        state.text = "bigger"
        state.ask()
        runCurrent()

        first.complete(Unit)
        runCurrent()

        assertEquals(FactoryButton.TAKE_BACK, done(state).button)
        assertEquals("bigger", done(state).wish?.text)
    }

    @Test
    fun theCorrectionOfAThrownAwayCardIsDropped() = runTestOnMain {
        val cards = Cards(made())
        val opened = HomeOpened()
        val state = factory(computer(), cards, id = CARD)
        state.text = "no clock"
        opened.keep(state)

        state.throwAway()?.await()
        runCurrent()
        opened.keep(state)

        assertEquals(emptyMap(), opened.drafts)
    }

    @Test
    fun aCorrectionToACardMadeOnANewTilesPageIsKeptForThatCard() = runTestOnMain {
        val cards = Cards()
        val opened = HomeOpened()
        val before = factory(computer(), cards)
        before.makeCard(true)
        runCurrent()
        cards.cards.value = listOf(made())
        runCurrent()
        before.text = "no clock"
        opened.keep(before)

        assertEquals("no clock", revisit(cards, opened).text)
    }

    @Test
    fun aCorrectionSurvivesTheWayThroughTheConnectionPage() = runTestOnMain {
        val cards = Cards(made())
        val opened = HomeOpened()
        val state = factory(Tiles(tileAgentHost = null), cards, id = CARD)
        state.text = "no clock"
        opened.keep(state)

        assertNull(state.ask())
        runCurrent()
        assertIs<FactoryPage.Connecting>(state.page.value)
        opened.keep(state)

        assertEquals("no clock", opened.draftOn(CARD)?.text)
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
