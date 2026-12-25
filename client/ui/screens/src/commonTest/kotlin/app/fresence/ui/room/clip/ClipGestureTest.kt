package app.fresence.ui.room.clip

import app.fresence.ui.clip.ClipHints
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.room.ScreenTurn
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private const val T = 100f
private const val FLIP = T * 0.45f
private val pressAt = 1.seconds

private fun pressed() = ClipGesture().press(pressAt)

private fun ClipGesture.at(offset: Duration, taken: Duration = Duration.ZERO) = tick(pressAt + offset, taken)

private fun recording() = pressed().at(ClipStartDelay)

class ClipGestureTest {
    @Test
    fun recordingStartsAfterTheDelay() {
        assertFalse(pressed().at(ClipStartDelay - 1.milliseconds).recording)
        val started = pressed().at(ClipStartDelay)
        assertTrue(started.recording)
        assertEquals(ClipStage.HOLDING, started.stage)
        assertEquals(ClipCamera.FRONT, started.camera)
    }

    @Test
    fun aQuickTapNeverOpensTheCamera() {
        assertFalse(pressed().wantsCamera)
        assertFalse(pressed().at(ClipCameraDelay - 1.milliseconds).wantsCamera)
        assertTrue(pressed().at(ClipCameraDelay).wantsCamera)
        assertTrue(pressed().at(ClipStartDelay).wantsCamera)
    }

    @Test
    fun pressStartsWithTheRememberedCamera() {
        val started = ClipGesture().press(pressAt, ClipCamera.BACK).at(ClipStartDelay)
        assertEquals(ClipCamera.BACK, started.camera)
        assertEquals(ClipCamera.FRONT, started.drag(FLIP, 0f, T).camera)
    }

    @Test
    fun releaseBeforeStartIsATapNotAClip() {
        val tapped = pressed().at(200.milliseconds).release()
        assertEquals(ClipStage.TAPPED, tapped.stage)
        assertFalse(tapped.recording)
    }

    @Test
    fun holdStaysHiddenUntilRecordingStarts() {
        assertFalse(pressed().at(ClipStartDelay - 1.milliseconds).revealed)
        assertTrue(recording().revealed)
    }

    @Test
    fun releaseWhileRecordingGoesHandsFree() {
        val held = recording().at(5.seconds)
        val handsFree = held.release()
        assertEquals(ClipStage.LOCKED, handsFree.stage)
        assertTrue(handsFree.recording)
        assertEquals(held.startedAt, handsFree.startedAt)
        assertEquals(held.camera, handsFree.camera)
    }

    @Test
    fun swipeRightBeforeStartRecordsWithTheBackCamera() {
        val switched = pressed().at(100.milliseconds).drag(FLIP, 0f, T)
        assertEquals(ClipCamera.BACK, switched.camera)
        assertFalse(switched.recording)
        val started = switched.at(ClipStartDelay)
        assertTrue(started.recording)
        assertEquals(ClipCamera.BACK, started.camera)
    }

    @Test
    fun swipeRightWhileRecordingSwitchesToTheBackCamera() {
        val switched = recording().drag(FLIP, 0f, T)
        assertEquals(ClipCamera.BACK, switched.camera)
        assertEquals(ClipStage.HOLDING, switched.stage)
        assertTrue(switched.recording)
    }

    @Test
    fun slidingDownIsIgnored() {
        val g = recording()
        val down = g.drag(0f, T * 3, T)
        assertEquals(ClipCamera.FRONT, down.camera)
        assertEquals(0f, down.pullY)
        assertEquals(0f, down.knobY)
        assertEquals(0f, down.zoomPull)
        assertEquals(null, down.approaching)
        assertEquals(ClipStage.LOCKED, down.release().stage)
        assertEquals(ClipCamera.BACK, g.drag(FLIP, T * 3, T).camera)
    }

    @Test
    fun shortMovesOnlyPull() {
        val g = recording()
        for ((x, y) in listOf(FLIP - 1 to 0f, 0f to -T * 3, 0f to T * 3, -(T - 1) to 0f)) {
            val pulled = g.drag(x, y, T)
            assertEquals(ClipStage.HOLDING, pulled.stage)
            assertEquals(ClipCamera.FRONT, pulled.camera)
        }
    }

    @Test
    fun pullShowsProgressTowardEachSwipe() {
        val g = recording()
        val right = g.drag(FLIP / 2, 0f, T)
        assertEquals(0.5f, right.progress(ClipSwipe.FLIP), 0.001f)
        assertEquals(0f, right.progress(ClipSwipe.CANCEL))
        assertEquals(ClipSwipe.FLIP, right.approaching)
        val left = g.drag(-T / 4, 0f, T)
        assertEquals(0.25f, left.progress(ClipSwipe.CANCEL))
        assertEquals(0f, left.progress(ClipSwipe.FLIP))
        assertEquals(ClipSwipe.CANCEL, left.approaching)
    }

    @Test
    fun pullingUpDownOrBackToTheStartShowsNoProgress() {
        val g = recording()
        assertEquals(null, g.drag(0f, -T * 2, T).approaching)
        assertEquals(null, g.drag(0f, T * 2, T).approaching)
        assertEquals(null, g.drag(FLIP / 2, 0f, T).drag(0f, 0f, T).approaching)
    }

    @Test
    fun releasingHandsFreeClearsThePull() {
        val released = recording().drag(FLIP / 2, -T, T).release()
        assertEquals(null, released.approaching)
        assertEquals(0f, released.pullX)
        assertEquals(0f, released.pullY)
        assertEquals(0f, released.zoomPull)
    }

    @Test
    fun repeatedSlidesRightFlipEachTimeWithinOneHold() {
        val back = recording().drag(FLIP, 0f, T)
        assertEquals(ClipCamera.BACK, back.camera)
        val front = back.drag(FLIP / 2, 0f, T).drag(FLIP, 0f, T)
        assertEquals(ClipCamera.FRONT, front.camera)
        assertEquals(ClipCamera.BACK, front.drag(0f, 0f, T).drag(FLIP, 0f, T).camera)
    }

    @Test
    fun stayingPastTheThresholdDoesNotFlipAgain() {
        val held = recording().drag(FLIP, 0f, T).drag(T, 0f, T).drag(T * 2, 0f, T).drag(FLIP, 0f, T)
        assertEquals(ClipCamera.BACK, held.camera)
        assertEquals(ClipCamera.BACK, held.drag(FLIP * 0.6f, 0f, T).drag(FLIP, 0f, T).camera)
    }

    @Test
    fun buttonFollowsTheFingerRightAndStretchesPastTheThreshold() {
        val g = recording()
        assertEquals(0.3f, g.drag(T * 0.3f, 0f, T).knobX)
        val far = g.drag(T * 2, 0f, T).knobX
        val farther = g.drag(T * 4, 0f, T).knobX
        assertTrue(far > 1f && farther > far && farther < 2f)
        assertEquals(0f, g.drag(T * 2, 0f, T).drag(0f, 0f, T).knobX)
    }

    @Test
    fun buttonFollowsTheFingerUpWhileZooming() {
        val g = recording()
        assertEquals(-0.3f, g.drag(0f, -T * 0.3f, T).knobY)
        val zoomed = g.drag(0f, -T * 4, T)
        assertTrue(zoomed.zooming)
        assertTrue(zoomed.knobY < -1f && zoomed.knobY > -2f)
        assertFalse(g.drag(0f, -T * 0.5f, T).zooming)
    }

    @Test
    fun pullingUpZoomsOnlyPastAHalfThresholdSlop() {
        val g = recording()
        assertEquals(0f, g.drag(0f, -T * 0.6f, T).zoomPull)
        assertEquals(0.4f, g.drag(0f, -T, T).zoomPull, 0.001f)
        assertEquals(0f, g.drag(0f, -T, T).drag(0f, 0f, T).zoomPull)
        assertEquals(0f, g.drag(0f, T, T).zoomPull)
    }

    @Test
    fun zoomingDoesNotFlipOrArmASwipe() {
        val zoomed = recording().drag(0f, -T * 4, T)
        assertEquals(ClipCamera.FRONT, zoomed.camera)
        assertEquals(null, zoomed.approaching)
        assertEquals(ClipStage.LOCKED, zoomed.release().stage)
    }

    @Test
    fun sidewaysDriftWhileZoomingDoesNotFlipTheCamera() {
        val zoomed = recording().drag(0f, -T * 2, T)
        val drifted = zoomed.drag(T, -T * 2, T)
        assertEquals(ClipCamera.FRONT, drifted.camera)
        assertEquals(1.4f, drifted.zoomPull, 0.001f)
        assertEquals(0f, drifted.progress(ClipSwipe.FLIP))
    }

    @Test
    fun comingDownFromZoomOntoTheSwitchFlipsInsteadOfLeavingTheDiscOverIt() {
        val down = recording().drag(T, -T * 2, T).drag(T, 0f, T)
        assertEquals(ClipCamera.BACK, down.camera)
        assertEquals(ClipSwipe.FLIP, down.caught)
        assertEquals(ClipCamera.BACK, down.drag(T * 2, 0f, T).camera)
        assertEquals(ClipCamera.FRONT, down.drag(0f, 0f, T).drag(FLIP, 0f, T).camera)
    }

    @Test
    fun comingDownFromZoomShortOfTheSwitchDoesNotFlipUntilTheDiscReachesIt() {
        val short = recording().drag(FLIP, -T * 2, T).drag(FLIP, 0f, T)
        assertEquals(ClipCamera.FRONT, short.camera)
        assertEquals(null, short.caught)
        assertEquals(ClipCamera.BACK, short.drag(T * 0.6f, 0f, T).camera)
        assertEquals(ClipCamera.BACK, short.drag(0f, 0f, T).drag(FLIP, 0f, T).camera)
    }

    @Test
    fun zoomingFromTheSwitchAndComingBackCatchesTheDiscWithoutASecondFlip() {
        val back = recording().drag(T, 0f, T)
        val zoomed = back.drag(T, -T * 2, T)
        assertEquals(null, zoomed.caught)
        val down = zoomed.drag(T, 0f, T)
        assertEquals(ClipCamera.BACK, down.camera)
        assertEquals(ClipSwipe.FLIP, down.caught)
    }

    @Test
    fun aFingerTremblingAtTheZoomEdgeAboveTheSwitchFlipsOnce() {
        var g = recording().drag(T, -T * 2, T)
        repeat(5) {
            g = g.drag(T, -T * 0.4f, T)
            assertEquals(ClipCamera.BACK, g.camera)
            g = g.drag(T, -T * 0.65f, T)
        }
        assertEquals(ClipCamera.BACK, g.camera)
    }

    @Test
    fun theDiscNeverRestsOnTheSwitchWithoutTheCatchWhereverTheFingerCameFrom() {
        val random = Random(7)
        repeat(200) { run ->
            var g = recording()
            repeat(60) { step ->
                g = g.drag(T * random.nextInt(-10, 21) / 10, -T * random.nextInt(0, 21) / 10, T)
                if (g.pullX > 0.65f && !g.zooming) assertEquals(ClipSwipe.FLIP, g.caught, "run $run step $step: at ${g.pullX}, ${g.pullY}")
            }
        }
    }

    @Test
    fun trashStillWorksHighUpAfterZooming() {
        assertTrue(recording().drag(0f, -T * 2, T).drag(-T, -T * 2, T).trashArmed)
    }

    @Test
    fun trashAfterAFlipCountsFromThePressPoint() {
        val back = recording().drag(FLIP, 0f, T).drag(0f, 0f, T)
        assertFalse(back.drag(-(T - 1), 0f, T).trashArmed)
        val armed = back.drag(-T, 0f, T)
        assertEquals(ClipStage.HOLDING, armed.stage)
        assertTrue(armed.trashArmed)
        assertEquals(ClipStage.CANCELLED, armed.release().stage)
    }

    @Test
    fun slidingRightNeverArmsTheTrash() {
        val right = recording().drag(T / 2, 0f, T).drag(T * 2, 0f, T)
        assertFalse(right.trashArmed)
        assertEquals(ClipStage.HOLDING, right.stage)
        assertEquals(2f, right.pullX)
        assertEquals(ClipStage.LOCKED, right.release().stage)
    }

    @Test
    fun reachingTheTrashArmsItAndReleaseThereDeletes() {
        val armed = recording().drag(-T / 2, 0f, T).drag(-T, 0f, T)
        assertEquals(ClipStage.HOLDING, armed.stage)
        assertTrue(armed.trashArmed)
        assertEquals(1f, armed.progress(ClipSwipe.CANCEL))
        assertEquals(ClipStage.CANCELLED, armed.drag(-T * 2, 0f, T).release().stage)
    }

    @Test
    fun draggingOffTheTrashDisarmsAndReleaseKeepsRecording() {
        val armed = recording().drag(-T, 0f, T)
        assertTrue(armed.drag(-T * 0.9f, 0f, T).trashArmed)
        val off = armed.drag(-T * 0.7f, 0f, T)
        assertFalse(off.trashArmed)
        assertFalse(off.drag(-T * 0.9f, 0f, T).trashArmed)
        assertEquals(ClipStage.LOCKED, off.release().stage)
    }

    @Test
    fun releaseWhereTheTrashCaughtTheDiscDeletesInsteadOfKeepingRecording() {
        var g = recording()
        for (step in (0..20) + (20 downTo 0) + (0..20)) {
            g = g.drag(-T * step / 20, 0f, T)
            val caught = g.caught == ClipSwipe.CANCEL
            assertEquals(caught, g.release().stage == ClipStage.CANCELLED, "pull ${step / 20f}: caught $caught")
        }
    }

    @Test
    fun theSwitchHoldsTheDiscExactlyWhileTheFlipIsDone() {
        var g = recording()
        for (step in (0..20) + (20 downTo 0) + (0..20)) {
            val before = g.camera
            g = g.drag(T * step / 20, 0f, T)
            if (g.camera != before) assertEquals(ClipSwipe.FLIP, g.caught, "pull ${step / 20f}: flipped without the catch")
        }
    }

    @Test
    fun releaseOnTheTrashBeforeStartCancelsRatherThanTaps() {
        assertEquals(ClipStage.CANCELLED, pressed().drag(-T, 0f, T).release().stage)
    }

    @Test
    fun zoomingWithTheTrashArmedKeepsIt() {
        assertTrue(recording().drag(-T, 0f, T).drag(-T, -T * 2, T).trashArmed)
    }

    @Test
    fun flipWhileHandsFreeSwitchesTheCameraAndKeepsRecording() {
        val locked = recording().release()
        val back = locked.flip()
        assertEquals(ClipCamera.BACK, back.camera)
        assertEquals(ClipStage.LOCKED, back.stage)
        assertTrue(back.recording)
        assertEquals(ClipCamera.FRONT, back.flip().camera)
    }

    @Test
    fun holdingLongThenReleasingGoesHandsFree() {
        val held = recording().at(ClipStartDelay + 1.seconds).at(ClipStartDelay + 10.seconds)
        val locked = held.release()
        assertEquals(ClipStage.LOCKED, locked.stage)
        assertTrue(locked.recording)
    }

    @Test
    fun handsFreeIgnoresDragsAndEndsBySendOrCancel() {
        val locked = recording().release()
        assertEquals(locked, locked.drag(-T, 0f, T))
        assertEquals(ClipStage.SENT, locked.at(10.seconds).send().stage)
        assertEquals(ClipStage.CANCELLED, locked.at(10.seconds).cancel().stage)
    }

    @Test
    fun pressingTheDiscWhileHandsFreeHoldsAgainWithTheRecordingRunning() {
        val locked = recording().release()
        val held = locked.press(pressAt + 20.seconds)
        assertEquals(ClipStage.HOLDING, held.stage)
        assertTrue(held.recording)
        assertEquals(locked.startedAt, held.startedAt)
        assertEquals(locked.recorded, held.recorded)
        assertEquals(held, held.at(20.seconds, 19.seconds))
        assertEquals(ClipStage.LOCKED, held.release().stage)
        assertTrue(held.release().recording)
    }

    @Test
    fun heldAgainTakesTheHoldGestures() {
        val held = recording().release().press(pressAt + 20.seconds)
        assertEquals(ClipCamera.BACK, held.drag(FLIP, 0f, T).camera)
        assertTrue(held.drag(0f, -T * 4, T).zooming)
        assertEquals(0f, held.drag(0f, T * 3, T).pullY)
        assertEquals(ClipStage.CANCELLED, held.drag(-T, 0f, T).release().stage)
        assertEquals(ClipStage.LOCKED, held.drag(FLIP, 0f, T).release().stage)
    }

    @Test
    fun anInterruptedHoldAgainStaysHandsFreeWithTheRecordingRunning() {
        val held = recording().release().press(pressAt + 20.seconds).drag(-FLIP, -T, T)
        val kept = held.interrupt(5.seconds)
        assertEquals(ClipStage.LOCKED, kept.stage)
        assertTrue(kept.recording)
        assertEquals(0f, kept.pullX)
        assertFalse(kept.trashArmed)
        assertFalse(kept.heldAgain)
    }

    @Test
    fun anInterruptedFirstHoldKeepsWhatItRecorded() {
        listOf(recording(), recording().drag(FLIP, 0f, T), recording().drag(-T, 0f, T)).forEach { held ->
            val kept = held.interrupt(5.seconds)
            assertEquals(ClipStage.LOCKED, kept.stage)
            assertTrue(kept.recording)
            assertEquals(0f, kept.pullX)
            assertFalse(kept.trashArmed)
        }
    }

    @Test
    fun anInterruptedFirstHoldWithNothingRecordedIsCancelled() {
        assertEquals(ClipStage.CANCELLED, pressed().interrupt(Duration.ZERO).stage)
        assertEquals(ClipStage.CANCELLED, recording().interrupt(Duration.ZERO).stage)
    }

    @Test
    fun aSecondHoldAgainIsInterruptedBackToHandsFreeToo() {
        val again = recording().release().press(pressAt + 20.seconds).interrupt(5.seconds).press(pressAt + 30.seconds)
        assertEquals(ClipStage.LOCKED, again.interrupt(15.seconds).stage)
    }

    @Test
    fun anInterruptOfAnIdleGestureChangesNothing() {
        assertEquals(ClipGesture(), ClipGesture().interrupt(Duration.ZERO))
    }

    @Test
    fun aTakeTurnsToPortraitOnlyOnceItsRecordingStops() {
        assertEquals(ScreenTurn.FREE, ClipGesture().turn)
        val locked = recording().release()
        listOf(pressed(), recording(), locked).forEach { assertEquals(ScreenTurn.HELD, it.turn) }
        val review = locked.pause(5.seconds)
        assertEquals(ScreenTurn.PORTRAIT, review.turn)
        listOf(review.send(), review.cancel()).forEach { assertEquals(ScreenTurn.HELD, it.turn) }
    }

    @Test
    fun heldAgainAtTheLimitPausesIntoTheReview() {
        val held = recording().release().press(pressAt + 20.seconds).drag(FLIP, -T, T)
        val limit = held.at(30.seconds, ClipMaxLength)
        assertEquals(ClipStage.REVIEWING, limit.stage)
        assertEquals(ClipMaxLength, limit.recorded)
        assertEquals(0f, limit.pullX)
        assertEquals(limit, limit.release())
    }

    @Test
    fun pauseWhileHandsFreeOpensTheReviewWithTheLengthFrozen() {
        val locked = recording().release()
        val review = locked.pause(5.seconds)
        assertEquals(ClipStage.REVIEWING, review.stage)
        assertFalse(review.recording)
        assertTrue(review.revealed)
        assertTrue(review.resumable)
        assertEquals(5.seconds, review.recorded)
        assertEquals(review, review.at(ClipMaxLength * 2).flip().drag(T, 0f, T).release())
        assertEquals(ClipStage.SENT, review.send().stage)
        assertEquals(ClipStage.CANCELLED, review.cancel().stage)
    }

    @Test
    fun tickChangesNothingOutsideCapture() {
        val review = recording().release().pause(5.seconds)
        val sent = review.send()
        val cancelled = pressed().cancel()
        listOf(review, sent, cancelled).forEach { assertEquals(it, it.at(10.minutes, ClipMaxLength)) }
    }

    @Test
    fun resumeKeepsTheRecordedLengthUntilTheNextPause() {
        val review = recording().release().pause(5.seconds)
        val resumed = review.resume(pressAt + 20.seconds)
        assertEquals(ClipStage.LOCKED, resumed.stage)
        assertTrue(resumed.recording)
        assertEquals(5.seconds, resumed.recorded)
        assertEquals(8.seconds, resumed.pause(8.seconds).recorded)
        assertEquals(ClipStage.SENT, resumed.send().stage)
    }

    @Test
    fun limitFollowsWhatWasRecordedNotTheClock() {
        val resumed = recording().release().pause(50.seconds).resume(pressAt + 2.minutes)
        assertEquals(ClipStage.LOCKED, resumed.at(10.minutes, ClipMaxLength - 1.milliseconds).stage)
        val full = resumed.at(10.minutes, ClipMaxLength)
        assertEquals(ClipStage.REVIEWING, full.stage)
        assertEquals(ClipMaxLength, full.recorded)
        assertFalse(full.resumable)
        assertEquals(full, full.resume(pressAt + 3.minutes))
    }

    @Test
    fun leavingTheAppPausesAHandsFreeClipInsteadOfDroppingIt() {
        val locked = recording().release()
        val review = locked.background(5.seconds)
        assertEquals(ClipStage.REVIEWING, review.stage)
        assertEquals(5.seconds, review.recorded)
        assertEquals(review, review.background(1.minutes))
    }

    @Test
    fun leavingTheAppPausesARecordedHoldIntoTheReview() {
        listOf(recording(), recording().release().press(pressAt + 20.seconds).drag(-FLIP, -T, T)).forEach { held ->
            val review = held.background(5.seconds)
            assertEquals(ClipStage.REVIEWING, review.stage)
            assertEquals(5.seconds, review.recorded)
            assertEquals(0f, review.pullX)
        }
    }

    @Test
    fun aTouchCancelledAfterTheReviewKeepsTheTake() {
        val review = recording().background(5.seconds)
        assertEquals(review, review.interrupt(5.seconds))
    }

    @Test
    fun leavingTheAppCancelsAHoldAndALockBeforeRecording() {
        assertEquals(ClipStage.CANCELLED, pressed().background(Duration.ZERO).stage)
        assertEquals(ClipStage.CANCELLED, recording().background(Duration.ZERO).stage)
        assertEquals(ClipStage.CANCELLED, ClipGesture().startLocked(pressAt).background(Duration.ZERO).stage)
    }

    @Test
    fun aFailedSendReturnsToTheReviewWithTheTakeLength() {
        val sent = recording().release().pause(5.seconds).send()
        val review = sent.unsent(4.seconds)
        assertEquals(ClipStage.REVIEWING, review.stage)
        assertFalse(review.recording)
        assertEquals(4.seconds, review.recorded)
        assertTrue(review.resumable)
        assertEquals(ClipStage.SENT, review.send().stage)
    }

    @Test
    fun onlyASentClipCanComeBackUnsent() {
        val locked = recording().release()
        assertEquals(locked, locked.unsent(4.seconds))
        val cancelled = locked.cancel()
        assertEquals(cancelled, cancelled.unsent(4.seconds))
    }

    @Test
    fun pauseBeforeAnythingIsRecordedCancels() {
        assertEquals(ClipStage.CANCELLED, ClipGesture().startLocked(pressAt).pause(Duration.ZERO).stage)
    }

    @Test
    fun pauseAndResumeAreIgnoredWhileHolding() {
        assertEquals(recording(), recording().pause(5.seconds).resume(pressAt + 6.seconds))
    }

    @Test
    fun sendBeforeAnythingIsRecordedCancels() {
        assertEquals(ClipStage.CANCELLED, ClipGesture().startLocked(pressAt).send().stage)
    }

    @Test
    fun limitOpensTheReviewOfAHeldClip() {
        val start = ClipStartDelay
        assertEquals(ClipStage.HOLDING, recording().at(start + ClipMaxLength, ClipMaxLength - 1.milliseconds).stage)
        val review = recording().at(start + ClipMaxLength, ClipMaxLength)
        assertEquals(ClipStage.REVIEWING, review.stage)
        assertEquals(ClipMaxLength, review.recorded)
        assertEquals(ClipStage.REVIEWING, recording().drag(FLIP, 0f, T).at(start + ClipMaxLength, ClipMaxLength).stage)
    }

    @Test
    fun limitOpensTheReviewOfAHandsFreeClip() {
        val start = ClipStartDelay
        val locked = recording().release()
        assertEquals(ClipStage.LOCKED, locked.at(start + ClipMaxLength, ClipMaxLength - 1.milliseconds).stage)
        val review = locked.at(start + ClipMaxLength, ClipMaxLength + 40.milliseconds)
        assertEquals(ClipStage.REVIEWING, review.stage)
        assertEquals(ClipMaxLength, review.recorded)
    }

    @Test
    fun finishedGestureIgnoresInput() {
        val cancelled = recording().cancel()
        assertEquals(cancelled, cancelled.drag(0f, -T, T).flip().release().cancel().at(ClipMaxLength * 2).press(10.seconds))
    }

    @Test
    fun startingLockedShowsTheControlsAndRecordsWithoutAHold() {
        val locked = ClipGesture().startLocked(pressAt)
        assertEquals(ClipStage.LOCKED, locked.stage)
        assertTrue(locked.revealed)
        assertTrue(locked.at(ClipStartDelay).recording)
        assertEquals(ClipStage.SENT, locked.at(ClipStartDelay).send().stage)
        assertEquals(ClipStage.CANCELLED, locked.send().stage)
        assertEquals(recording(), recording().startLocked(pressAt))
    }

    @Test
    fun zoomStepsHideWhenTheCameraCannotReachTheSecondStep() {
        assertEquals(emptyList(), zoomSteps(1f, 1f))
        assertEquals(emptyList(), zoomSteps(1f, 1.8f))
        assertEquals(listOf(1f, 2f), zoomSteps(1f, 4f))
        assertEquals(listOf(1f, 2f, 5f), zoomSteps(1f, 30f))
    }

    @Test
    fun zoomStepsStartAtTheUltraWideWhenTheCameraZoomsBelowOne() {
        assertEquals(listOf(0.7f, 1f, 2f, 5f), zoomSteps(0.7f, 30f))
        assertEquals(listOf(0.7f, 1f), zoomSteps(0.7f, 1f))
        assertEquals(listOf(1f, 2f, 5f), zoomSteps(0.98f, 30f))
    }

    @Test
    fun zoomStepLabelsCarryXOnlyOnTheSelectedChip() {
        assertEquals("0.7", zoomStepLabel(0.7f, selected = false, separator = "."))
        assertEquals("0.7x", zoomStepLabel(0.7f, selected = true, separator = "."))
        assertEquals("0.6", zoomStepLabel(0.6f, selected = false, separator = "."))
        assertEquals("2", zoomStepLabel(2f, selected = false, separator = "."))
        assertEquals("1x", zoomStepLabel(1f, selected = true, separator = "."))
        assertEquals("0,7x", zoomStepLabel(0.7f, selected = true, separator = ","))
    }

    @Test
    fun zoomStepAtPicksTheLastStepReached() {
        val steps = listOf(1f, 2f, 5f)
        assertEquals(1f, zoomStepAt(1f, steps))
        assertEquals(1f, zoomStepAt(1.9f, steps))
        assertEquals(2f, zoomStepAt(1.98f, steps))
        assertEquals(2f, zoomStepAt(2.6f, steps))
        assertEquals(5f, zoomStepAt(12f, steps))
        assertEquals(null, zoomStepAt(0.6f, steps))
    }

    @Test
    fun clipsCountAsTriedOnceTheFirstRecordingHoldEnds() {
        assertEquals(0, ClipHints().after(recording()).tried)
        assertEquals(0, ClipHints().after(pressed().release()).tried)
        assertEquals(1, ClipHints().after(recording().release()).tried)
    }

    @Test
    fun hintsSyncLoadsTheRecordedValueFirst() {
        val sync = ClipHintsSync(ClipHints())
        assertEquals(ClipHints.Learned, sync.resolve(ClipHints(), ClipHints.Learned))
    }

    @Test
    fun hintsSyncPrefersTheControlWhenBothChangedAtOnce() {
        val sync = ClipHintsSync(ClipHints.Learned, ClipHints.Learned)
        assertEquals(ClipHints(), sync.resolve(ClipHints(), ClipHints(tried = 2)))
    }

    @Test
    fun steadyGestureDoesNotChangeWhileTheFingerMoves() {
        val control = ClipControl()
        control.press()
        val before = control.steady
        control.drag(10f, -20f, T)
        control.drag(30f, -40f, T)
        assertEquals(before, control.steady)
        assertEquals(-0.4f, control.gesture.pullY)
    }

    @Test
    fun theSwipeHintsKeepThePullAfterTheFingerLifts() {
        val control = ClipControl()
        control.press()
        control.drag(30f, -40f, T)
        val held = control.gesture
        control.release()
        assertEquals(held, control.swiped)

        control.reset()
        control.startLocked()
        assertEquals(control.gesture, control.swiped)
    }
}
