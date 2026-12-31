package app.fresence.ui.media.capture

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.media.MAX_POSTS
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipCamera
import app.fresence.ui.platform.FakeClipSession
import app.fresence.ui.platform.StillShot
import app.fresence.ui.room.clip.ClipMaxLength
import app.fresence.uikit.Haptics
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class CaptureControlTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private var now = Duration.ZERO
    private val session = FakeClipSession { now }
    private lateinit var shots: CaptureShots
    private val felt = mutableListOf<HapticFeedbackType>()
    private val deleted = mutableListOf<String>()
    private val haptics = Haptics(
        null,
        object : HapticFeedback {
            override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                felt += hapticFeedbackType
            }
        },
    )

    private fun TestScope.camera(): CaptureControl {
        shots = closing(CaptureShots(agent, clock))
        return CaptureControl(CaptureState(Sample.friends, CaptureStage.Rest), shots, haptics, backgroundScope, deleted::add).also {
            it.attach(session, 64.dp)
            backgroundScope.launch { it.watch() }
            runCurrent()
        }
    }

    private fun CaptureControl.after(time: Duration) {
        now += time
        frame(now)
    }

    private fun CaptureControl.hold() {
        press()
        after(CaptureHoldDelay)
    }

    @Test
    fun aHoldLetGoBeforeTheRecorderStartedIsStillSent() = runTestOnMain {
        val control = camera()
        val starting = CompletableDeferred<Unit>()
        session.onStart = { starting.await() }
        control.hold()
        control.release()
        assertEquals(0, session.detached)
        starting.complete(Unit)
        runCurrent()
        assertEquals(1, session.detached)
        assertEquals(1, shots.ui.shots.size)
    }

    @Test
    fun aShotTileKeepsTheFrameTheShotBeganWithWhileItsFileIsNotFinished() = runTestOnMain {
        val control = camera()
        session.onFinish = { awaitCancellation() }
        val photoFrame = ImageBitmap(1, 1)
        val firstClipFrame = ImageBitmap(1, 1)

        session.shown = photoFrame
        control.press()
        control.release()
        session.shown = firstClipFrame
        control.hold()
        runCurrent()
        session.shown = ImageBitmap(1, 1)
        control.release()
        runCurrent()

        assertEquals(setOf(photoFrame, firstClipFrame), shots.ui.shots.map { it.cover }.toSet())
    }

    @Test
    fun aPhotoIsInTheStripAtTheTapBeforeItsFileIsWritten() = runTestOnMain {
        val control = camera()
        val written = CompletableDeferred<Unit>()
        session.onShoot = { written.await() }
        session.shown = ImageBitmap(1, 1)
        control.press()
        control.release()
        runCurrent()
        val shot = shots.ui.shots.single()
        assertEquals(ShotPhase.Finishing, shot.phase)
        assertEquals(session.shown, shot.cover)
        written.complete(Unit)
        runCurrent()
        assertEquals(session.photoFile, shots.ui.shots.single { it.key == shot.key }.file)
    }

    @Test
    fun aPhotoTheCameraCouldNotTakeLeavesTheStripAndFeelsLikeAFailure() = runTestOnMain {
        val control = camera()
        val answered = CompletableDeferred<Unit>()
        session.onShoot = { answered.await() }
        session.photographs = false
        control.press()
        control.release()
        runCurrent()
        assertEquals(1, shots.ui.shots.size)
        felt.clear()
        answered.complete(Unit)
        runCurrent()
        assertEquals(emptyList(), shots.ui.shots)
        assertEquals(listOf(HapticFeedbackType.Reject), felt)
    }

    @Test
    fun aPhotoTakenBackBeforeItsFileIsWrittenIsNotSentAndItsFileIsDeleted() = runTestOnMain {
        val control = camera()
        val queued = agent.model.value.media.uploads
        val written = CompletableDeferred<Unit>()
        session.onShoot = { written.await() }
        control.press()
        control.release()
        runCurrent()
        shots.undo(shots.ui.shots.single().key)
        written.complete(Unit)
        runCurrent()
        assertEquals(emptyList(), shots.ui.shots)
        assertEquals(listOf(session.photoFile), deleted)
        assertEquals(queued, agent.model.value.media.uploads)
    }

    @Test
    fun theNextShotDoesNotWaitForTheClipOrThePhotoBefore() = runTestOnMain {
        val control = camera()
        session.onFinish = { awaitCancellation() }
        session.onShoot = { awaitCancellation() }
        control.hold()
        control.release()
        control.press()
        control.release()
        control.hold()
        runCurrent()
        assertEquals(1, session.photographed)
        assertEquals(2, session.started)
        assertEquals(CaptureStage.Holding(), control.state.stage)
    }

    @Test
    fun theLengthOfTheClipBeforeDoesNotEndTheNextOne() = runTestOnMain {
        val control = camera()
        control.hold()
        runCurrent()
        val starting = CompletableDeferred<Unit>()
        session.onStart = { starting.await() }
        control.after(ClipMaxLength - 1.seconds)
        control.release()
        control.hold()
        runCurrent()
        control.after(2.seconds)
        assertEquals(CaptureStage.Holding(), control.state.stage)
        assertEquals(Duration.ZERO, control.meter.elapsed)
        starting.complete(Unit)
        runCurrent()
        control.after(1.seconds)
        assertTrue(control.meter.elapsed > Duration.ZERO)
    }

    @Test
    fun aClipOfFullLengthIsSentWithoutARelease() = runTestOnMain {
        val control = camera()
        control.hold()
        runCurrent()
        control.after(ClipMaxLength)
        runCurrent()
        assertEquals(CaptureStage.Rest, control.state.stage)
        assertEquals(1, shots.ui.shots.size)
        control.release()
        assertEquals(1, session.detached)
    }

    @Test
    fun aHoldThatStoppedByItselfIsThrownAway() = runTestOnMain {
        val control = camera()
        control.hold()
        runCurrent()
        control.after(3.seconds)
        session.broken = true
        control.after(16.milliseconds)
        runCurrent()
        assertEquals(CaptureStage.Rest, control.state.stage)
        assertEquals(1, session.discarded)
        assertTrue(shots.ui.shots.isEmpty())
    }

    @Test
    fun aLongVideoClipThatStoppedByItselfSendsWhatItHas() = runTestOnMain {
        val control = camera()
        control.film()
        runCurrent()
        control.after(3.seconds)
        session.broken = true
        control.after(16.milliseconds)
        runCurrent()
        assertEquals(CaptureStage.Rest, control.state.stage)
        assertEquals(1, shots.ui.shots.size)
    }

    @Test
    fun aClipThatStoppedByItselfAndIsSentDoesNotFeelLikeAFailure() = runTestOnMain {
        val control = camera()
        control.film()
        runCurrent()
        control.after(3.seconds)
        felt.clear()
        session.broken = true
        control.after(16.milliseconds)
        assertEquals(listOf(HapticFeedbackType.Confirm), felt)
    }

    @Test
    fun theGalleryDoesNotOpenUnderAFingerThatIsStillOnTheShutter() = runTestOnMain {
        val control = camera()
        var galleries = 0
        val actions = control.actions(CaptureActions(gallery = { galleries++ }))
        control.press()
        actions.gallery()
        assertEquals(0, galleries)

        control.after(CaptureHoldDelay)
        actions.gallery()
        actions.discard()
        assertEquals(0, galleries)
        assertEquals(CaptureStage.Holding(), control.state.stage)
    }

    @Test
    fun leavingTheAppSendsALongVideoClip() = runTestOnMain {
        val control = camera()
        control.film()
        runCurrent()
        control.background()
        runCurrent()
        assertEquals(1, session.detached)
        assertEquals(1, shots.ui.shots.size)
    }

    private fun CaptureControl.film() {
        actions(CaptureActions()).mode(CaptureMode.VIDEO)
        press()
        release()
    }

    @Test
    fun zoomTicksOncePerLensPassedNotOncePerWholeNumber() = runTestOnMain {
        session.maxZoom = 10f
        val control = camera()
        control.hold()
        runCurrent()
        felt.clear()
        (8..256 step 8).forEach { control.drag(DpOffset(0.dp, -it.dp)) }
        assertEquals(listOf(HapticFeedbackType.SegmentFrequentTick, HapticFeedbackType.SegmentFrequentTick), felt)
    }

    @Test
    fun theMaximumStopOfTheZoomSurvivesAReopenedCamera() = runTestOnMain {
        session.maxZoom = 10f
        val control = camera()
        control.actions(CaptureActions()).lens(10f)
        control.attach(FakeClipSession { now }.also { it.maxZoom = 10f }, 64.dp)
        runCurrent()
        assertEquals(10f, control.state.lens)
    }

    @Test
    fun aRecorderThatDoesNotStartReturnsTheCameraToRest() = runTestOnMain {
        val control = camera()
        session.starts = false
        control.hold()
        runCurrent()
        assertEquals(CaptureStage.Rest, control.state.stage)
        assertTrue(shots.ui.shots.isEmpty())
    }

    @Test
    fun aCameraThatDoesNotOpenLeavesTheOneBefore() = runTestOnMain {
        val control = camera()
        session.refused = ClipCamera.FRONT
        control.actions(CaptureActions()).flip()
        runCurrent()
        assertEquals(listOf(ClipCamera.BACK, ClipCamera.FRONT, ClipCamera.BACK), session.used)
        assertEquals(ClipCamera.BACK, control.state.camera)
        control.hold()
        runCurrent()
        assertEquals(1, session.started)
    }

    @Test
    fun anEmptiedShotPageAndItsShutterReturnToTheCamera() = runTestOnMain {
        val control = camera()
        val deletePost = { item: StripItem -> backgroundScope.launch { agent.deleteMedia((item as StripItem.Post).ref.id) }.let { } }
        val actions = control.actions(CaptureActions(delete = deletePost))
        control.press()
        control.release()
        runCurrent()
        actions.look()
        actions.camera()
        assertEquals(CaptureStage.Rest, control.state.stage)
        actions.look()
        assertEquals(CaptureStage.Looking, control.state.stage)
        shots.ui.items.forEach(actions.delete)
        runCurrent()
        assertTrue(shots.ui.items.isEmpty())
        assertEquals(CaptureStage.Rest, control.state.stage)
    }

    @Test
    fun aPhotoTakenRightBeforeTheCameraClosedStillGoesOut() = runTestOnMain {
        val control = camera()
        val written = CompletableDeferred<Unit>()
        session.onShoot = { written.await() }
        val before = shots.ui.items.size
        control.press()
        control.release()
        control.back()
        runCurrent()
        written.complete(Unit)
        runCurrent()
        assertEquals(CaptureStage.Closed, control.state.stage)
        assertEquals(before + 1, shots.ui.items.size)
    }

    @Test
    fun aCameraClosedBeforeItsSessionAttachedStillEndsTheVisit() = runTestOnMain {
        val control = camera()
        val starting = CompletableDeferred<Unit>()
        session.onStart = { starting.await() }
        control.hold()
        control.release()
        control.back()
        control.press()
        control.release()
        starting.complete(Unit)
        runCurrent()
        control.back()
        runCurrent()
        assertEquals(CaptureStage.Closed, control.state.stage)
        assertNull(shots.ui.undoable)
    }

    @Test
    fun aShotLandingInAReopenedCameraIsNotOfThatVisit() = runTestOnMain {
        val control = camera()
        val written = CompletableDeferred<Unit>()
        session.onShoot = { written.await() }
        control.press()
        control.release()
        control.back()
        control.press()
        control.release()
        written.complete(Unit)
        runCurrent()
        assertEquals(CaptureStage.Rest, control.state.stage)
        assertNull(shots.ui.undoable)
    }

    @Test
    fun aQueuedPhotoDroppedByClosingTheCameraFeelsLikeAFailure() = runTestOnMain {
        val control = camera()
        val starting = CompletableDeferred<Unit>()
        session.onStart = { starting.await() }
        control.hold()
        control.release()
        control.press()
        control.release()
        control.back()
        felt.clear()
        starting.complete(Unit)
        runCurrent()
        assertEquals(0, session.photographed)
        assertEquals(listOf(HapticFeedbackType.Reject), felt)
    }

    @Test
    fun aClipDroppedByClosingACameraThatNeverAttachedFeelsLikeAFailure() = runTestOnMain {
        val control = unattached()
        control.hold()
        control.release()
        felt.clear()
        control.back()
        runCurrent()
        assertEquals(listOf(HapticFeedbackType.Reject), felt)
    }

    @Test
    fun aPhotoWrittenLateDoesNotTakeTheUndoFromANewerClip() = runTestOnMain {
        val control = camera()
        val written = CompletableDeferred<Unit>()
        session.onShoot = { written.await() }
        session.onFinish = { awaitCancellation() }
        control.press()
        control.release()
        control.back()
        control.press()
        control.release()
        control.attach(session, 64.dp)
        clock.advance(1.seconds)
        control.hold()
        control.release()
        runCurrent()
        written.complete(Unit)
        runCurrent()
        assertEquals(Kind.KIND_CLIP, shots.ui.undoable?.kind)
    }

    @Test
    fun aCameraThatFailsUnderAHoldPlaysNoTrashThrow() = runTestOnMain {
        val control = camera()
        control.hold()
        runCurrent()
        control.after(3.seconds)
        session.broken = true
        control.after(16.milliseconds)
        assertEquals(0, control.thrown)
    }

    @Test
    fun aClipOrderedBeforeTheCameraAttachedIsNotRecordedInTheNextVisit() = runTestOnMain {
        val control = unattached(CaptureStage.Closed)
        control.hold()
        control.release()
        control.reopenAndAttach()
        runCurrent()
        assertEquals(0, session.started)
        assertEquals(0, session.detached)
    }

    @Test
    fun aPhotoOrderedBeforeTheCameraAttachedIsNotTakenInTheNextVisit() = runTestOnMain {
        val control = unattached()
        control.press()
        control.release()
        control.reopenAndAttach()
        runCurrent()
        assertEquals(0, session.photographed)
    }

    @Test
    fun aReopenedCameraIsBoundOnce() = runTestOnMain {
        val control = unattached(CaptureStage.Closed, backgroundScope + UnconfinedTestDispatcher(testScheduler))
        control.press()
        control.release()
        control.attach(session, 64.dp)
        control.foreground()
        assertEquals(1, session.used.size)
    }

    private fun TestScope.fill(free: Int = 0): List<ShotKey> {
        val count = MAX_POSTS - free - shots.ui.count
        val added = List(count) { shots.add(PhotoShot(CompletableDeferred(StillShot("$it.jpg")), deleted::add), Sample.friends, cover = null) }
        runCurrent()
        return added
    }

    private fun TestScope.watched(): CaptureControl = unattached(CaptureStage.Closed).also {
        backgroundScope.launch { it.watch() }
        runCurrent()
    }

    private fun CaptureControl.open() {
        press()
        release()
        attach(session, 64.dp)
    }

    @Test
    fun theShotThatFillsTheStripTurnsTheCameraOffBehindIt() = runTestOnMain {
        val control = camera()
        fill(free = 1)
        control.press()
        control.release()
        runCurrent()
        assertEquals(CaptureBlock.FULL, control.state.blocked)
        assertEquals(listOf("use", "shoot", "stop"), session.orders)
        assertNull(session.live)
    }

    @Test
    fun aCameraOpenedBeforeTheStripLoadedTurnsOffOnceItIsFull() = runTestOnMain {
        val control = watched()
        control.openFor(CaptureMode.PHOTO)
        control.attach(session, 64.dp)
        runCurrent()
        assertEquals(control.state.camera, session.live)
        fill()
        assertNull(session.live)
    }

    @Test
    fun aStripFilledWhileTheCameraOpensLeavesItOff() = runTestOnMain {
        val control = watched()
        val opening = CompletableDeferred<Unit>()
        session.onUse = { opening.await() }
        control.open()
        fill()
        opening.complete(Unit)
        runCurrent()
        assertNull(session.live)
    }

    @Test
    fun aFullCameraReopenedBeforeItsCloseEndedIsTurnedOff() = runTestOnMain {
        val control = watched()
        val opening = CompletableDeferred<Unit>()
        session.onUse = { opening.await() }
        control.open()
        fill()
        control.back()
        control.open()
        opening.complete(Unit)
        runCurrent()
        assertNull(session.live)
    }

    @Test
    fun aHandsFreeClipKeepsAFullCameraOnUntilItIsSent() = runTestOnMain {
        val control = camera()
        control.openFor(CaptureMode.VIDEO)
        runCurrent()
        fill()
        control.actions(CaptureActions()).flip()
        runCurrent()
        assertEquals(control.state.camera, session.live)
        control.press()
        control.release()
        runCurrent()
        assertEquals(listOf("detach", "stop"), session.orders.takeLast(2))
        assertNull(session.live)
    }

    @Test
    fun aHoldBegunBeforeTheStripFilledStillRecordsAndThenTheCameraTurnsOff() = runTestOnMain {
        val control = watched()
        control.press()
        control.release()
        control.hold()
        fill()
        control.attach(session, 64.dp)
        runCurrent()
        control.after(2.seconds)
        control.release()
        runCurrent()
        assertEquals(1, session.detached)
        assertNull(session.live)
    }

    @Test
    fun aClipShortcutRefusedPermissionNeverOpensTheCamera() = runTestOnMain {
        val control = watched()
        control.openFor(CaptureMode.VIDEO)
        control.deny(true)
        control.attach(session, 64.dp)
        runCurrent()
        assertEquals(emptyList(), session.used)
        assertEquals(0, session.started)
    }

    @Test
    fun aFullCameraStaysOffUntilAPostIsTakenBack() = runTestOnMain {
        val control = watched()
        val posts = fill()
        control.open()
        runCurrent()
        assertEquals(emptyList(), session.used)

        shots.undo(posts.last())
        runCurrent()
        assertEquals(control.state.camera, session.live)
    }

    private fun TestScope.unattached(stage: CaptureStage = CaptureStage.Rest, scope: CoroutineScope = backgroundScope): CaptureControl {
        shots = closing(CaptureShots(agent, clock))
        return CaptureControl(CaptureState(Sample.friends, stage), shots, haptics, scope, {})
    }

    private fun CaptureControl.reopenAndAttach() {
        back()
        press()
        release()
        attach(session, 64.dp)
    }

    @Test
    fun leavingTheAppThrowsTheRecordingAway() = runTestOnMain {
        val control = camera()
        control.hold()
        runCurrent()
        control.background()
        runCurrent()
        assertEquals(1, session.discarded)
        assertEquals(CaptureStage.Rest, control.state.stage)
        control.foreground()
        runCurrent()
        assertEquals(2, session.used.size)
    }

    private suspend fun TestScope.postArrives(): MediaId {
        clock.advance(1.seconds)
        val upload = agent.post(LocalFile("late.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, notify = false)
        runCurrent()
        return checkNotNull(agent.model.value.media.postIds[upload])
    }

    private fun TestScope.lookAtPosts(control: CaptureControl) {
        control.actions(CaptureActions()).look()
        runCurrent()
    }

    @Test
    fun aPostArrivingWhileThePageIsOpenDoesNotTakeOverTheShownOne() = runTestOnMain {
        val control = camera()
        postArrives()
        val shown = shots.ui.items.first().id
        lookAtPosts(control)

        val arrived = postArrives()

        assertEquals(arrived, shots.ui.items.first().id)
        assertEquals(shown, control.chosen)
    }

    @Test
    fun whenTheShownPostIsGoneTheNewestOneIsShownAndStays() = runTestOnMain {
        val control = camera()
        val older = postArrives()
        val shown = postArrives()
        lookAtPosts(control)

        agent.deleteMedia(shown)
        runCurrent()
        postArrives()

        assertEquals<Any?>(older, control.chosen)
    }

    @Test
    fun aClipStillBeingHandedOverIsTheOneShownOnceItIsThere() = runTestOnMain {
        val control = camera()
        postArrives()
        val starting = CompletableDeferred<Unit>()
        session.onStart = { starting.await() }
        control.hold()
        clock.advance(1.seconds)
        control.release()
        lookAtPosts(control)

        starting.complete(Unit)
        runCurrent()
        postArrives()

        assertEquals<Any?>(shots.ui.shots.single().key, control.chosen)
    }

    @Test
    fun aClipHandedOverLateLeavesAPickedPostOnScreen() = runTestOnMain {
        val control = camera()
        val older = postArrives()
        postArrives()
        val starting = CompletableDeferred<Unit>()
        session.onStart = { starting.await() }
        control.hold()
        control.release()
        lookAtPosts(control)
        control.actions(CaptureActions()).select(shots.ui.items.first { it.id == older })

        starting.complete(Unit)
        runCurrent()

        assertEquals(1, shots.ui.shots.size)
        assertEquals<Any?>(older, control.chosen)
    }

    @Test
    fun theSentTileTappedBeforeAPhotoHasAPictureOpensThePostItShows() = runTestOnMain {
        val control = camera()
        session.onShoot = { awaitCancellation() }
        val shown = shots.ui.items.first().id
        control.press()
        control.release()
        runCurrent()

        lookAtPosts(control)

        assertEquals<Any?>(shown, control.chosen)
    }

    @Test
    fun aClipHandedOverLateDoesNotTakeThePlaceOfALaterPhoto() = runTestOnMain {
        val control = camera()
        session.shown = ImageBitmap(1, 1)
        val starting = CompletableDeferred<Unit>()
        session.onStart = { starting.await() }
        control.hold()
        control.release()
        clock.advance(1.seconds)
        control.press()
        control.release()
        runCurrent()
        val photo = shots.ui.shots.single().key
        lookAtPosts(control)

        starting.complete(Unit)
        runCurrent()

        assertEquals(2, shots.ui.shots.size)
        assertEquals<Any?>(photo, control.chosen)
    }
}
