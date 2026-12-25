package app.fresence.ui.rooms

import androidx.compose.ui.geometry.Offset
import app.fresence.card.tile.SeriesItem
import app.fresence.ui.rooms.CardEvent.FollowEnded
import app.fresence.ui.rooms.CardEvent.FollowStarted
import app.fresence.ui.rooms.CardEvent.ItemShown
import app.fresence.ui.rooms.CardEvent.PillDropped
import app.fresence.ui.rooms.CardEvent.PillOpened
import app.fresence.ui.rooms.CardEvent.PillPicked
import app.fresence.ui.rooms.CardEvent.RevealOpened
import app.fresence.ui.rooms.CardEvent.Toggle
import app.fresence.ui.rooms.CardEvent.ViewerClosed
import app.fresence.ui.rooms.CardPhase.Collapsed
import app.fresence.ui.rooms.CardPhase.Expanded
import app.fresence.ui.rooms.FollowKind.EXPAND
import app.fresence.ui.rooms.FollowKind.STICKER
import app.fresence.ui.rooms.TilelessPhase.Idle
import app.fresence.ui.rooms.TilelessPhase.Picked
import app.fresence.ui.rooms.TilelessPhase.Viewing
import fresence.content.v1.Photo
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class CardPhaseTest {
    private val a = SeriesItem.Shot("a", Photo(), "a.jpg")
    private val b = SeriesItem.Shot("b", Photo(), "b.jpg")
    private val at = Offset(3f, 4f)

    private fun CardPhase.after(vararg events: CardEvent): CardPhase = events.fold(this) { phase, event -> phase.on(event) }

    private val phases: List<CardPhase> = listOf(
        Collapsed(),
        Expanded(),
        Collapsed(follows = setOf(EXPAND)),
        Expanded(follows = setOf(EXPAND, STICKER)),
        Collapsed(tileless = Picked("a", null)),
        Expanded(tileless = Viewing(a, at, paged = true, shown = "a")),
    )

    private val events: List<CardEvent> = listOf(
        Toggle(true),
        Toggle(false),
        FollowStarted(EXPAND),
        FollowStarted(STICKER),
        FollowEnded(EXPAND),
        FollowEnded(STICKER),
        PillPicked("b"),
        PillDropped,
        PillOpened(b, at),
        RevealOpened(b, at),
        ItemShown("b"),
        ViewerClosed,
    )

    private fun expected(phase: CardPhase, event: CardEvent): CardPhase {
        val tileless = phase.tileless
        return when (event) {
            is Toggle -> if (event.open) Expanded(tileless, phase.follows) else Collapsed(tileless, phase.follows)
            is FollowStarted -> phase.withFollows(phase.follows + event.kind)
            is FollowEnded -> phase.withFollows(phase.follows - event.kind)
            is PillPicked -> if (tileless is Viewing) phase else phase.withTileless(Picked("b", tileless.shown))
            PillDropped -> if (tileless is Picked) phase.withTileless(Idle(tileless.shown)) else phase
            is PillOpened -> phase.withTileless(Viewing(b, at, paged = true, shown = "b"))
            is RevealOpened -> phase.withTileless(Viewing(b, at, paged = false, shown = "b"))
            is ItemShown -> phase.withTileless(
                when (tileless) {
                    is Idle -> Idle("b")
                    is Picked -> tileless.copy(shown = "b")
                    is Viewing -> tileless.copy(shown = "b")
                },
            )
            ViewerClosed -> if (tileless is Viewing) phase.withTileless(Idle(tileless.shown)) else phase
        }
    }

    private fun CardPhase.withFollows(follows: Set<FollowKind>) = if (expanded) Expanded(tileless, follows) else Collapsed(tileless, follows)

    private fun CardPhase.withTileless(tileless: TilelessPhase) = if (expanded) Expanded(tileless, follows) else Collapsed(tileless, follows)

    @Test
    fun everyPhaseAndEventFollowsTheEdgeTable() {
        for (phase in phases) {
            for (event in events) {
                assertEquals(expected(phase, event), phase.on(event), "$phase on $event")
            }
        }
    }

    @Test
    fun theExpandFollowEndingKeepsTheStickerFollowRunning() {
        val phase = Collapsed().after(FollowStarted(STICKER), FollowStarted(EXPAND), FollowEnded(EXPAND))
        assertTrue(phase.following)
        assertFalse(phase.after(FollowEnded(STICKER)).following)
    }

    @Test
    fun aPickedPillOpensTheViewerAndClosingKeepsTheShownPostRaised() {
        val closed = Collapsed().after(PillPicked("a"), PillOpened(a, at), ItemShown("b"), ViewerClosed)
        assertEquals(Idle("b"), closed.tileless)
        assertNull(closed.tileless.view)
    }

    @Test
    fun aPillTappedUnderAnOpenViewerIsIgnored() {
        val viewing = Collapsed().after(RevealOpened(a, at))
        assertEquals(viewing, viewing.on(PillPicked("b")))
    }

    @Test
    fun theSavedPhaseKeepsOnlyWhetherTheCardWasExpanded() {
        val busy = Expanded(Viewing(a, at, paged = true, shown = "a"), setOf(EXPAND))
        assertEquals(Expanded(), CardPhase.initial(busy.expanded))
        assertEquals(Collapsed(), CardPhase.initial(false))
    }
}
