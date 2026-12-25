package app.fresence.uikit

import app.fresence.uikit.GestureEffect.Cancelled
import app.fresence.uikit.GestureEffect.Catch
import app.fresence.uikit.GestureEffect.DragStart
import app.fresence.uikit.GestureEffect.Held
import app.fresence.uikit.GestureEffect.None
import app.fresence.uikit.GestureEffect.Press
import app.fresence.uikit.GestureEffect.Released
import app.fresence.uikit.GestureEffect.Tapped
import app.fresence.uikit.GestureEvent.Cancel
import app.fresence.uikit.GestureEvent.Down
import app.fresence.uikit.GestureEvent.Hold
import app.fresence.uikit.GestureEvent.SecondFinger
import app.fresence.uikit.GestureEvent.Settled
import app.fresence.uikit.GestureEvent.Slop
import app.fresence.uikit.GestureEvent.Up
import app.fresence.uikit.GesturePhase.Charging
import app.fresence.uikit.GesturePhase.Dragging
import app.fresence.uikit.GesturePhase.Holding
import app.fresence.uikit.GesturePhase.Idle
import app.fresence.uikit.GesturePhase.Settling
import kotlin.test.Test
import kotlin.test.assertEquals

class GestureTest {
    private val events = listOf(Down, Slop, Hold, Up, Cancel, SecondFinger, Settled)

    private val table: Map<GesturePhase, Map<GestureEvent, GestureStep>> = mapOf(
        Idle to mapOf(Down to GestureStep(Charging, Press)),
        Charging to mapOf(
            Slop to GestureStep(Dragging, DragStart),
            Hold to GestureStep(Holding),
            Up to GestureStep(Idle, Tapped),
            Cancel to GestureStep(Idle, Cancelled),
            SecondFinger to GestureStep(Idle, Cancelled),
        ),
        Holding to mapOf(
            Slop to GestureStep(Dragging, DragStart),
            Up to GestureStep(Idle, Held),
            Cancel to GestureStep(Idle, Cancelled),
            SecondFinger to GestureStep(Idle, Cancelled),
        ),
        Dragging to mapOf(
            Up to GestureStep(Settling, Released),
            Cancel to GestureStep(Settling, Cancelled),
        ),
        Settling to mapOf(
            Down to GestureStep(Charging, Catch),
            Settled to GestureStep(Idle),
        ),
    )

    @Test
    fun everyPhaseAnswersEveryEventAsTheEdgeTableSaysAndStaysPutOtherwise() {
        GesturePhase.entries.forEach { phase ->
            events.forEach { event ->
                val expected = table.getValue(phase)[event] ?: GestureStep(phase, None)
                assertEquals(expected, phase.on(event), "$event in $phase")
            }
        }
    }

    private val liftingCharge = mapOf(
        Slop to GestureStep(Idle, Cancelled),
        Hold to GestureStep(Dragging, DragStart),
        Up to GestureStep(Idle, Tapped),
        Cancel to GestureStep(Idle, Cancelled),
        SecondFinger to GestureStep(Idle, Cancelled),
    )

    private val liftTable = table + (Charging to liftingCharge)

    @Test
    fun everyPhaseAnswersEveryEventWhenTheHoldLiftsAsTheLiftTableSays() {
        GesturePhase.entries.forEach { phase ->
            events.forEach { event ->
                val expected = liftTable.getValue(phase)[event] ?: GestureStep(phase, None)
                assertEquals(expected, phase.on(event, liftOnHold = true), "$event in $phase")
            }
        }
    }

    @Test
    fun aHoldThatLiftsStartsTheDragAndTheMoveAfterItStaysADrag() {
        val lifted = Charging.on(Hold, liftOnHold = true)
        assertEquals(GestureStep(Dragging, DragStart), lifted)
        assertEquals(GestureStep(Dragging), lifted.phase.on(Slop, liftOnHold = true))
        assertEquals(GestureStep(Settling, Released), lifted.phase.on(Up, liftOnHold = true))
    }

    @Test
    fun aReleaseBeforeTheHoldTimeIsATapAndATravelBeforeItNeverDrags() {
        assertEquals(GestureStep(Idle, Tapped), Charging.on(Up, liftOnHold = true))
        assertEquals(GestureStep(Idle, Cancelled), Charging.on(Slop, liftOnHold = true))
    }

    @Test
    fun aCancelFromEveryPhaseOfALiftingTouchEndsItAndASecondFingerOnlyBeforeTheLift() {
        assertEquals(GestureStep(Idle, Cancelled), Charging.on(Cancel, liftOnHold = true))
        assertEquals(GestureStep(Settling, Cancelled), Dragging.on(Cancel, liftOnHold = true))
        assertEquals(GestureStep(Idle, Cancelled), Charging.on(SecondFinger, liftOnHold = true))
        assertEquals(GestureStep(Dragging), Dragging.on(SecondFinger, liftOnHold = true))
        assertEquals(GestureStep(Settling), Settling.on(Cancel, liftOnHold = true))
    }

    @Test
    fun aCancelOrASecondFingerBeforeTheSlopNeverEndsAsATap() {
        listOf(Cancel, SecondFinger).forEach { event ->
            listOf(Charging, Holding).forEach { phase ->
                assertEquals(Cancelled, phase.on(event).effect, "$event in $phase")
            }
        }
    }

    @Test
    fun aCancelInADragSettlesInsteadOfLeavingTheDrag() {
        assertEquals(GestureStep(Settling, Cancelled), Dragging.on(Cancel))
    }

    @Test
    fun aSecondFingerInADragIsIgnored() {
        assertEquals(GestureStep(Dragging), Dragging.on(SecondFinger))
    }

    @Test
    fun aPressDuringTheSettleCatchesTheMove() {
        assertEquals(GestureStep(Charging, Catch), Settling.on(Down))
    }
}
