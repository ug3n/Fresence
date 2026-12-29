package app.fresence.ui.media.capture

import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.fresence.model.RoomId
import app.fresence.ui.platform.ClipCamera
import okio.ByteString.Companion.encodeUtf8
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

private const val SEED = 20261230
private const val RUNS = 200
private const val MOVES = 150
private val Doubling = 64.dp
private val Zooms = 0.6f..5f
private val Friends = RoomId("friends".encodeUtf8())

class CaptureStateTest {
    private val rest = CaptureState(Friends, CaptureStage.Rest)
    private val held = rest.press(Duration.ZERO).tick(CaptureHoldDelay).state

    private fun CaptureState.pull(x: Int = 0, y: Int = 0) = drag(DpOffset(x.dp, y.dp))

    private fun CaptureState.tap() = press(Duration.ZERO).release()

    @Test
    fun aTapInPhotoTakesAPhotoAndTheNextPressStartsAtOnce() {
        val step = rest.tap()
        assertEquals(CaptureStep(rest, CaptureOrder.PHOTO), step)
        assertEquals(CaptureOrder.PHOTO, step.state.tap().order)
    }

    @Test
    fun aHoldRecordsAndReleaseSendsInBothModes() {
        for (mode in CaptureMode.entries) {
            val pressed = rest.choose(mode).press(Duration.ZERO)
            assertEquals(null, pressed.tick(CaptureHoldDelay - 1.milliseconds).order)
            val started = pressed.tick(CaptureHoldDelay)
            assertEquals(CaptureOrder.RECORD, started.order)
            assertEquals(CaptureStep(rest.choose(mode), CaptureOrder.SEND), started.state.release())
        }
    }

    @Test
    fun aTapInVideoStartsAndTheNextTapSends() {
        val started = rest.choose(CaptureMode.VIDEO).tap()
        assertEquals(CaptureOrder.RECORD, started.order)
        assertEquals(CaptureStage.HandsFree, started.state.stage)
        assertTrue(started.state.press(Duration.ZERO).showsStop, "the shutter keeps its stop icon under the finger")
        assertEquals(CaptureOrder.SEND, started.state.tap().order)
    }

    @Test
    fun aTapOnTheRoomButtonOnlyOpensAndAHoldOpensRecording() {
        val closed = CaptureState(Friends)
        assertFalse(closed.press(Duration.ZERO).open)
        assertEquals(CaptureStep(rest), closed.tap())
        val step = closed.press(Duration.ZERO).tick(CaptureHoldDelay)
        assertEquals(CaptureOrder.RECORD, step.order)
        assertTrue(step.state.open)
    }

    @Test
    fun leftDiscardsUnlessTheFingerCameBack() {
        val armed = held.pull(x = -70)
        assertEquals(1f, armed.discardReach)
        assertEquals(CaptureOrder.DISCARD, armed.release().order)
        assertEquals(CaptureOrder.DISCARD, armed.pull(x = -60).release().order)
        assertEquals(CaptureOrder.SEND, armed.pull(x = -50).release().order)
    }

    @Test
    fun rightFlipsOncePerPull() {
        val flipped = held.pull(x = 70)
        assertEquals(ClipCamera.FRONT, flipped.camera)
        assertEquals(ClipCamera.FRONT, flipped.pull(x = 60).pull(x = 75).camera)
        assertEquals(ClipCamera.BACK, flipped.pull(x = 20).pull(x = 70).camera)
    }

    @Test
    fun aFingerComingDownFromTheZoomOnTheRightDoesNotFlip() {
        val zoomed = held.pull(y = -120).pull(x = 90, y = -120)
        assertEquals(0f, zoomed.flipReach)
        val lowered = zoomed.pull(x = 90)
        assertEquals(ClipCamera.BACK, lowered.camera)
        assertEquals(ClipCamera.FRONT, lowered.pull(x = 0).pull(x = 70).camera)
    }

    @Test
    fun upZoomsFromTheChosenLensAndReleaseReturnsToIt() {
        val chosen = rest.choose(2f)
        val holding = chosen.press(Duration.ZERO).tick(CaptureHoldDelay).state
        assertEquals(2f, holding.pull(y = -40).zoom(Doubling, Zooms))
        assertEquals(4f, holding.pull(y = -104).zoom(Doubling, Zooms))
        assertEquals(5f, holding.pull(y = -400).zoom(Doubling, Zooms))
        assertEquals(2f, holding.pull(y = -104).release().state.zoom(Doubling, Zooms))
        assertEquals(1f, chosen.fitTo(listOf(1f)).lens)
    }

    @Test
    fun aSwipeOffTheShutterTakesNoPhoto() {
        assertEquals(CaptureStep(rest), rest.press(Duration.ZERO).pull(x = 60).release())
    }

    @Test
    fun aTouchTakenByTheSystemKeepsTheRecordingAndSendsNothing() {
        assertEquals(CaptureStage.HandsFree, held.interrupt().stage)
        assertEquals(CaptureStage.Rest, rest.press(Duration.ZERO).interrupt().stage)
        assertEquals(CaptureStage.Closed, CaptureState(Friends).press(Duration.ZERO).interrupt().stage)
    }

    @Test
    fun theLimitSendsAndTheLateReleaseDoesNothing() {
        val ended = held.limitReached()
        assertEquals(CaptureOrder.SEND, ended.order)
        assertEquals(CaptureStep(rest), ended.state.release())
    }

    @Test
    fun aBlockedCameraOpensButTakesNothing() {
        for (block in CaptureBlock.entries) {
            val blocked = rest.copy(blocked = block)
            assertEquals(CaptureStep(blocked), blocked.tap())
            assertEquals(blocked, blocked.flip().toggleFlash().choose(2f))
            assertEquals(CaptureStep(blocked), blocked.copy(stage = CaptureStage.Closed).press(Duration.ZERO).tick(CaptureHoldDelay))
            assertEquals(CaptureOrder.SEND, held.copy(blocked = block).release().order)
        }
    }

    @Test
    fun backTakesOneStep() {
        assertEquals(CaptureStep(rest, CaptureOrder.DISCARD), held.back())
        assertEquals(CaptureStep(rest), rest.look().back())
        assertEquals(CaptureStage.Closed, rest.back().state.stage)
    }

    @Test
    fun aLongVideoClipCutShortIsSentAndOnlyDiscardThrowsItAway() {
        val filming = rest.copy(mode = CaptureMode.VIDEO).tap().state
        for (clip in listOf(filming, filming.press(Duration.ZERO))) {
            for (step in listOf(clip.back(), clip.background(), clip.cutShort())) assertEquals(CaptureOrder.SEND, step.order)
            assertEquals(CaptureOrder.DISCARD, clip.discard().order)
        }
    }

    @Test
    fun aHoldCutShortIsDiscardedEvenAfterTheSystemTookTheTouch() {
        for (hold in listOf(held, held.interrupt(), held.copy(mode = CaptureMode.VIDEO))) {
            for (step in listOf(hold.back(), hold.background(), hold.cutShort())) assertEquals(CaptureOrder.DISCARD, step.order)
        }
    }

    @Test
    fun aVideoHoldWhoseTouchTheSystemTookIsNotSentAsALongClip() {
        val lost = held.copy(mode = CaptureMode.VIDEO).interrupt()
        for (hold in listOf(lost, lost.press(Duration.ZERO), lost.press(Duration.ZERO).interrupt())) {
            for (step in listOf(hold.back(), hold.background(), hold.cutShort())) assertEquals(CaptureOrder.DISCARD, step.order)
        }
    }

    @Test
    fun anyOrderOfTouchesEndsEveryRecordingExactlyOnce() {
        for (run in 0 until RUNS) {
            val random = Random(SEED + run)
            var state = CaptureState(Friends)
            var recording = false
            var now = Duration.ZERO
            val trail = mutableListOf<String>()
            repeat(MOVES) {
                val (name, step) = state.anyMove(random, now)
                trail += name
                val told = "seed ${SEED + run}: ${trail.takeLast(12)}"
                when (step.order) {
                    CaptureOrder.PHOTO -> assertFalse(recording, told)
                    CaptureOrder.RECORD -> assertFalse(recording, told).also { recording = true }
                    CaptureOrder.SEND, CaptureOrder.DISCARD -> assertTrue(recording, told).also { recording = false }
                    null -> Unit
                }
                state = step.state
                assertEquals(recording, state.recording, told)
                assertTrue(state.zoom(Doubling, Zooms) in Zooms, told)
                assertTrue(state.discardReach == 0f || state.flipReach == 0f, told)
                now += random.nextInt(0, 250).milliseconds
            }
        }
    }

    private fun CaptureState.anyMove(random: Random, now: Duration): Pair<String, CaptureStep> = when (random.nextInt(14)) {
        0, 1, 2 -> "press" to CaptureStep(press(now))
        3, 4 -> "drag" to CaptureStep(pull(random.nextInt(-160, 160), random.nextInt(-400, 80)))
        5, 6 -> "tick" to tick(now)
        7, 8 -> "release" to release()
        9 -> "interrupt" to CaptureStep(interrupt())
        10 -> "back" to if (random.nextInt(4) == 0) back() else background()
        11 -> "limit" to if (random.nextBoolean()) limitReached() else cutShort()
        12 -> "tiles" to CaptureStep(choose(CaptureMode.entries.random(random)).flip().toggleFlash().choose(listOf(0.6f, 1f, 2f, 5f).random(random)))
        else -> "look" to CaptureStep(if (random.nextBoolean()) look() else returnToCamera())
    }
}
