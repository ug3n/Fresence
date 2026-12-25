package app.fresence.card.tile

import androidx.compose.runtime.saveable.SaverScope
import app.fresence.card.sky.at
import app.fresence.card.tile.TileEvent.Back
import app.fresence.card.tile.TileEvent.Close
import app.fresence.card.tile.TileEvent.ItemShown
import app.fresence.card.tile.TileEvent.Lingered
import app.fresence.card.tile.TileEvent.Reveal
import app.fresence.card.tile.TileEvent.Tap
import app.fresence.card.tile.TileEvent.TileGone
import app.fresence.card.tile.TileEvent.ViewerClosed
import app.fresence.card.tile.TilePhase.Closed
import app.fresence.card.tile.TilePhase.Viewing
import app.fresence.media.ViewerPhase
import kotlinx.coroutines.test.runTest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SEED = 20261217
private const val TRACE_STEPS = 400
private const val DRAWN_ONE_IN = 4

class TilePhaseTest {
    @Test
    fun aSavedReturnFlightRestoresClosed() = runTest {
        val state = TileOpenState(backgroundScope, Viewing("p", "b"), restoresFullScreen = false)
        val saver = TileOpenState.saver(backgroundScope)
        val saved = with(saver) { SaverScope { true }.save(state) }
        assertEquals(Closed, saver.restore(checkNotNull(saved))?.phase)
    }

    @Test
    fun aSavedFullScreenViewerRestoresItsViewedItem() = runTest {
        val state = TileOpenState(backgroundScope, Viewing("p", "b"), restoresFullScreen = true)
        val saver = TileOpenState.saver(backgroundScope)
        val saved = with(saver) { SaverScope { true }.save(state) }
        val restored = checkNotNull(saver.restore(checkNotNull(saved)))
        assertEquals(Viewing("p", "b"), restored.phase)
        assertEquals(ViewerPhase.Open(2), restored.initial(2))
    }

    @Test
    fun aTapAfterAGoneRestoredTileStillFliesFromItsTile() = runTest {
        val state = TileOpenState(backgroundScope, Viewing("p", "b"), restoresFullScreen = true)
        state.on(TileGone)
        state.on(Tap("q", "t"))
        assertEquals(ViewerPhase.Closed, state.initial(0))
    }

    private fun TilePhase.after(vararg events: TileEvent): TilePhase = events.fold(this) { phase, event -> phase.on(event) }

    private val phases: List<TilePhase> = listOf(Closed, Viewing("p", "a"))

    private val events: List<TileEvent> = listOf(
        Tap("p", "t"),
        Tap("q", "t"),
        Reveal("p", "r"),
        Reveal("q", "r"),
        ItemShown("b"),
        Back,
        Close,
        Lingered,
        TileGone,
        ViewerClosed,
    )

    private val edges: Map<Pair<TilePhase, TileEvent>, TilePhase> = mapOf(
        (Closed to Tap("p", "t")) to Viewing("p", "t"),
        (Closed to Tap("q", "t")) to Viewing("q", "t"),
        (Closed to Reveal("p", "r")) to Viewing("p", "r"),
        (Closed to Reveal("q", "r")) to Viewing("q", "r"),

        (Viewing("p", "a") to Reveal("p", "r")) to Viewing("p", "r"),
        (Viewing("p", "a") to ItemShown("b")) to Viewing("p", "b"),
        (Viewing("p", "a") to TileGone) to Closed,
        (Viewing("p", "a") to ViewerClosed) to Closed,
    )

    @Test
    fun everyPhaseAndEventFollowsTheEdgeTable() {
        for (phase in phases) {
            for (event in events) {
                assertEquals(edges[phase to event] ?: phase, phase.on(event), "$phase on $event")
            }
        }
    }

    @Test
    fun aTapViewsTheTileUntilItsViewerClosed() {
        assertEquals(Viewing("p", "a"), Closed.on(Tap("p", "a")))
        assertEquals(Closed, Closed.after(Tap("p", "a"), Back, ViewerClosed))
    }

    @Test
    fun pagingTheViewerUpdatesTheViewedItem() {
        assertEquals(Viewing("p", "c"), Viewing("p", "a").after(ItemShown("b"), ItemShown("c")))
    }

    @Test
    fun aRevealOnTheViewedTilePagesTheViewer() {
        assertEquals(Viewing("p", "r"), Viewing("p", "a").on(Reveal("p", "r")))
        assertEquals(Viewing("p", "a"), Viewing("p", "a").on(Reveal("q", "r")))
    }

    @Test
    fun aTapOnAnotherTileWhileOneIsViewedChangesNothing() {
        assertEquals(Viewing("p", "a"), Viewing("p", "a").on(Tap("q", "t")))
    }

    @Test
    fun aViewerClosedClosesTheGrid() {
        assertEquals(Closed, Viewing("p", "a").on(ViewerClosed))
    }

    @Test
    fun aGoneTileClosesTheGrid() {
        assertEquals(Closed, Viewing("p", "a").on(TileGone))
    }

    private val frames = listOf(0, 1, 2, 4, 8, 12, 16, 24, 32, 48)

    @Test
    fun aTapAfterTheViewerClosesReachesTheTileOnlyOnceItsFarewellIsDrawn() = runTest {
        for (drawnAfter in frames) {
            for (tapAfter in frames) {
                val state = TileOpenState(backgroundScope)
                state.on(Tap("p", "a"))
                state.on(ViewerClosed)
                var consumed = false
                for (frame in 0..frames.last()) {
                    if (frame == drawnAfter) state.finishFarewell()
                    if (frame == tapAfter) {
                        consumed = state.staged != null
                        if (!consumed) state.on(Tap("p", "a"))
                    }
                }
                val at = "farewell drawn after $drawnAfter frames, tap after $tapAfter"
                assertEquals(tapAfter < drawnAfter, consumed, at)
                assertEquals(if (consumed) Closed else Viewing("p", "a"), state.phase, at)
                assertEquals(state.phase as? Viewing, state.staged, at)
            }
        }
    }

    @Test
    fun theFarewellOutlivesTheViewerCloseUntilDrawnAndNeverBesideAViewedTile() = runTest {
        val state = TileOpenState(backgroundScope)
        state.on(Tap("p", "a"))
        assertEquals(null, state.farewell)
        state.on(ViewerClosed)
        assertEquals(Viewing("p", "a"), state.staged)
        assertEquals(Closed, state.phase)
        state.finishFarewell()
        assertEquals(null, state.staged)
    }

    @Test
    fun everyTileHoldsTheItemItWasClosedOnWhileAnotherOpensAndCloses() = runTest {
        val state = TileOpenState(backgroundScope)
        fun held() = listOf(state.itemOn("p"), state.itemOn("q"))
        state.on(Tap("p", "a"))
        state.on(ItemShown("b"))
        assertEquals(listOf("b", null), held())
        state.on(ViewerClosed)
        assertEquals(listOf("b", null), held())
        state.on(Tap("q", "a"))
        assertEquals(listOf("b", "a"), held(), "a tap on q before the farewell of p is drawn")
        state.on(ItemShown("c"))
        state.on(ViewerClosed)
        state.finishFarewell()
        assertEquals(listOf("b", "c"), held())
    }

    @Test
    fun aSeededTraceOfEventsAndDrawnFarewellsMovesOnlyAlongEdges() = runTest {
        val random = Random(SEED)
        val state = TileOpenState(backgroundScope)
        var moves = 0
        repeat(TRACE_STEPS) {
            if (random.nextInt(DRAWN_ONE_IN) == 0) {
                state.finishFarewell()
            } else {
                val event = events.random(random)
                val old = state.phase
                state.on(event)
                moves++
                assertEquals(old.on(event), state.phase, "$old on $event")
            }
            val phase = state.phase
            if (phase is Viewing) assertEquals(null, state.farewell, "a viewed tile has no farewell")
            assertEquals(phase as? Viewing ?: state.farewell, state.staged)
        }
        assertTrue(moves > 0)
    }

    @Test
    fun backCloseAndLingerWaitForTheViewer() {
        assertEquals(Viewing("p", "a"), Viewing("p", "a").after(Back, Close, Lingered, Tap("p", "t")))
    }
}
