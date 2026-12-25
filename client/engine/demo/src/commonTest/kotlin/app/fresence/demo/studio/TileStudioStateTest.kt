package app.fresence.demo.studio

import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.overlaps
import app.fresence.demo.DEMO_START
import app.fresence.ui.onboarding.sample.place
import fresence.content.v1.OnMissing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class TileStudioStateTest {
    @BeforeTest
    fun main() = Dispatchers.setMain(StandardTestDispatcher())

    @AfterTest
    fun reset() = Dispatchers.resetMain()

    private fun studio(start: StudioPick? = null) = TileStudioState(start, DEMO_START)

    @Test
    fun theReportLineReadsBackToTheSamePick() {
        val pick = StudioPick("player", listOf("first", "paused", "absent"), step = 1, at = 0.4f, look = StudioLook.DARK, font = 1.3f, hold = 1250)
        assertEquals("kind=player,chain=first>paused>absent,step=1,at=0.4,look=dark,font=1.3,hold=1250", pick.line())
        assertEquals(pick, StudioPick.parse(pick.line()))
        assertNull(StudioPick.parse("kind=player,chain=first"))
    }

    @Test
    fun aRestoredLineOpensFrozenAtItsFrame() {
        val ui = studio(StudioPick("vinyl", listOf("first", "second", "paused"), step = 1, at = 0.5f, hold = 0)).uiState.value
        assertEquals("vinyl", ui.pick.kind)
        assertEquals(1, ui.pick.step)
        assertEquals(0.5f, ui.pick.at)
        assertFalse(ui.playing)
    }

    @Test
    fun aLineNamingAStateTheKindLacksFallsBackToTheFirstKindPlayingAllItsStates() {
        val ui = studio(StudioPick("player", listOf("first", "nope"))).uiState.value
        assertEquals("player", ui.pick.kind)
        assertEquals(ui.states, ui.pick.chain)
        assertTrue(ui.playing)
    }

    @Test
    fun everySizeOfTheKindIsOnScreenAtOnce() {
        val ui = studio().uiState.value
        val shown = ui.cards.flatMap { it.sizes }
        assertTrue(shown.size > 1)
        assertEquals(shown.toSet().size, shown.size, "each size once")
        ui.cards.forEach { card ->
            assertEquals(card.sizes, card.to.map { it.widget.place?.let { p -> GridSize(p.cols, p.rows) } }, "each tile stands at its size")
            assertEquals(card.to.size, card.to.map { it.widget.id }.toSet().size, "tiles of one card are told apart")
        }
    }

    @Test
    fun sizesPackIntoTheDetailGridOfAsFewCardsAsFit() {
        val cards = packed(listOf(GridSize(1, 1), GridSize(2, 1), GridSize(2, 2), GridSize(4, 1), GridSize(4, 2), GridSize(2, 4), GridSize(3, 4)))
        assertEquals(3, cards.size)
        cards.forEach { card ->
            card.forEachIndexed { i, a -> card.drop(i + 1).forEach { b -> assertFalse(a.overlaps(b), "$a and $b overlap") } }
        }
    }

    @Test
    fun aChainPlaysEachMoveInTurnOnTheSameCards() {
        val studio = studio()
        studio.insert(studio.uiState.value.pick.chain.size, "first")
        val chain = studio.uiState.value.pick.chain
        val take = studio.uiState.value.take
        studio.moved(0.5f / (chain.size - 1))
        studio.moved(1.2f / (chain.size - 1))
        val ui = studio.uiState.value
        assertEquals(1, ui.pick.step)
        assertEquals(chain[1], ui.pick.from)
        assertEquals(take, ui.take, "a step forward keeps the cards")
        assertTrue(ui.playing)
        studio.played()
        assertEquals(chain.size - 2, studio.uiState.value.pick.step)
        assertEquals(1f, studio.uiState.value.pick.at)
        assertFalse(studio.uiState.value.playing)
    }

    @Test
    fun aMoveThatRunsLongerLateInTheChainNeverSendsPlayBackToAnEarlierState() {
        val studio = studio(StudioPick("battery", listOf("discharging", "full", "discharging", "charging"), hold = 1000))
        val take = studio.uiState.value.take
        val frame = 16_000_000L
        val hold = 1_000_000_000L
        var head = StudioPlayhead(0, 0f, studio.uiState.value.pick.steps)
        var frames = 0
        while (!head.done) {
            val move = if (head.step < 2) 600_000_000L else 2_400_000_000L
            val next = head.advance(frame, move, hold)
            assertTrue(next.progress >= head.progress, "frame $frames went back from ${head.progress} to ${next.progress}")
            head = next
            studio.moved(head.progress)
            assertEquals(take, studio.uiState.value.take, "frame $frames started the cards over at step ${studio.uiState.value.pick.step}")
            frames++
            assertTrue(frames < 1000, "the chain never ends")
        }
        assertEquals(2, studio.uiState.value.pick.step)
    }

    @Test
    fun theHoldRestsOnEachStateBetweenMovesButNotAfterTheLast() {
        val second = 1_000_000_000L
        val head = StudioPlayhead(0, 0f, 2).advance(second, second, second)
        assertEquals(1, head.step)
        assertEquals(0f, head.at)
        assertEquals(second, head.resting)
        assertEquals(StudioPlayhead(1, 0f, 2), head.advance(second, second, second))
        assertTrue(head.advance(2 * second, second, second).done)
    }

    @Test
    fun aJumpOverAStepStartsFreshCardsAtItsFrom() {
        val studio = studio()
        val ui = studio.uiState.value
        assertTrue(ui.pick.steps >= 3)
        studio.seek(2.5f / ui.pick.steps)
        assertEquals(2, studio.uiState.value.pick.step)
        assertEquals(ui.take + 1, studio.uiState.value.take)
        assertFalse(studio.uiState.value.playing)
    }

    @Test
    fun editingTheChainRestartsItAndNeverLeavesFewerThanTwoStates() {
        val studio = studio()
        val last = studio.uiState.value.pick.chain.last()
        studio.seek(0.7f)
        studio.insert(studio.uiState.value.pick.chain.size, last)
        assertEquals(0.7f, studio.uiState.value.pick.progress, 0.001f, "a repeat of the last state is no move")
        studio.insert(studio.uiState.value.pick.chain.size, "first")
        val ui = studio.uiState.value
        assertEquals("first", ui.pick.chain.last())
        assertEquals(0f, ui.pick.progress)
        assertTrue(ui.playing)
        repeat(ui.pick.chain.size) { studio.remove(0) }
        assertEquals(2, studio.uiState.value.pick.chain.size)
    }

    @Test
    fun droppingAStateMergesTheRepeatItLeaves() {
        val studio = studio(StudioPick("player", listOf("first", "paused", "first", "second")))
        studio.remove(1)
        assertEquals(listOf("first", "second"), studio.uiState.value.pick.chain)
    }

    @Test
    fun aStateDroppedIntoTheChainLandsInItsSlot() {
        val studio = studio(StudioPick("player", listOf("first", "paused", "second")))
        studio.insert(1, "absent")
        assertEquals(listOf("first", "absent", "paused", "second"), studio.uiState.value.pick.chain)
        studio.insert(0, "first")
        assertEquals(listOf("first", "absent", "paused", "second"), studio.uiState.value.pick.chain, "a drop next to the same state is no change")
        studio.insert(9, "first")
        studio.insert(1, "nope")
        assertEquals(listOf("first", "absent", "paused", "second"), studio.uiState.value.pick.chain)
    }

    @Test
    fun aDraggedStateMovesToTheSlotItIsDroppedIn() {
        val studio = studio(StudioPick("player", listOf("absent", "first", "second", "paused")))
        studio.move(0, 4)
        assertEquals(listOf("first", "second", "paused", "absent"), studio.uiState.value.pick.chain)
        studio.move(3, 1)
        assertEquals(listOf("first", "absent", "second", "paused"), studio.uiState.value.pick.chain)
        val take = studio.uiState.value.take
        studio.move(1, 1)
        studio.move(1, 2)
        assertEquals(take, studio.uiState.value.take, "a drop back into its own slot changes nothing")
    }

    @Test
    fun aMoveThatBringsTwinsTogetherMergesThem() {
        val studio = studio(StudioPick("player", listOf("first", "second", "first")))
        studio.move(1, 3)
        assertEquals(listOf("first", "second"), studio.uiState.value.pick.chain)
    }

    @Test
    fun playAfterTheEndStartsTheChainAgain() {
        val studio = studio()
        studio.played()
        val take = studio.uiState.value.take
        studio.play()
        assertEquals(0f, studio.uiState.value.pick.progress)
        assertEquals(take + 1, studio.uiState.value.take)
    }

    @Test
    fun anEmptyStateIsDimmedInsteadOfHidden() {
        val studio = studio(StudioPick("player", listOf("absent", "first")))
        studio.uiState.value.cards.flatMap { it.from }.forEach { assertEquals(OnMissing.ON_MISSING_DIM, it.widget.on_missing) }
    }

    @Test
    fun lookFontAndHoldKeepTheFrame() {
        val studio = studio()
        studio.seek(0.6f)
        val take = studio.uiState.value.take
        studio.look(StudioLook.DARK)
        studio.font(2f)
        studio.hold(2000)
        val ui = studio.uiState.value
        assertEquals(0.6f, ui.pick.progress, 0.001f)
        assertEquals(take, ui.take)
        assertTrue(ui.line.endsWith("look=dark,font=2.0,hold=2000"))
    }
}
