package app.fresence.ui.room.clip

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.ClipFrames
import app.fresence.ui.platform.ClipOutcome
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import app.fresence.ui.room.ClipSender
import app.fresence.ui.room.SendChoice
import app.fresence.uikit.Answer
import app.fresence.uikit.Haptic
import app.fresence.uikit.snapshot.snapshotFlow
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val Frame = 16.milliseconds

private object NoRooms : SendChoice {
    override val targets = emptyList<RoomChoice>()
    override val chosen = emptySet<RoomId>()
    override val canPost = true
}

private class Outbox : ClipSender {
    val delivered = mutableListOf<String>()
    var accepts = true
    var resets = 0
    override val uiState = MutableStateFlow<SendChoice>(NoRooms)
    override val sendFailure = Answer<ClientError> { Duration.ZERO }

    override fun toggle(target: RoomId) {}

    override fun resetChoice() {
        resets++
    }

    override suspend fun deliver(file: LocalFile, kind: MediaKind, cover: ImageBitmap?, quiet: Boolean): UploadId? {
        delivered += file.path
        return UploadId(file.path).takeIf { accepts }
    }
}

private class StillScreen : ClipScreen {
    val played = mutableListOf<Haptic>()
    override val canFly = false
    override val cover: ImageBitmap? = null

    override suspend fun fly(frames: ClipFrames, still: Pair<String, Duration>?) {}

    override suspend fun coverWith(file: String) {}

    override suspend fun comeBack() {}

    override suspend fun fadeOut() {}

    override fun play(haptic: Haptic) {
        played += haptic
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class ClipShootTest {
    private val frameClock = BroadcastFrameClock()
    private var frameTime = Duration.ZERO
    private val session = FakeClipSession()
    private val outbox = Outbox()
    private val screen = StillScreen()

    private fun TestScope.frames(time: Duration) = repeat((time / Frame).toInt()) {
        Snapshot.sendApplyNotifications()
        runCurrent()
        frameTime += Frame
        frameClock.sendFrame(frameTime.inWholeNanoseconds)
        runCurrent()
    }

    // What the overlay runs: the frame loop and the camera, each only while the gesture asks for it.
    private fun TestScope.overlay(session: ClipSession, screenScope: CoroutineScope = backgroundScope): ClipControl {
        val control = ClipControl(scope = screenScope)
        backgroundScope.launch(frameClock) {
            launch { snapshotFlow { control.gesture.capturing }.distinctUntilChanged().collectLatest { if (it) control.capture(session) } }
            snapshotFlow { control.gesture.wantsCamera }.distinctUntilChanged().collectLatest { if (it) control.takeFlow.shoot(session) }
        }
        return control
    }

    private fun TestScope.followed(script: FakeClipSession.() -> Unit = {}): Pair<ClipControl, FakeClipSession> {
        lateinit var control: ClipControl
        val timed = FakeClipSession { control.now }.apply(script)
        control = overlay(timed)
        backgroundScope.launch { snapshotFlow { control.gesture.stage }.collect { control.takeFlow.follow(it, timed, outbox, screen) } }
        return control to timed
    }

    private fun TestScope.handsFree(control: ClipControl, held: Duration) {
        control.press()
        frames(held)
        control.release()
        frames(Frame)
    }

    private fun TestScope.lockedTake(script: FakeClipSession.() -> Unit): Pair<ClipControl, FakeClipSession> =
        followed(script).also { (control, _) -> handsFree(control, 2.seconds) }

    @Test
    fun aSendInFlightIsDeliveredAfterItsScreenIsDestroyed() = runTest {
        val screenScope = CoroutineScope(backgroundScope.coroutineContext + Job())
        val finishing = CompletableDeferred<Unit>()
        val control = overlay(session, screenScope)
        session.onFinish = { finishing.await() }
        handsFree(control, 2.seconds)
        control.takeFlow.send(session, outbox, screen)

        screenScope.cancel()
        finishing.complete(Unit)
        runCurrent()

        assertEquals(listOf("clip-sent.mp4"), outbox.delivered)
    }

    @Test
    fun aRecordedHoldIsKeptInReviewWhenTheAppIsLeft() = runTest {
        val (control, timed) = followed()
        control.press()
        frames(2.seconds)
        control.background()
        frames(100.milliseconds)
        control.interrupt()
        frames(100.milliseconds)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
        assertEquals(0, timed.discarded)
        assertNotNull(control.takeFlow.phase.editor)
    }

    @Test
    fun aFirstHoldIsKeptInReviewWhenHomeTakesTheTouchBeforeTheAppStops() = runTest {
        val (control, timed) = followed()
        control.press()
        frames(2.seconds)
        control.interrupt()
        frames(300.milliseconds)
        control.background()
        frames(100.milliseconds)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
        assertEquals(0, timed.discarded)
        assertNotNull(control.takeFlow.phase.editor)
    }

    @Test
    fun aReturningOverlayKeepsTheRoomsChosenForTheTake() = runTest {
        val (control, _) = lockedTake {}
        control.takeFlow.enter(outbox)
        control.pause()
        frames(100.milliseconds)
        control.takeFlow.enter(outbox)
        control.resume()
        frames(1.seconds)
        control.takeFlow.enter(outbox)
        assertEquals(1, outbox.resets)
        control.cancel()
        frames(100.milliseconds)
        control.takeFlow.enter(outbox)
        assertEquals(2, outbox.resets)
    }

    @Test
    fun aFailedJoinKeepsTheTakeForTheNextSend() = runTest {
        val (control, timed) = lockedTake { failingPauses = 1 }
        control.pause()
        frames(100.milliseconds)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
        assertEquals(0, timed.discarded)
        assertNull(control.takeFlow.phase.editor)
        assertEquals(listOf(Haptic.SEND_FAILED), screen.played)
        control.takeFlow.send(timed, outbox, screen)
        frames(100.milliseconds)
        assertEquals(listOf("clip-sent.mp4"), outbox.delivered)
    }

    @Test
    fun recordMoreAfterAFailedJoinKeepsTheParts() = runTest {
        val (control, timed) = lockedTake { failingPauses = 1 }
        control.pause()
        frames(100.milliseconds)
        val before = control.elapsed
        control.resume()
        frames(1.seconds)
        control.pause()
        frames(100.milliseconds)
        assertEquals(0, timed.discarded)
        assertTrue(assertNotNull(control.takeFlow.phase.editor).take.length > before)
    }

    @Test
    fun aSendThatCannotJoinKeepsTheTakeAndAnswersOnce() = runTest {
        val (control, timed) = lockedTake {
            failingFinishes = 1
            failingPauses = 2
        }
        control.takeFlow.send(timed, outbox, screen)
        frames(100.milliseconds)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
        assertEquals(0, timed.discarded)
        assertEquals(listOf(Haptic.SEND_FAILED), screen.played)
        control.takeFlow.send(timed, outbox, screen)
        frames(100.milliseconds)
        assertEquals(listOf("clip-sent.mp4"), outbox.delivered)
    }

    @Test
    fun aRefusedSendAfterTrimAndRecordMoreKeepsAFiniteLength() = runTest {
        val (control, timed) = lockedTake {}
        control.pause()
        frames(100.milliseconds)
        val trimmed = assertNotNull(control.takeFlow.phase.editor)
        trimmed.edits = trimmed.edits.commit(trimmed.edits.startAt(200.milliseconds))
        control.resume()
        frames(1.seconds)
        outbox.accepts = false
        control.takeFlow.send(timed, outbox, screen)
        frames(100.milliseconds)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
        val recorded = control.elapsed
        val review = assertNotNull(control.takeFlow.phase.editor)
        assertEquals(recorded, review.take.length)
        assertEquals(ClipCut(200.milliseconds, recorded), review.cut)
        outbox.accepts = true
        control.takeFlow.send(timed, outbox, screen)
        frames(100.milliseconds)
        assertEquals(ClipCut(200.milliseconds, recorded), timed.cuts.last())
        assertEquals(2, outbox.delivered.size)
    }

    @Test
    fun aCameraThatFailsToOpenStopsTheTimer() = runTest {
        session.opens = false
        val control = overlay(session)
        handsFree(control, 2.seconds)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
    }

    @Test
    fun aRecordingThatFailsToStartUnderAHoldStopsTheTimerAfterTheRelease() = runTest {
        session.starts = false
        val control = overlay(session)
        control.press()
        frames(1.seconds)
        assertEquals(ClipStage.HOLDING, control.gesture.stage)
        control.release()
        frames(100.milliseconds)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
    }

    @Test
    fun aTapStillOpensTheMenuWhenTheCameraFails() = runTest {
        session.opens = false
        val control = overlay(session)
        control.press()
        frames(300.milliseconds)
        control.release()
        frames(100.milliseconds)
        assertEquals(ClipStage.TAPPED, control.gesture.stage)
    }

    @Test
    fun aFlipDuringAColdStartStillStartsOnAnOpenCamera() = runTest {
        val opening = CompletableDeferred<Unit>()
        val calls = mutableListOf<String>()
        val control = overlay(
            object : ClipSession by session {
                override suspend fun use(camera: ClipCamera): ClipOutcome {
                    opening.await()
                    calls += camera.name
                    return ClipOutcome.DONE
                }

                override suspend fun start(): ClipOutcome {
                    calls += "start"
                    return ClipOutcome.DONE
                }
            },
        )
        handsFree(control, 1.seconds)
        control.flip()
        frames(100.milliseconds)
        opening.complete(Unit)
        frames(100.milliseconds)
        assertEquals(listOf("FRONT", "BACK", "start"), calls)
    }

    @Test
    fun aFailedFlipGoesOnRecordingOnThePreviousCamera() = runTest {
        val control = overlay(
            object : ClipSession by session {
                override suspend fun use(camera: ClipCamera) = if (camera == ClipCamera.BACK) ClipOutcome.FAILED else session.use(camera)
            },
        )
        handsFree(control, 1.seconds)
        control.flip()
        frames(100.milliseconds)
        assertEquals(ClipStage.LOCKED, control.gesture.stage)
        assertEquals(ClipCamera.FRONT, control.gesture.camera)
        assertEquals(ClipCamera.FRONT, control.camera)
        assertEquals(listOf(ClipCamera.FRONT, ClipCamera.FRONT), session.used)
    }

    @Test
    fun aFlipThatLosesBothCamerasStopsTheTakeIntoReview() = runTest {
        var lost = false
        val control = overlay(
            object : ClipSession by session {
                override suspend fun use(camera: ClipCamera) = if (lost) ClipOutcome.FAILED else session.use(camera)
            },
        )
        handsFree(control, 1.seconds)
        lost = true
        control.flip()
        frames(100.milliseconds)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
    }

    @Test
    fun recordMoreOnASlowCameraDoesNotRunTheClockAhead() = runTest {
        lateinit var control: ClipControl
        val timed = FakeClipSession { control.now }
        control = overlay(timed)
        handsFree(control, 58.seconds)
        control.pause()
        frames(100.milliseconds)
        timed.pause()
        timed.warmingUp = true
        control.resume()
        frames(5.seconds)
        assertEquals(ClipStage.LOCKED, control.gesture.stage)
    }

    @Test
    fun aRecordingThatStopsByItselfStopsTheTimer() = runTest {
        val control = overlay(session)
        handsFree(control, 1.seconds)
        session.broken = true
        frames(100.milliseconds)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
    }
}
