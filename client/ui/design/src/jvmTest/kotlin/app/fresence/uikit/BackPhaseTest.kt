package app.fresence.uikit

import app.fresence.uikit.BackEvent.Arrive
import app.fresence.uikit.BackEvent.Close
import app.fresence.uikit.BackEvent.Detach
import app.fresence.uikit.BackEvent.FramePassed
import app.fresence.uikit.BackEvent.GestureEnd
import app.fresence.uikit.BackEvent.GiveUp
import app.fresence.uikit.BackEvent.Grab
import app.fresence.uikit.BackEvent.HandBack
import app.fresence.uikit.BackEvent.Release
import app.fresence.uikit.BackEvent.Reopen
import app.fresence.uikit.BackEvent.Start
import app.fresence.uikit.BackEvent.Stop
import app.fresence.uikit.BackPhase.Closing
import app.fresence.uikit.BackPhase.GivenUp
import app.fresence.uikit.BackPhase.HandedBack
import app.fresence.uikit.BackPhase.Held
import app.fresence.uikit.BackPhase.Rest
import app.fresence.uikit.BackPhase.Stopped
import kotlin.test.Test
import kotlin.test.assertEquals

class BackPhaseTest {
    private val grip = BackGrip(anchor = null, bound = 0f, takenSpeed = 0f)

    private fun BackPhase.after(vararg events: BackEvent) = events.fold(this) { phase, event -> phase.on(event) }

    @Test
    fun aGrabHoldsTheLayerUntilItsRelease() {
        assertEquals(Held(grip), Rest.after(Grab(grip)))
        assertEquals(Held(grip), Held(grip).after(FramePassed, HandBack, Arrive, Reopen, GestureEnd))
        assertEquals(Rest, Held(grip).after(Release))
    }

    @Test
    fun aHandedBackValueIsForgottenByTheNextFrameOrGrab() {
        assertEquals(HandedBack, Rest.after(HandBack))
        assertEquals(HandedBack, HandedBack.after(Release))
        assertEquals(Rest, HandedBack.after(FramePassed))
        assertEquals(Held(grip), HandedBack.after(Grab(grip)))
    }

    @Test
    fun aCloseArrivesAndStaysUntilItReopens() {
        for (from in listOf(Rest, HandedBack, Held(grip))) {
            assertEquals(Closing(), from.after(Close), "$from")
        }
        assertEquals(Closing(delivered = true), Closing().after(Arrive))
        assertEquals(Closing(delivered = true), Closing(delivered = true).after(Close, Grab(grip), Release, HandBack, FramePassed))
        assertEquals(Rest, Closing(delivered = true).after(Reopen))
    }

    @Test
    fun onlyAClosingLayerArrivesOrReopens() {
        assertEquals(Rest, Rest.after(Arrive, Reopen))
        assertEquals(HandedBack, HandedBack.after(Arrive, Reopen))
    }

    @Test
    fun aGivenUpGestureGrabsNothingUntilItEnds() {
        for (under in listOf(Rest, HandedBack, Closing())) {
            assertEquals(GivenUp(under), under.after(GiveUp), "$under")
            assertEquals(GivenUp(under), GivenUp(under).after(Grab(grip), Release, GiveUp), "$under")
            assertEquals(under, GivenUp(under).after(GestureEnd), "$under")
        }
    }

    @Test
    fun theLayerMovesOnUnderAGivenUpGesture() {
        assertEquals(GivenUp(Rest), GivenUp(HandedBack).after(FramePassed))
        assertEquals(GivenUp(Closing(delivered = true)), GivenUp(Rest).after(Close, Arrive))
        assertEquals(GivenUp(Rest), GivenUp(Closing()).after(Reopen))
    }

    @Test
    fun aStoppedHostKeepsWhatItStoppedOverAndTheLayerMovesOnUnderIt() {
        for (under in listOf(Rest, HandedBack, Closing(), GivenUp(Rest))) {
            assertEquals(Stopped(under), under.after(Stop, Stop), "$under")
            assertEquals(under, under.after(Stop, Start), "$under")
        }
        assertEquals(Stopped(Closing(delivered = true)), Stopped(Closing()).after(Arrive))
        assertEquals(Stopped(Rest), Stopped(GivenUp(Rest)).after(GestureEnd))
    }

    @Test
    fun aLeavingHandlerTakesItsGivenUpGestureAndItsStopWithIt() {
        for (from in listOf(GivenUp(Closing()), Stopped(Closing()), Stopped(GivenUp(Closing())))) {
            assertEquals(Closing(), from.after(Detach), "$from")
        }
        assertEquals(Held(grip), Held(grip).after(Start, Detach))
    }
}
