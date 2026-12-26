package app.fresence.ui.media

import app.fresence.model.LocalFile
import app.fresence.model.UploadId
import app.fresence.ui.platform.VideoFile
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class PostPhaseTest {
    private val first = MediaEvent.Sent(PendingMedia(LocalFile("/tmp/first.jpg"), Kind.KIND_PHOTO), emptyList(), false, UploadId("first"))
    private val second = MediaEvent.Sent(PendingMedia(LocalFile("/tmp/second.jpg"), Kind.KIND_PHOTO), emptyList(), true, UploadId("second"))
    private val video = VideoFile("/tmp/long.mp4", 30.seconds, 1280, 720)

    private fun PostPhase.after(vararg events: PostEvent): PostPhase = events.fold(this) { phase, event -> phase.on(event) }

    private val phases: List<PostPhase> = listOf(
        PostPhase.Closed(),
        PostPhase.MenuOpen(),
        PostPhase.Closed(arrival = ArrivalPhase.Flying(first, ArrivalStage.LANDED)),
        PostPhase.MenuOpen(arrival = ArrivalPhase.Flying(first)),
        PostPhase.Closed(cutting = video),
    )

    private val events: List<PostEvent> = listOf(
        PostEvent.MenuToggled,
        PostEvent.MenuOpened,
        PostEvent.MenuClosed,
        PostEvent.Arrived(second),
        PostEvent.Landed(0.4f),
        PostEvent.Staged(ArrivalStage.LEAVING),
        PostEvent.ArrivalFinished,
        PostEvent.VideoPicked(video),
        PostEvent.VideoClosed,
    )

    private fun PostPhase.rebuilt(menuOpen: Boolean = this.menuOpen, arrival: ArrivalPhase = this.arrival, cutting: VideoFile? = this.cutting): PostPhase =
        if (menuOpen && cutting == null) PostPhase.MenuOpen(arrival) else PostPhase.Closed(arrival, cutting)

    private fun expected(phase: PostPhase, event: PostEvent): PostPhase = when (event) {
        PostEvent.MenuToggled -> phase.rebuilt(menuOpen = !phase.menuOpen)
        PostEvent.MenuOpened -> phase.rebuilt(menuOpen = true)
        PostEvent.MenuClosed -> phase.rebuilt(menuOpen = false)
        is PostEvent.Arrived -> phase.rebuilt(menuOpen = false, arrival = ArrivalPhase.Flying(second, ArrivalStage.UPLOADING))
        is PostEvent.Landed -> (phase.arrival as? ArrivalPhase.Flying)?.takeIf { it.stage == ArrivalStage.UPLOADING }
            ?.let { phase.rebuilt(arrival = it.copy(stage = ArrivalStage.LANDED, uploaded = 0.4f)) } ?: phase
        is PostEvent.Staged -> when (val arrival = phase.arrival) {
            ArrivalPhase.None -> phase
            is ArrivalPhase.Flying -> phase.rebuilt(arrival = arrival.copy(stage = ArrivalStage.LEAVING))
        }
        PostEvent.ArrivalFinished -> phase.rebuilt(arrival = ArrivalPhase.None)
        is PostEvent.VideoPicked -> phase.rebuilt(cutting = video)
        PostEvent.VideoClosed -> phase.rebuilt(cutting = null)
    }

    @Test
    fun everyPhaseAndEventFollowsTheEdgeTable() {
        for (phase in phases) {
            for (event in events) {
                assertEquals(expected(phase, event), phase.on(event), "$phase on $event")
            }
        }
    }

    @Test
    fun theCameraPopupDoesNotStayUnderTheScreenOfAVideoBeingCut() {
        val cutting = PostPhase.MenuOpen().after(PostEvent.VideoPicked(video))
        assertFalse(cutting.menuOpen, "the popup stayed open under the cut screen")
        assertFalse(cutting.after(PostEvent.MenuOpened).menuOpen, "a popup opened under the cut screen")
        assertFalse(cutting.after(PostEvent.VideoClosed).menuOpen, "the popup is back once the video is deleted")
    }

    @Test
    fun aSentPostClosesTheMenuAndStartsItsArrivalAtTheUpload() {
        val phase = PostPhase.MenuOpen().after(PostEvent.Arrived(first))
        assertFalse(phase.menuOpen)
        assertEquals(ArrivalPhase.Flying(first, ArrivalStage.UPLOADING), phase.arrival)
        assertTrue(phase.arriving)
    }

    @Test
    fun aSecondPostRestartsTheArrivalAtTheUpload() {
        val phase = PostPhase.Closed().after(PostEvent.Arrived(first), PostEvent.Staged(ArrivalStage.LEAVING), PostEvent.Arrived(second))
        assertEquals(ArrivalPhase.Flying(second, ArrivalStage.UPLOADING), phase.arrival)
    }

    @Test
    fun theArrivalLandsOnceWithTheUploadProgressItLastSaw() {
        val phase = PostPhase.Closed().after(PostEvent.Arrived(first), PostEvent.Landed(0.7f), PostEvent.Landed(0.1f))
        assertEquals(ArrivalPhase.Flying(first, ArrivalStage.LANDED, 0.7f), phase.arrival)
    }

    @Test
    fun theMenuOpenedOverAnArrivalKeepsItFlying() {
        val phase = PostPhase.Closed().after(PostEvent.Arrived(first), PostEvent.MenuToggled)
        assertTrue(phase.menuOpen)
        assertTrue(phase.arriving)
    }
}

internal object SendTable {
    val photo = PendingMedia(LocalFile("/tmp/live.jpg"), Kind.KIND_PHOTO)
    val clip = PendingMedia(LocalFile("/tmp/next.mp4"), Kind.KIND_CLIP)
    val hold = CompletableDeferred<Unit>()
    val other = CompletableDeferred<Unit>()
    val kept = PostUiState(flow = PostFlow(send = SendPhase.Submitting(photo, hold)))
    val left = PostUiState(flow = PostFlow(send = SendPhase.Open(photo, hold)))

    val idle = SendPhase.Idle
    val preparing = SendPhase.Preparing(Kind.KIND_PHOTO)
    val open = SendPhase.Open(photo, hold)
    val submitting = SendPhase.Submitting(photo, hold)
    val direct = SendPhase.Submitting(null)
    val closing = SendPhase.Closing(kept, photo)
    val dismissed = SendPhase.Dismissed(left, photo, hold)
    val phases: List<SendPhase> = listOf(idle, preparing, open, submitting, direct, closing, dismissed)

    val expected = SendEvent.Expected(Kind.KIND_CLIP)
    val picked = SendEvent.Picked(clip, other)
    val dismiss = SendEvent.Dismissed(left)
    val sent = SendEvent.Sent(kept)
    val released = SendEvent.Released(hold)
    val releasedOther = SendEvent.Released(other)
    val events: List<SendEvent> = listOf(
        expected,
        picked,
        SendEvent.Abandoned,
        SendEvent.Cleared,
        dismiss,
        SendEvent.Submitted,
        sent,
        SendEvent.Failed,
        SendEvent.Closed,
        released,
        releasedOther,
    )

    private val raised = setOf(idle, preparing, open, closing, dismissed)

    val edges: Map<Pair<SendPhase, SendEvent>, SendPhase> = buildMap {
        raised.forEach { put(it to expected, SendPhase.Preparing(Kind.KIND_CLIP)) }
        raised.forEach { put(it to picked, SendPhase.Open(clip, other, committed = true)) }
        put(preparing to SendEvent.Abandoned, idle)
        put(preparing to SendEvent.Cleared, idle)
        put(open to SendEvent.Cleared, idle)
        put(open to dismiss, SendPhase.Dismissed(left, photo, hold))
        put(idle to SendEvent.Submitted, direct)
        put(open to SendEvent.Submitted, submitting)
        put(submitting to sent, SendPhase.Closing(kept, photo))
        put(direct to sent, idle)
        put(submitting to SendEvent.Failed, open)
        put(direct to SendEvent.Failed, idle)
        put(closing to SendEvent.Closed, idle)
        put(dismissed to SendEvent.Closed, idle)
        put(open to released, idle)
        put(submitting to released, direct)
    }
}

class SendPhaseTest {
    @Test
    fun everyPhaseAndEventFollowsTheEdgeTable() {
        for (phase in SendTable.phases) {
            for (event in SendTable.events) {
                assertEquals(SendTable.edges[phase to event] ?: phase, phase.on(event), "$phase on $event")
            }
        }
    }

    @Test
    fun aSentPostKeepsItsStepClosingWithTheUiItWasSentWith() {
        val phase = SendTable.submitting.on(SendTable.sent)
        val live = PostUiState(flow = PostFlow(send = phase))
        val shown = phase.shownIn(live)
        assertEquals(SendTable.kept.copy(flow = live.flow), shown)
        assertSame(phase, shown?.send)
        assertSame(SendTable.photo, shown?.send?.drawn)
        assertNull(phase.pending)
        assertEquals(SendPhase.Idle, phase.on(SendEvent.Closed))
    }

    @Test
    fun aDismissedPostKeepsItsHoldUntilItIsClosed() {
        val phase = SendTable.open.on(SendTable.dismiss)
        assertSame(SendTable.hold, phase.hold)
        assertSame(SendTable.hold, phase.on(SendTable.released).hold)
    }

    @Test
    fun aPostDeliveredWithoutAStepDrawsNothing() {
        val phase = SendPhase.Idle.on(SendEvent.Submitted)
        assertNull(phase.shownIn(PostUiState()))
        assertSame(SendPhase.Idle, phase.on(SendTable.sent))
    }

    @Test
    fun theOpenStepShowsTheLiveState() {
        val live = PostUiState(flow = PostFlow(send = SendTable.open))
        assertSame(live, SendTable.open.shownIn(live))
    }

    @Test
    fun aFailedSendReopensTheStepWithItsMedia() {
        assertEquals(SendTable.open, SendTable.submitting.on(SendEvent.Failed))
    }
}

class PostFlowTest {
    private val sent = MediaEvent.Sent(SendTable.photo, emptyList(), false, UploadId("up"))
    private val posts: List<PostPhase> = listOf(PostPhase.Closed(), PostPhase.MenuOpen()) +
        ArrivalStage.entries.map { PostPhase.Closed(arrival = ArrivalPhase.Flying(sent, it, 0.6f)) } +
        PostPhase.MenuOpen(arrival = ArrivalPhase.Flying(sent))
    private val postEvents: List<PostEvent> = listOf(PostEvent.MenuToggled, PostEvent.Arrived(sent), PostEvent.ArrivalFinished, PostEvent.Landed(0.6f)) +
        ArrivalStage.entries.map { PostEvent.Staged(it) }
    private val raising = setOf<SendEvent>(SendTable.expected, SendTable.picked)
    private val whileTheStepFlies = mapOf(ArrivalStage.LANDED to ArrivalStage.BEHIND_STEP)
    private val onceTheStepHasLeft = mapOf(ArrivalStage.BEHIND_STEP to ArrivalStage.LANDED)

    private fun PostPhase.besides(send: SendPhase): PostPhase {
        val flying = arrival as? ArrivalPhase.Flying ?: return this
        val stage = (if (send is SendPhase.Closing) whileTheStepFlies else onceTheStepHasLeft)[flying.stage] ?: return this
        return on(PostEvent.Staged(stage))
    }

    @Test
    fun aPostEventMovesThePostPhaseAndALandingWaitsBehindAFlyingStep() {
        for (post in posts) {
            for (send in SendTable.phases) {
                for (event in postEvents) {
                    assertEquals(PostFlow(post.on(event).besides(send), send), PostFlow(post, send).on(event), "$post $send on $event")
                }
            }
        }
    }

    @Test
    fun aSendEventMovesTheSendPhaseClosesTheMenuOnlyWhenItRaisesTheStepAndHoldsALandingBehindIt() {
        for (post in posts) {
            for (send in SendTable.phases) {
                for (event in SendTable.events) {
                    val next = SendTable.edges[send to event] ?: send
                    val menu = if (event in raising && next != send) post.on(PostEvent.MenuClosed) else post
                    assertEquals(PostFlow(menu.besides(next), next), PostFlow(post, send).on(event), "$post $send on $event")
                }
            }
        }
    }

    @Test
    fun aStepSentOverALandedArrivalHoldsItBehindTheStep() {
        val landed = PostPhase.Closed(arrival = ArrivalPhase.Flying(sent, ArrivalStage.LANDED, 1f))
        val flow = PostFlow(landed, SendTable.submitting).on(SendTable.sent)
        assertEquals(SendTable.closing, flow.send)
        assertEquals(ArrivalPhase.Flying(sent, ArrivalStage.BEHIND_STEP, 1f), flow.post.arrival)
    }

    @Test
    fun aLandingStagedWhileTheStepFliesWaitsBehindIt() {
        val flying = PostFlow(PostPhase.Closed(arrival = ArrivalPhase.Flying(sent)), SendTable.closing)
        assertEquals(ArrivalStage.BEHIND_STEP, (flying.on(PostEvent.Staged(ArrivalStage.LANDED)).post.arrival as ArrivalPhase.Flying).stage)
    }

    @Test
    fun aPickWhileSendingLeavesTheMenuOpen() {
        val flow = PostFlow(PostPhase.MenuOpen(), SendTable.submitting).on(SendTable.picked)
        assertTrue(flow.post.menuOpen)
        assertEquals(SendTable.submitting, flow.send)
    }

    @Test
    fun thePickerOpeningClosesTheMenuBeforeThePhotoIsChosen() {
        val flow = PostFlow(PostPhase.MenuOpen()).on(SendEvent.Expected(Kind.KIND_PHOTO))
        assertFalse(flow.post.menuOpen)
        assertEquals(SendPhase.Preparing(Kind.KIND_PHOTO), flow.send)
    }

    @Test
    fun anUploadDoneWhileTheStepFliesIntoTheButtonLandsOnlyOnceTheStepHasLeft() {
        val flying = PostFlow(PostPhase.Closed(arrival = ArrivalPhase.Flying(sent)), SendTable.closing)
        val held = flying.on(PostEvent.Landed(0.6f))
        assertEquals(ArrivalPhase.Flying(sent, ArrivalStage.BEHIND_STEP, 0.6f), held.post.arrival)
        assertEquals(ArrivalPhase.Flying(sent, ArrivalStage.LANDED, 0.6f), held.on(SendEvent.Closed).post.arrival)
    }

    @Test
    fun anUploadDoneAfterTheStepHasLeftLandsAtOnce() {
        val flow = PostFlow(PostPhase.Closed(arrival = ArrivalPhase.Flying(sent))).on(PostEvent.Landed(1f))
        assertEquals(ArrivalPhase.Flying(sent, ArrivalStage.LANDED, 1f), flow.post.arrival)
    }
}
