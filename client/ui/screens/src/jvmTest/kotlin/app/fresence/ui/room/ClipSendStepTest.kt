package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.testPost
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.media.ArrivalPhase
import app.fresence.ui.media.ArrivalStage
import app.fresence.ui.media.ClipRecorderState
import app.fresence.ui.media.OutboxState
import app.fresence.ui.media.PostLayer
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipResult
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import app.fresence.ui.room.clip.CLIP_QUICK_SEND_TAG
import app.fresence.ui.room.clip.ClipControl
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.ClipMaxLength
import app.fresence.ui.room.clip.ClipOverlay
import app.fresence.ui.room.clip.ClipStage
import app.fresence.ui.room.clip.ClipStartDelay
import app.fresence.ui.room.clip.editor
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.NoticeKind
import app.fresence.uikit.Runner
import app.fresence.uikit.assertInsideWindow
import app.fresence.uikit.assertTextsLaidOut
import app.fresence.uikit.captureToImage
import app.fresence.uikit.rememberMinute
import fresence.media.v1.Kind
import kotlinx.coroutines.Job
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val FRAME_MS = 16L
private const val STOP = "Stop"
private const val SEND = "Send"
private const val NOT_SENT = "Not sent, try again"
private const val OFFLINE = "Offline, try again"
private const val ROOM_GONE = "You are no longer in this room"
private const val LARGE_FONT = 1.3f
private const val RECORD_MORE = "Record more"
private const val EDIT = "Edit"
private const val DONE = "Done"
private const val UNDO = "Undo"
private const val CLIP_SENT = "Clip sent"
private const val HOLD_HINT = "Hold to zoom or switch"
private const val PAST_UNDO_MS = 7000L
private const val SENT_FILE = "clip-sent.mp4"
private val TrimStripAboveBar = 40.dp
private val TrimHandleInset = 32.dp
private const val ROW_SLACK = 1.5f
private val LengthSlack = 400.milliseconds
private const val SETTLE_MS = 1000L
private const val ARRIVAL_FRAMES = 300

@OptIn(ExperimentalTestApi::class)
class ClipSendStepTest : MainClockTest() {
    private val back = TestBack()
    private var control = ClipControl()
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private val posted = mutableListOf<LocalFile>()
    private var failPosts = 0
    private var failure: Throwable = IllegalStateException("rejected")
    private var postHeld: Job? = null
    private val postedTo = mutableListOf<Set<RoomId>>()
    private val uploads = mutableListOf<UploadId>()
    private val announced = mutableListOf<UploadId>()
    private val cancelled = mutableListOf<UploadId>()

    private val agent = object : Agent by sample {
        override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
            posted += file
            postedTo += rooms
            postHeld?.join()
            if (failPosts > 0) {
                failPosts--
                throw failure
            }
            return sample.post(file, kind, rooms, ttl, notify).also {
                uploads += it
                if (notify) announced += it
            }
        }

        override suspend fun notifyUpload(id: UploadId) {
            announced += id
            sample.notifyUpload(id)
        }

        override suspend fun takeBackUpload(id: UploadId) {
            cancelled += id
            sample.takeBackUpload(id)
        }
    }

    private val post by lazy { testPost(agent) }

    private var viewfinderAt: Rect? = null

    private val session = FakeClipSession { control.now }.apply {
        still = ImageBitmap(2, 2)
        sentFile = { SENT_FILE }
        viewfinder = { Box(it.onGloballyPositioned { placed -> viewfinderAt = placed.boundsInRoot() }) }
    }

    private var overlayShown by mutableStateOf(true)
    private var overlayHasLeft = false

    private val emptySession = object : ClipSession by session {
        override suspend fun pause() = ClipResult.Empty

        override suspend fun finish(cut: ClipCut?) = ClipResult.Empty
    }

    private val recorder = object : ClipRecorder {
        override val permitted = true

        override suspend fun requestPermissions() = true

        @Composable
        override fun rememberSession(): ClipSession = remember { if (overlayHasLeft) emptySession else session }
    }

    private lateinit var runner: Runner

    private fun runBare(block: ComposeUiTest.() -> Unit) = runOnMainClock { block() }

    private fun ComposeUiTest.overlay(withNotices: Boolean = false, fontScale: Float = 1f) {
        mainClock.autoAdvance = false
        setContent {
            val density = LocalDensity.current
            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(back)
                onDispose { dispatcher.removeInput(back) }
            }
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale)) {
                MaterialTheme(colorScheme = darkColorScheme()) {
                    WithRunner {
                        runner = LocalRunner.current
                        Box(Modifier.size(360.dp, 760.dp)) {
                            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp).size(ClipFabSize).onGloballyPositioned { control.fab = it })
                            if (overlayShown) ClipOverlay(recorder, control, post)
                            if (withNotices) NoticeHost(runner.notices)
                        }
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.frames(ms: Long) = repeat((ms / FRAME_MS).toInt() + 1) { mainClock.advanceTimeBy(FRAME_MS) }

    private fun ComposeUiTest.handsFree(length: Duration) {
        control.press()
        frames(ClipStartDelay.inWholeMilliseconds + length.inWholeMilliseconds - SETTLE_MS)
        control.release()
        frames(SETTLE_MS)
        assertEquals(ClipStage.LOCKED, control.gesture.stage)
    }

    private fun ComposeUiTest.stop() {
        onNode(hasContentDescription(STOP)).performTouchInput { click() }
        frames(1500)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
    }

    private fun ComposeUiTest.send() {
        sendNode().performClick()
        frames(2000)
    }

    private fun ComposeUiTest.sendNode() = onNode((hasText(SEND) or hasText(NOT_SENT) or hasText(OFFLINE)) and hasClickAction())

    @Test
    fun stopThenSendPostsTheClipToTheChosenRoom() = runBare {
        overlay()
        handsFree(2.seconds)
        stop()
        send()
        assertEquals(listOf(LocalFile(SENT_FILE)), posted)
        assertEquals(1, session.finished)
        assertTrue((post.ui.flow.post.arrival as? ArrivalPhase.Flying)?.sent?.media?.kind == Kind.KIND_CLIP, "no sent clip event")
        assertEquals(ClipStage.IDLE, control.gesture.stage)
    }

    @Test
    fun aNoticeDuringClipReviewDoesNotCoverItsControls() = runBare {
        overlay(withNotices = true)
        handsFree(2.seconds)
        stop()
        val resting = checkNotNull(viewfinderAt)
        runner.tell("Could not record the clip", NoticeKind.ERROR)
        frames(SETTLE_MS)
        val notice = onNodeWithTag(NOTICE_TAG).fetchSemanticsNode().boundsInRoot
        val preview = checkNotNull(viewfinderAt)
        assertTrue(notice.bottom <= preview.top, "notice $notice covers the preview $preview")
        assertTrue(preview.top >= resting.top, "the preview moved up from $resting to $preview")
        listOf(SEND, RECORD_MORE, EDIT).forEach {
            val control = onNodeWithText(it).fetchSemanticsNode().boundsInRoot
            assertTrue(notice.bottom <= control.top || notice.top >= control.bottom, "notice $notice covers $it $control")
        }
    }

    @Test
    fun theSentClipLandsOnTheButtonWithTheFrameThePreviewWasShowing() = runBare {
        overlay()
        handsFree(2.seconds)
        stop()
        send()
        assertEquals(listOf("take.mp4"), session.asked)
        assertSame(session.still, (post.ui.flow.post.arrival as ArrivalPhase.Flying).sent.cover)
    }

    @Test
    fun theSentClipPictureNeverLeavesTheButtonBetweenTheLandingAndTheArrival() = runBare {
        session.still = ImageBitmap(8, 8).also { Canvas(it).drawRect(Rect(0f, 0f, 8f, 8f), Paint().apply { color = Color.Red }) }
        postLayer()
        handsFree(2.seconds)
        stop()
        val center = checkNotNull(control.fab).boundsInRoot().center
        sendNode().performClick()

        var arrived = false
        val red = mutableListOf<Boolean>()
        for (frame in 0 until ARRIVAL_FRAMES) {
            mainClock.advanceTimeByFrame()
            val arrival = post.ui.flow.post.arrival as? ArrivalPhase.Flying
            arrived = arrived || arrival != null
            if (arrived && (arrival == null || arrival.stage == ArrivalStage.LEAVING)) break
            red += onRoot().captureToImage().toPixelMap()[center.x.toInt(), center.y.toInt()] == Color.Red
        }

        val landed = red.indexOf(true)
        assertTrue(arrived && landed >= 0, "the picture never reached the button: arrived=$arrived, $red")
        val plain = (landed..red.lastIndex).filterNot { red[it] }
        assertEquals(emptyList(), plain, "frames after the landing on $landed show the plain button")
    }

    private fun ComposeUiTest.postLayer() {
        val clips = closing(ClipRecorderState(recorder))
        control = clips.control
        val outbox = closing(OutboxState(agent))
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                WithRunner {
                    val now = remember { mutableStateOf(clock.now()) }
                    TileTime(now, LocalMinute provides rememberMinute(now), LocalTileMotion provides false) {
                        Box(Modifier.size(360.dp, 760.dp)) {
                            PostLayer(post, outbox, clips, BarePlatform(), desktop = false)
                            NoticeHost(LocalRunner.current.notices)
                        }
                    }
                }
            }
        }
        frames(SETTLE_MS)
    }

    private fun ComposeUiTest.quickSend() {
        onNodeWithTag(CLIP_QUICK_SEND_TAG).performTouchInput { click() }
        frames(2000)
    }

    @Test
    fun oneTapInHandsFreeSendsTheWholeTakeToTheDefaultRoomsAndHoldsTheNotification() = runBare {
        postLayer()
        handsFree(2.seconds)
        quickSend()
        assertEquals(ClipStage.IDLE, control.gesture.stage)
        assertEquals(listOf(LocalFile(SENT_FILE)), posted)
        assertEquals(listOf<ClipCut?>(null), session.cuts)
        assertEquals(post.ui.chosen, postedTo.single())
        onNodeWithText(CLIP_SENT).assertExists()
        assertEquals(emptyList(), announced)
    }

    @Test
    fun undoOfAQuickSendCancelsThePostAndNobodyIsNotified() = runBare {
        postLayer()
        handsFree(2.seconds)
        quickSend()
        onNodeWithText(UNDO).performClick()
        frames(PAST_UNDO_MS)
        assertEquals(uploads, cancelled)
        assertEquals(1, cancelled.size)
        assertEquals(emptyList(), announced)
    }

    @Test
    fun aQuickSendNotifiesOnceTheUndoWindowLapses() = runBare {
        postLayer()
        handsFree(2.seconds)
        quickSend()
        frames(PAST_UNDO_MS)
        onNodeWithText(CLIP_SENT).assertDoesNotExist()
        assertEquals(uploads, announced)
        assertEquals(1, announced.size)
        assertEquals(emptyList(), cancelled)
    }

    @Test
    fun aQuickSendWithNowhereToOfferUndoNotifiesAtOnce() = runBare {
        overlay()
        handsFree(2.seconds)
        quickSend()
        assertEquals(1, uploads.size)
        assertEquals(uploads, announced)
    }

    @Test
    fun theQuickSendStaysClearOfTheHintAtALargeFontScale() = runBare {
        overlay(fontScale = LARGE_FONT)
        handsFree(2.seconds)
        frames(SETTLE_MS)
        val send = onNodeWithTag(CLIP_QUICK_SEND_TAG).fetchSemanticsNode().boundsInRoot
        val hint = onNodeWithText(HOLD_HINT).fetchSemanticsNode().boundsInRoot
        assertFalse(send.overlaps(hint), "the hint $hint runs under the quick send $send")
    }

    @Test
    fun stopInHandsFreeStillOpensTheSendStepInPlaceOfTheQuickSend() = runBare {
        overlay()
        handsFree(2.seconds)
        onNodeWithTag(CLIP_QUICK_SEND_TAG).assertExists()
        stop()
        onNodeWithTag(CLIP_QUICK_SEND_TAG).assertDoesNotExist()
        sendNode().assertExists()
        assertEquals(emptyList(), posted)
    }

    @Test
    fun aFailedSendKeepsTheSendStepAndTheSameClipSendsOnRetry() = runBare {
        failPosts = 1
        overlay()
        handsFree(2.seconds)
        stop()
        send()
        assertEquals(ClipStage.REVIEWING, control.gesture.stage, "the failed send left the send step")
        sendNode().assertExists()
        assertEquals(listOf(LocalFile(SENT_FILE)), posted)
        send()
        assertEquals(listOf(LocalFile(SENT_FILE), LocalFile(SENT_FILE)), posted)
        assertEquals(1, session.finished, "the retry finished the take again")
        assertEquals(ClipStage.IDLE, control.gesture.stage)
    }

    private fun ComposeUiTest.dragTrimHandle(fromRight: Boolean, to: Float) {
        val bar = undoNode().fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput {
            val y = bar.top - TrimStripAboveBar.toPx()
            val handle = TrimHandleInset.toPx()
            swipe(Offset(if (fromRight) width - handle else handle, y), Offset(width * to, y), 300)
        }
        frames(1000)
    }

    private fun trim() = checkNotNull(control.takeFlow.phase.editor).cut

    @Test
    fun aRetryAfterARefusalSendsTheTrimTheUserSet() = runBare {
        failPosts = 1
        session.sentFile = { "clip-sent-$it.mp4" }
        overlay()
        handsFree(4.seconds)
        stop()
        edit()
        dragTrimHandle(fromRight = false, to = 0.33f)
        val sent = trim()
        assertTrue(sent.start > Duration.ZERO, "the drag did not trim the start: $sent")
        send()
        assertEquals(sent, trim(), "the refused send lost the trim")
        dragTrimHandle(fromRight = true, to = 0.66f)
        val retried = trim()
        assertTrue(retried.end < sent.end, "the drag did not trim the end: $retried")
        send()
        assertEquals(retried, session.cuts.last(), "the retry sent the clip finished before the trim")
        assertEquals(LocalFile("clip-sent-1.mp4"), posted.last())
    }

    @Test
    fun aRefusedSendKeepsTheRecordingUntilItIsDelivered() = runBare {
        failPosts = 1
        overlay()
        handsFree(2.seconds)
        stop()
        send()
        assertTrue(session.holdsTake, "the refused send deleted the recording")
        send()
        assertFalse(session.holdsTake, "the sent recording is still held for the next clip")
    }

    @Test
    fun aRejectedClipTurnsSendIntoNotSentAndATapRetriesIt() = runBare {
        failPosts = 1
        overlay(withNotices = true)
        handsFree(2.seconds)
        stop()
        send()
        onNode(hasText(NOT_SENT) and hasClickAction()).assertExists()
        onAllNodesWithText(SEND).assertCountEquals(0)
        assertNull(runner.notices.shown)
        send()
        assertEquals(2, posted.size)
        assertEquals(ClipStage.IDLE, control.gesture.stage)
    }

    @Test
    fun anOfflineSendTurnsSendIntoOfflineTryAgain() = runBare {
        failPosts = 1
        failure = ClientError.Offline
        overlay(withNotices = true)
        handsFree(2.seconds)
        stop()
        send()
        onNode(hasText(OFFLINE) and hasClickAction()).assertExists()
        assertNull(runner.notices.shown)
    }

    @Test
    fun theFailedSendLabelGoesBackToSendAfterSixSeconds() = runBare {
        failPosts = 1
        overlay()
        handsFree(2.seconds)
        stop()
        send()
        onNodeWithText(NOT_SENT).assertExists()
        frames(6500)
        onNodeWithText(SEND).assertExists()
        onAllNodesWithText(NOT_SENT).assertCountEquals(0)
    }

    @Test
    fun theFailedSendLabelFitsTheBarAtTheLargestFontScale() = runBare {
        failPosts = 1
        failure = ClientError.Offline
        overlay(fontScale = LARGE_FONT)
        handsFree(2.seconds)
        stop()
        send()
        onNodeWithText(OFFLINE).assertExists()
        assertTextsLaidOut(hasText(OFFLINE))
        assertInsideWindow(hasText(OFFLINE))
    }

    @Test
    fun aSendIntoALeftRoomSaysSoAndFitsTheBarAtTheLargestFontScale() = runBare {
        failPosts = 1
        failure = ClientError.NotFound(REASON_ROOM_NOT_FOUND)
        overlay(fontScale = LARGE_FONT)
        handsFree(2.seconds)
        stop()
        send()
        assertTextsLaidOut(hasText(ROOM_GONE))
        assertInsideWindow(hasText(ROOM_GONE))
    }

    @Test
    fun aFailedFinishKeepsTheSendStepAndNothingIsPosted() = runBare {
        session.failingFinishes = 1
        overlay()
        handsFree(2.seconds)
        stop()
        send()
        assertEquals(ClipStage.REVIEWING, control.gesture.stage, "the failed finish left the send step")
        sendNode().assertExists()
        assertEquals(emptyList(), posted)
        send()
        assertEquals(listOf(LocalFile(SENT_FILE)), posted)
        assertEquals(ClipStage.IDLE, control.gesture.stage)
    }

    private fun ComposeUiTest.leaveTheOverlay() {
        overlayHasLeft = true
        overlayShown = false
        frames(2000)
    }

    @Test
    fun aClipSentAsTheOverlayLeavesTheScreenIsStillPosted() = runBare {
        overlay()
        handsFree(2.seconds)
        stop()
        sendNode().performClick()
        frames(2 * FRAME_MS)
        leaveTheOverlay()
        assertEquals(listOf(LocalFile(SENT_FILE)), posted)
        assertEquals(ClipStage.IDLE, control.gesture.stage)
    }

    @Test
    fun anUnsentClipIsStillThereToRetryAfterTheOverlayLeftAndCameBack() = runBare {
        failPosts = 1
        overlay()
        handsFree(2.seconds)
        stop()
        send()
        leaveTheOverlay()
        overlayShown = true
        frames(1500)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage, "the unsent clip was dropped when the overlay came back")
        send()
        assertEquals(listOf(LocalFile(SENT_FILE), LocalFile(SENT_FILE)), posted)
    }

    @Test
    fun theRecordButtonDoesNotStayEnlargedAfterTheScreenIsRecreatedDuringASend() = runBare {
        postHeld = Job()
        overlay()
        handsFree(2.seconds)
        stop()
        sendNode().performClick()
        frames(2 * FRAME_MS)
        overlayShown = false
        frames(FRAME_MS)
        assertTrue(control.grown > 0f, "the button had already shrunk when the screen went away")
        overlayShown = true
        frames(SETTLE_MS)
        assertEquals(ClipStage.SENT, control.gesture.stage)
        assertEquals(0f, control.grown)
    }

    @Test
    fun recordMoreResumesTheSameTakeAndTheFinalLengthIsTheSumOfBothParts() = runBare {
        overlay()
        handsFree(2.seconds)
        stop()
        onNodeWithText(RECORD_MORE).performClick()
        frames(3000)
        assertEquals(ClipStage.LOCKED, control.gesture.stage, "Record more did not return to hands-free")
        assertTrue(control.gesture.recording)
        stop()
        send()
        val length = session.finishedLength ?: error("the clip was never finished")
        assertTrue(abs((length - 5.seconds).inWholeMilliseconds) <= LengthSlack.inWholeMilliseconds, "length $length, parts of about 2 s and 3 s")
        assertEquals(1, session.finished)
        assertEquals(1, posted.size)
    }

    @Test
    fun undoingTheTrimCarriedOverRecordMoreSendsTheWholeTake() = runBare {
        overlay()
        handsFree(4.seconds)
        stop()
        edit()
        dragTrimHandle(fromRight = false, to = 0.33f)
        assertTrue(trim().start > Duration.ZERO, "the drag did not trim the start: ${trim()}")
        goBack()
        onNodeWithText(RECORD_MORE).performClick()
        frames(3000)
        stop()
        assertTrue(trim().start > Duration.ZERO, "Record more dropped the trim: ${trim()}")
        edit()
        undoNode().performClick()
        frames(1000)
        assertEquals(Duration.ZERO, trim().start, "undo did not bring the review back to the whole take")
        send()
        assertEquals(listOf<ClipCut?>(null), session.cuts, "the send cut a take the review showed whole")
    }

    @Test
    fun atTheLimitTheSendStepOpensAndRecordMoreIsDisabled() = runBare {
        overlay()
        handsFree(2.seconds)
        stop()
        onNodeWithText(RECORD_MORE).assertIsEnabled()
        onNodeWithText(EDIT).assertIsEnabled()
        onNodeWithText(RECORD_MORE).performClick()
        frames(ClipMaxLength.inWholeMilliseconds)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage, "the limit did not open the send step")
        onNodeWithText(RECORD_MORE).assertIsNotEnabled()
        sendNode().assertExists()
    }

    @Test
    fun backOnTheSendStepOfAFullTakeKeepsTheTake() = runBare {
        overlay()
        handsFree(2.seconds)
        stop()
        onNodeWithText(RECORD_MORE).performClick()
        frames(ClipMaxLength.inWholeMilliseconds)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage, "the limit did not open the send step")
        goBack()
        assertEquals(ClipStage.REVIEWING, control.gesture.stage, "back on a full take left the send step")
        sendNode().assertExists()
        assertEquals(0, session.discarded, "back on a full take deleted it")
        send()
        assertEquals(1, posted.size)
    }

    @Test
    fun backAfterAFailedSendKeepsTheFinishedClipForTheRetry() = runBare {
        failPosts = 1
        overlay()
        handsFree(2.seconds)
        stop()
        send()
        goBack()
        assertEquals(ClipStage.REVIEWING, control.gesture.stage, "back after a failed send left the send step")
        assertEquals(0, session.discarded, "back after a failed send deleted the clip")
        send()
        assertEquals(listOf(LocalFile(SENT_FILE), LocalFile(SENT_FILE)), posted)
    }

    private fun ComposeUiTest.recordMoreWhileTheSendStepFades() {
        handsFree(2.seconds)
        stop()
        onNodeWithText(RECORD_MORE).performClick()
        frames(2 * FRAME_MS)
        assertEquals(ClipStage.LOCKED, control.gesture.stage, "Record more did not return to hands-free")
        sendNode().assertExists()
    }

    private fun discCenter() = checkNotNull(control.fab).boundsInRoot().center

    @Test
    fun aTapRightAfterRecordMoreReachesTheStopDiscNotTheFadingSendBar() = runBare {
        overlay()
        recordMoreWhileTheSendStepFades()
        onRoot().performTouchInput { click(discCenter()) }
        frames(1500)
        assertEquals(ClipStage.REVIEWING, control.gesture.stage, "the fading Send bar swallowed the tap meant for Stop")
        assertTrue(posted.isEmpty(), "the tap meant for Stop sent the clip")
    }

    @Test
    fun aPressRightAfterRecordMoreReachesTheStopDiscNotTheFadingSendBar() = runBare {
        overlay()
        recordMoreWhileTheSendStepFades()
        onRoot().performTouchInput { down(discCenter()) }
        frames(ClipStartDelay.inWholeMilliseconds + 200)
        assertEquals(ClipStage.HOLDING, control.gesture.stage, "the fading Send bar swallowed the press meant for the disc")
        onRoot().performTouchInput { up() }
        frames(1000)
        assertEquals(ClipStage.LOCKED, control.gesture.stage)
    }

    @Test
    fun theFadingSendStepTakesNoToggleOnceRecordingResumed() = runBare {
        overlay()
        recordMoreWhileTheSendStepFades()
        val rooms = post.ui.chosen
        onAllNodes(isToggleable()).fetchSemanticsNodes().indices.forEach { onAllNodes(isToggleable())[it].performSemanticsAction(SemanticsActions.OnClick) }
        assertEquals(rooms, post.ui.chosen, "the fading room toggles took a tap while recording")
    }

    private fun ComposeUiTest.undoNode() = onNode(hasContentDescription(UNDO))

    private fun ComposeUiTest.edit() {
        onNodeWithText(EDIT).performClick()
        frames(1000)
    }

    private fun ComposeUiTest.goBack() {
        back.back()
        frames(1500)
    }

    @Test
    fun editOpensTheTrimPanelUnderThePreviewWhileThePreviewAndTheSendStepStayWhereTheyAre() = runBare {
        overlay()
        handsFree(2.seconds)
        stop()
        val preview = viewfinderAt ?: error("no preview")
        val pill = sendNode().fetchSemanticsNode().boundsInRoot
        undoNode().assertDoesNotExist()
        edit()
        assertEquals(preview, viewfinderAt, "the preview moved when Edit opened")
        val panel = undoNode().fetchSemanticsNode().boundsInRoot
        assertTrue(panel.top >= preview.bottom, "the trim panel $panel overlaps the preview $preview")
        assertTrue(panel.bottom <= sendNode().fetchSemanticsNode().boundsInRoot.top, "the trim panel $panel overlaps the Send pill")
        assertEquals(pill, sendNode().fetchSemanticsNode().boundsInRoot, "the Send pill moved when Edit opened")
        onNodeWithText(DONE).assertExists()
    }

    @Test
    fun doneFoldsTheEditor() = runBare {
        overlay()
        handsFree(2.seconds)
        stop()
        edit()
        onNodeWithText(DONE).performClick()
        frames(1000)
        undoNode().assertDoesNotExist()
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
    }

    @Test
    fun backWithTheEditorOpenFoldsTheEditorAndKeepsTheSendStep() = runBare {
        overlay()
        handsFree(2.seconds)
        stop()
        edit()
        goBack()
        undoNode().assertDoesNotExist()
        assertEquals(ClipStage.REVIEWING, control.gesture.stage, "back with the editor open left the send step")
        sendNode().assertExists()
        assertEquals(0, session.discarded)
    }

    @Test
    fun backOnTheSendStepReturnsToHandsFreeRecordingTheSameTake() = runBare {
        overlay()
        handsFree(2.seconds)
        stop()
        goBack()
        assertEquals(ClipStage.LOCKED, control.gesture.stage, "back on the send step did not return to hands-free")
        assertTrue(control.gesture.recording)
        onNode(hasContentDescription(STOP)).assertExists()
        assertEquals(0, session.discarded, "back on the send step deleted the take")
        assertEquals(emptyList(), posted)
    }

    @Test
    fun backInHandsFreeDeletesTheTakeWithoutAQuestion() = runBare {
        overlay()
        handsFree(2.seconds)
        goBack()
        assertEquals(ClipStage.IDLE, control.gesture.stage)
        assertEquals(1, session.discarded)
        assertEquals(emptyList(), posted)
    }

    @Test
    fun backFromEditorThroughSendStepToHandsFreeAndOutTakesOneStepEach() = runBare {
        overlay()
        handsFree(2.seconds)
        stop()
        edit()
        goBack()
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
        goBack()
        assertEquals(ClipStage.LOCKED, control.gesture.stage)
        goBack()
        assertEquals(ClipStage.IDLE, control.gesture.stage)
        assertEquals(1, session.discarded)
    }

    @Test
    fun theSendPillTakesThePlaceOfTheStopDisc() = runBare {
        overlay()
        handsFree(2.seconds)
        val disc = onNode(hasContentDescription(STOP)).fetchSemanticsNode().boundsInRoot.center
        stop()
        val pill = sendNode().fetchSemanticsNode().boundsInRoot
        assertEquals(disc.y, pill.center.y, ROW_SLACK, "Send is not on the row of the Stop disc")
        assertTrue(disc.x in pill.left..pill.right, "the Stop disc at $disc is outside the Send pill $pill")
    }
}
