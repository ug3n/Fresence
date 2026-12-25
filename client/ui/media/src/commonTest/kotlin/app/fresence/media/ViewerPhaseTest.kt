package app.fresence.media

import app.fresence.media.ViewerEvent.CloseAsked
import app.fresence.media.ViewerEvent.Landed
import app.fresence.media.ViewerEvent.OpenAsked
import app.fresence.media.ViewerEvent.PageMoving
import app.fresence.media.ViewerEvent.PageSettled
import app.fresence.media.ViewerPhase.Closed
import app.fresence.media.ViewerPhase.Closing
import app.fresence.media.ViewerPhase.Open
import app.fresence.media.ViewerPhase.Opening
import app.fresence.media.ViewerPhase.Paging
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class ViewerPhaseTest {
    private fun ViewerPhase.after(vararg events: ViewerEvent): ViewerPhase = events.fold(this) { phase, event -> phase.on(event) }

    @Test
    fun everyEventInEveryPhaseMovesAlongTheTable() {
        val table: List<Triple<ViewerPhase, ViewerEvent, ViewerPhase>> = listOf(
            Triple(Closed, OpenAsked(2), Opening(2)),
            Triple(Closed, PageMoving(1), Closed),
            Triple(Closed, PageSettled(1), Closed),
            Triple(Closed, CloseAsked(dragged = false), Closed),
            Triple(Closed, Landed, Closed),

            Triple(Opening(1), OpenAsked(3), Opening(1)),
            Triple(Opening(1), PageMoving(2), Opening(2)),
            Triple(Opening(1), PageSettled(2), Opening(2)),
            Triple(Opening(1), CloseAsked(dragged = false), Closing(1, dragged = false)),
            Triple(Opening(1), Landed, Open(1)),

            Triple(Open(1), OpenAsked(3), Open(1)),
            Triple(Open(1), PageMoving(2), Paging(1, 2)),
            Triple(Open(1), PageSettled(2), Open(2)),
            Triple(Open(1), CloseAsked(dragged = true), Closing(1, dragged = true)),
            Triple(Open(1), Landed, Open(1)),

            Triple(Paging(1, 2), OpenAsked(3), Paging(1, 2)),
            Triple(Paging(1, 2), PageMoving(3), Paging(1, 3)),
            Triple(Paging(1, 2), PageSettled(2), Open(2)),
            Triple(Paging(1, 2), CloseAsked(dragged = false), Closing(2, dragged = false)),
            Triple(Paging(1, 2), Landed, Paging(1, 2)),

            Triple(Closing(1, dragged = true), OpenAsked(3), Opening(1)),
            Triple(Closing(1, dragged = true), PageMoving(2), Closing(1, dragged = true)),
            Triple(Closing(1, dragged = true), PageSettled(2), Closing(2, dragged = true)),
            Triple(Closing(1, dragged = true), CloseAsked(dragged = false), Closing(1, dragged = true)),
            Triple(Closing(1, dragged = true), Landed, Closed),
        )
        val phases = listOf(Closed, Opening(0), Open(0), Paging(0, 1), Closing(0, dragged = false)).map { it::class }
        val events = listOf(OpenAsked(0), PageMoving(0), PageSettled(0), CloseAsked(dragged = false), Landed).map { it::class }
        assertEquals(phases.flatMap { phase -> events.map { phase to it } }, table.map { (phase, event) -> phase::class to event::class })
        table.forEach { (phase, event, expected) -> assertEquals(expected, phase.on(event), "$event in $phase") }
    }

    @Test
    fun theOverlayIsUpFromTheOpenTapToTheCloseLanding() {
        assertFalse(Closed.fullScreen)
        assertTrue(Opening(0).fullScreen)
        assertTrue(Open(0).fullScreen)
        assertTrue(Paging(0, 1).fullScreen)
        assertTrue(Closing(0, dragged = false).fullScreen)
    }

    @Test
    fun theViewerShowsOnlyWhileItHeadsToTheScreen() {
        assertFalse(Closed.showing)
        assertTrue(Opening(0).showing)
        assertTrue(Open(0).showing)
        assertTrue(Paging(0, 1).showing)
        assertFalse(Closing(0, dragged = true).showing)
    }

    @Test
    fun theStageSettlesOnScreenOnlyBetweenTheOpenLandingAndTheCloseTap() {
        assertFalse(Closed.settledOnScreen)
        assertFalse(Opening(0).settledOnScreen)
        assertTrue(Open(0).settledOnScreen)
        assertTrue(Paging(0, 1).settledOnScreen)
        assertFalse(Closing(0, dragged = false).settledOnScreen)
    }

    @Test
    fun pagingInputIsTakenEverywhereButTheOpenFlight() {
        assertTrue(Closed.takesPaging)
        assertFalse(Opening(0).takesPaging)
        assertTrue(Open(0).takesPaging)
        assertTrue(Paging(0, 1).takesPaging)
        assertTrue(Closing(0, dragged = true).takesPaging)
    }

    @Test
    fun aRoundTripEndsWhereItStarted() {
        val phases = listOf(OpenAsked(0), Landed, PageMoving(1), PageSettled(1), CloseAsked(dragged = false), Landed)
            .runningFold<ViewerEvent, ViewerPhase>(Closed) { phase, event -> phase.on(event) }
        assertEquals(listOf(Closed, Opening(0), Open(0), Paging(0, 1), Open(1), Closing(1, dragged = false), Closed), phases)
    }

    @Test
    fun pagingDuringTheOpenFlightLandsOnThePageThePagerSettledOn() {
        assertEquals(Open(2), Closed.after(OpenAsked(1), PageMoving(2), PageSettled(2), Landed))
    }

    @Test
    fun pagingBackToTheStartPageCollapsesToOpen() {
        assertEquals(Open(1), Open(1).after(PageMoving(2), PageMoving(1)))
    }

    @Test
    fun aCloseWhilePagingDuringTheOpenFlightReturnsThePageThePagerHeadsTo() {
        assertEquals(Closing(2, dragged = false), Closed.after(OpenAsked(1), PageMoving(2), CloseAsked(dragged = false)))
    }

    @Test
    fun aCloseDuringTheOpenFlightTurnsTheFlightBackAndAnOpenDuringTheCloseFlightTurnsItAgain() {
        assertEquals(Closed, Closed.after(OpenAsked(2), CloseAsked(dragged = false), Landed))
        assertEquals(Open(2), Closed.after(OpenAsked(2), Landed, CloseAsked(dragged = true), OpenAsked(0), Landed))
    }

    @Test
    fun seededStormsOfEventsRestOpenOrClosedOnceTheFlightLands() {
        val random = Random(SEED)
        repeat(STORMS) { storm ->
            var phase: ViewerPhase = Closed
            repeat(random.nextInt(1, STORM_LENGTH)) {
                phase = phase.on(
                    when (random.nextInt(5)) {
                        0 -> OpenAsked(random.nextInt(3))
                        1 -> PageMoving(random.nextInt(3))
                        2 -> PageSettled(random.nextInt(3))
                        3 -> CloseAsked(random.nextBoolean())
                        else -> Landed
                    },
                )
            }
            val rested = phase.after(PageSettled(0), Landed)
            assertTrue(rested == Closed || rested is Open, "storm $storm of seed $SEED rests at $rested after ending at $phase")
        }
    }

    private companion object {
        const val SEED = 20261218
        const val STORMS = 500
        const val STORM_LENGTH = 40
    }
}
