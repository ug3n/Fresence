package app.fresence.uikit

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerId
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.uikit.runSkikoComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val TAG = "owner"

@OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)
class GestureOwnerTest {
    private val ends = mutableListOf<GestureEffect>()
    private var presses = 0
    private var drags = 0
    private var caught = false
    private var running = false
    private val state = GestureState()

    private var dragStarts = 0
    private var childClicks = 0
    private var allowed = true

    private fun ComposeUiTest.show(holds: Boolean = false, lifts: Boolean = false, claims: Boolean = false) {
        mainClock.autoAdvance = false
        setContent {
            val handlers = GestureHandlers(
                onPress = {
                    presses++
                    caught = it.caught
                },
                onDragStart = { dragStarts++ },
                onDrag = { drags++ },
                onEnd = { effect, _ -> ends += effect },
            )
            val owner = Modifier.size(200.dp).testTag(TAG).gestureOwner(
                Unit,
                handlers,
                holds = holds,
                claims = claims,
                requireUnconsumed = !claims,
                enabled = { allowed },
                liftOnHold = { lifts },
                settling = { running },
                state = state,
            )
            Box(owner) { if (claims) Box(Modifier.size(200.dp).clickable { childClicks++ }) }
        }
        mainClock.advanceTimeBy(100)
    }

    private fun ComposeUiTest.cancelBelowTheDispatcher() {
        (this as SkikoComposeUiTest).scene.cancelPointerInput()
        mainClock.advanceTimeBy(100)
    }

    @Test
    fun aQuickTouchWithinTheSlopIsATap() = runSkikoComposeUiTest {
        show()
        onNodeWithTag(TAG).performTouchInput { click() }
        mainClock.advanceTimeBy(100)
        assertEquals(listOf(GestureEffect.Tapped), ends)
        assertEquals(GesturePhase.Idle, state.phase)
    }

    @Test
    fun aLongTouchWithinTheSlopIsStillATapUnlessTheSiteAsksForHolds() = runSkikoComposeUiTest {
        show()
        onNodeWithTag(TAG).performTouchInput {
            down(center)
            advanceEventTime(2000)
            up()
        }
        mainClock.advanceTimeBy(100)
        assertEquals(listOf(GestureEffect.Tapped), ends)
    }

    @Test
    fun aLongTouchWithinTheSlopIsAHoldWhenTheSiteAsksForHolds() = runSkikoComposeUiTest {
        show(holds = true)
        onNodeWithTag(TAG).performTouchInput { down(center) }
        mainClock.advanceTimeBy(2000)
        assertEquals(GesturePhase.Holding, state.phase)
        onNodeWithTag(TAG).performTouchInput { up() }
        mainClock.advanceTimeBy(100)
        assertEquals(listOf(GestureEffect.Held), ends)
    }

    @Test
    fun aStillPressAnotherNodeConsumesNeverBecomesAHold() = runSkikoComposeUiTest {
        var taken = false
        mainClock.autoAdvance = false
        setContent {
            val ancestor = Modifier.pointerInput(Unit) {
                awaitPointerEventScope {
                    while (true) awaitPointerEvent(PointerEventPass.Initial).changes.forEach { if (taken) it.consume() }
                }
            }
            val handlers = GestureHandlers(onEnd = { effect, _ -> ends += effect })
            Box(ancestor) { Box(Modifier.size(200.dp).testTag(TAG).gestureOwner(Unit, handlers, holds = true, state = state)) }
        }
        mainClock.advanceTimeBy(100)
        onNodeWithTag(TAG).performTouchInput { down(center) }
        taken = true
        onNodeWithTag(TAG).performTouchInput { moveBy(Offset(1f, 0f)) }
        mainClock.advanceTimeBy(2000)
        assertEquals(listOf(GestureEffect.Cancelled), ends)
        assertEquals(GesturePhase.Idle, state.phase)
    }

    @Test
    fun aHoldThatLiftsStartsTheDragAtOnceAndTheReleaseEndsIt() = runSkikoComposeUiTest {
        show(lifts = true)
        onNodeWithTag(TAG).performTouchInput { down(center) }
        mainClock.advanceTimeBy(2000)
        assertEquals(1, dragStarts)
        assertEquals(GesturePhase.Dragging, state.phase)
        onNodeWithTag(TAG).performTouchInput {
            moveBy(Offset(40f, 0f))
            up()
        }
        mainClock.advanceTimeBy(100)
        assertTrue(drags > 0)
        assertEquals(listOf(GestureEffect.Released), ends)
    }

    @Test
    fun aTravelBeforeTheHoldTimeOfALiftingTouchNeverDragsAndNeverTaps() = runSkikoComposeUiTest {
        show(lifts = true)
        onNodeWithTag(TAG).performTouchInput {
            down(center)
            moveBy(Offset(80f, 0f))
        }
        mainClock.advanceTimeBy(2000)
        onNodeWithTag(TAG).performTouchInput { up() }
        mainClock.advanceTimeBy(100)
        assertEquals(0, dragStarts)
        assertEquals(0, drags)
        assertEquals(listOf(GestureEffect.Cancelled), ends)
        assertEquals(GesturePhase.Idle, state.phase)
    }

    @Test
    fun aReleaseBeforeTheHoldTimeOfALiftingTouchIsATap() = runSkikoComposeUiTest {
        show(lifts = true)
        onNodeWithTag(TAG).performTouchInput { click() }
        mainClock.advanceTimeBy(2000)
        assertEquals(0, dragStarts)
        assertEquals(listOf(GestureEffect.Tapped), ends)
    }

    @Test
    fun aSystemCancelAfterTheLiftEndsItAsCancelledSoTheSiteSettles() = runSkikoComposeUiTest {
        show(lifts = true)
        onNodeWithTag(TAG).performTouchInput { down(center) }
        mainClock.advanceTimeBy(2000)
        cancelBelowTheDispatcher()
        assertEquals(listOf(GestureEffect.Cancelled), ends)
        assertEquals(GesturePhase.Settling, state.phase)
    }

    @Test
    fun aSecondFingerBeforeTheLiftEndsTheTouchAndAfterItLeavesTheDragRunning() = runSkikoComposeUiTest {
        show(lifts = true)
        onNodeWithTag(TAG).performTouchInput {
            down(0, center)
            down(1, center + Offset(10f, 10f))
        }
        mainClock.advanceTimeBy(2000)
        onNodeWithTag(TAG).performTouchInput {
            up(1)
            up(0)
        }
        mainClock.advanceTimeBy(100)
        assertEquals(0, dragStarts)
        assertEquals(listOf(GestureEffect.Cancelled), ends)
        ends.clear()
        onNodeWithTag(TAG).performTouchInput { down(0, center) }
        mainClock.advanceTimeBy(2000)
        onNodeWithTag(TAG).performTouchInput {
            down(1, center + Offset(10f, 10f))
            up(1)
            up(0)
        }
        mainClock.advanceTimeBy(100)
        assertEquals(listOf(GestureEffect.Released), ends)
    }

    @Test
    fun aPressTheSiteRefusesIsNotSeenAtAll() = runSkikoComposeUiTest {
        show()
        allowed = false
        onNodeWithTag(TAG).performTouchInput { click() }
        mainClock.advanceTimeBy(100)
        assertEquals(0, presses)
        assertTrue(ends.isEmpty())
    }

    @Test
    fun aClaimingHoldKeepsTheReleaseFromTheChildButAQuickTapStillReachesIt() = runSkikoComposeUiTest {
        show(lifts = true, claims = true)
        onNodeWithTag(TAG).performTouchInput { click() }
        mainClock.advanceTimeBy(100)
        assertEquals(1, childClicks)
        onNodeWithTag(TAG).performTouchInput { down(center) }
        mainClock.advanceTimeBy(2000)
        onNodeWithTag(TAG).performTouchInput { up() }
        mainClock.advanceTimeBy(100)
        assertEquals(1, childClicks)
        assertEquals(listOf(GestureEffect.Tapped, GestureEffect.Released), ends)
    }

    @Test
    fun theStepOfADragIsTheFingersMoveSinceTheLastEventAndZeroAtTheStart() = runSkikoComposeUiTest {
        mainClock.autoAdvance = false
        val steps = mutableListOf<Offset>()
        var startStep: Offset? = null
        setContent {
            val handlers = GestureHandlers(onDragStart = { startStep = it.step }, onDrag = { steps += it.step })
            Box(Modifier.size(200.dp).testTag(TAG).gestureOwner(Unit, handlers, state = state))
        }
        mainClock.advanceTimeBy(100)
        onNodeWithTag(TAG).performTouchInput { down(center) }
        onNodeWithTag(TAG).performTouchInput { moveBy(Offset(80f, 0f)) }
        onNodeWithTag(TAG).performTouchInput { moveBy(Offset(10f, 0f)) }
        mainClock.advanceTimeBy(100)
        assertEquals(Offset.Zero, startStep)
        assertEquals(Offset(10f, 0f), steps.last())
    }

    @Test
    fun aTravelPastTheSlopIsADragThatEndsInARelease() = runSkikoComposeUiTest {
        show()
        onNodeWithTag(TAG).performTouchInput {
            down(center)
            moveBy(Offset(80f, 0f))
            up()
        }
        mainClock.advanceTimeBy(100)
        assertEquals(listOf(GestureEffect.Released), ends)
        assertTrue(drags > 0)
        assertEquals(GesturePhase.Settling, state.phase)
    }

    @Test
    fun aSystemCancelInTheMiddleOfADragEndsItAsCancelledSoTheSiteSettles() = runSkikoComposeUiTest {
        show()
        onNodeWithTag(TAG).performTouchInput {
            down(center)
            moveBy(Offset(80f, 0f))
        }
        cancelBelowTheDispatcher()
        assertEquals(listOf(GestureEffect.Cancelled), ends)
        assertEquals(GesturePhase.Settling, state.phase)
    }

    @Test
    fun aSystemCancelInADragWithASecondFingerDownEndsItAsCancelled() = runSkikoComposeUiTest {
        show()
        onNodeWithTag(TAG).performTouchInput {
            down(0, center)
            moveBy(0, Offset(80f, 0f))
            down(1, center + Offset(20f, 20f))
            moveBy(0, Offset(1f, 0f))
        }
        cancelBelowTheDispatcher()
        assertEquals(listOf(GestureEffect.Cancelled), ends)
    }

    @Test
    fun aSystemCancelBeforeTheSlopNeverTaps() = runSkikoComposeUiTest {
        show()
        onNodeWithTag(TAG).performTouchInput { down(center) }
        cancelBelowTheDispatcher()
        assertEquals(listOf(GestureEffect.Cancelled), ends)
    }

    @Test
    fun aSecondFingerOnAStillTouchNeverTaps() = runSkikoComposeUiTest {
        show()
        onNodeWithTag(TAG).performTouchInput {
            down(0, center)
            down(1, center + Offset(10f, 10f))
            up(1)
            up(0)
        }
        mainClock.advanceTimeBy(100)
        assertEquals(listOf(GestureEffect.Cancelled), ends)
    }

    @Test
    fun aSecondFingerInADragLeavesItRunning() = runSkikoComposeUiTest {
        show()
        onNodeWithTag(TAG).performTouchInput {
            down(0, center)
            moveBy(0, Offset(80f, 0f))
            down(1, center)
            up(1)
            up(0)
        }
        mainClock.advanceTimeBy(100)
        assertEquals(listOf(GestureEffect.Released), ends)
    }

    @Test
    fun aPressWhileTheMoveAfterAReleaseStillRunsCatchesIt() = runSkikoComposeUiTest {
        show()
        running = true
        onNodeWithTag(TAG).performTouchInput {
            down(center)
            moveBy(Offset(80f, 0f))
            up()
        }
        onNodeWithTag(TAG).performTouchInput { down(center) }
        assertTrue(caught, "the press during the settle is a catch")
        onNodeWithTag(TAG).performTouchInput { up() }
        running = false
        onNodeWithTag(TAG).performTouchInput { down(center) }
        assertTrue(!caught, "the press after the settle is a fresh touch")
    }

    private fun pointer(pressed: Boolean, consumed: Boolean) = PointerInputChange(
        id = PointerId(1L),
        uptimeMillis = 10L,
        position = Offset.Zero,
        pressed = pressed,
        previousUptimeMillis = 0L,
        previousPosition = Offset.Zero,
        previousPressed = true,
        isInitiallyConsumed = consumed,
    )

    @Test
    fun aConsumedReleaseIsACancelAndAnUnconsumedReleaseIsNot() {
        assertTrue(pointer(pressed = false, consumed = true).cancelledUp)
        assertFalse(pointer(pressed = false, consumed = false).cancelledUp)
    }

    @Test
    fun aConsumedMoveWhileTheFingerIsStillDownIsNotAReleaseCancel() {
        assertFalse(pointer(pressed = true, consumed = true).cancelledUp)
    }
}
