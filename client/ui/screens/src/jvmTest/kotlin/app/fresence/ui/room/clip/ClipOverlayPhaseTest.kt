package app.fresence.ui.room.clip

import kotlin.test.Test
import kotlin.test.assertEquals

class ClipOverlayPhaseTest {
    private val reviewing = ClipOverlayPhase.Reviewing(trimming = false)
    private val trimming = ClipOverlayPhase.Reviewing(trimming = true)

    @Test
    fun theRowDocksWhileHoldingAndUndocksOnReview() {
        assertEquals(ClipOverlayPhase.Docked, ClipOverlayPhase.Ready.on(ClipOverlayEvent.Shown(ClipStage.HOLDING)))
        assertEquals(reviewing, ClipOverlayPhase.Docked.on(ClipOverlayEvent.Shown(ClipStage.REVIEWING)))
    }

    @Test
    fun otherStagesLeaveThePhaseAsItIs() {
        listOf(ClipStage.IDLE, ClipStage.LOCKED, ClipStage.SENT, ClipStage.CANCELLED, ClipStage.TAPPED).forEach { stage ->
            listOf(ClipOverlayPhase.Ready, ClipOverlayPhase.Docked, reviewing, trimming).forEach { phase ->
                assertEquals(phase, phase.on(ClipOverlayEvent.Shown(stage)), "$phase at $stage")
            }
        }
    }

    @Test
    fun aShownReviewKeepsTheTrimPanel() {
        assertEquals(trimming, trimming.on(ClipOverlayEvent.Shown(ClipStage.REVIEWING)))
    }

    @Test
    fun lockingClosesTheReviewButKeepsADockedRow() {
        assertEquals(ClipOverlayPhase.Ready, reviewing.on(ClipOverlayEvent.Locked))
        assertEquals(ClipOverlayPhase.Ready, trimming.on(ClipOverlayEvent.Locked))
        assertEquals(ClipOverlayPhase.Docked, ClipOverlayPhase.Docked.on(ClipOverlayEvent.Locked))
        assertEquals(ClipOverlayPhase.Ready, ClipOverlayPhase.Ready.on(ClipOverlayEvent.Locked))
    }

    @Test
    fun theTrimPanelTogglesOnlyInAReview() {
        assertEquals(trimming, reviewing.on(ClipOverlayEvent.EditToggled))
        assertEquals(reviewing, trimming.on(ClipOverlayEvent.EditToggled))
        assertEquals(ClipOverlayPhase.Ready, ClipOverlayPhase.Ready.on(ClipOverlayEvent.EditToggled))
        assertEquals(ClipOverlayPhase.Docked, ClipOverlayPhase.Docked.on(ClipOverlayEvent.EditToggled))
    }

    @Test
    fun closingTheTrimPanelReturnsToThePlainReview() {
        assertEquals(reviewing, trimming.on(ClipOverlayEvent.EditClosed))
        assertEquals(reviewing, reviewing.on(ClipOverlayEvent.EditClosed))
        assertEquals(ClipOverlayPhase.Docked, ClipOverlayPhase.Docked.on(ClipOverlayEvent.EditClosed))
    }

    @Test
    fun theFlagsAreReadFromThePhase() {
        assertEquals(true, trimming.trimming)
        assertEquals(false, reviewing.trimming)
        assertEquals(true, ClipOverlayPhase.Docked.docked)
        assertEquals(false, ClipOverlayPhase.Ready.docked)
    }

    @Test
    fun aDepartureKeepsWhatWasKeptAndAFailureRemembersTheFile() {
        val flying = ClipSendPhase.Idle.on(ClipSendEvent.Departed)
        assertEquals(ClipSendPhase.Flying(null), flying)
        assertEquals(true, flying.flying)
        val finished = FinishedClip("a.mp4", null)
        assertEquals(ClipSendPhase.Unsent(finished), flying.on(ClipSendEvent.Refused(finished)))
        assertEquals(ClipSendPhase.Idle, flying.on(ClipSendEvent.Refused(null)))
    }

    @Test
    fun anUnsentFileIsKeptThroughTheNextDepartureAndFailure() {
        val finished = FinishedClip("a.mp4", null)
        val unsent = ClipSendPhase.Unsent(finished)
        val again = unsent.on(ClipSendEvent.Departed)
        assertEquals(ClipSendPhase.Flying(finished), again)
        assertEquals(finished, again.kept)
        assertEquals(unsent, again.on(ClipSendEvent.Refused(null)))
        assertEquals(unsent, again.on(ClipSendEvent.Refused(finished)))
    }

    @Test
    fun anIdleSendKeepsNothingAndDoesNotFly() {
        assertEquals(null, ClipSendPhase.Idle.kept)
        assertEquals(false, ClipSendPhase.Idle.flying)
        assertEquals(false, ClipSendPhase.Unsent(FinishedClip("a.mp4", null)).flying)
    }
}
