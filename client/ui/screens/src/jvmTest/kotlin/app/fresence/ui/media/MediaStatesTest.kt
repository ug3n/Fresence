package app.fresence.ui.media

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.ImageBitmap
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.model.UploadView
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.MediaPicker
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.room.clip.ClipStage
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

class MediaStatesTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    private class Gallery(private val path: String?) : PhotoSources {
        override val sources = listOf(PhotoSource.CAMERA, PhotoSource.GALLERY)

        override suspend fun pick(source: PhotoSource): String? = path
    }

    private class Recorder(override var permitted: Boolean, private val grants: Boolean) : ClipRecorder {
        var released = 0

        override fun release() {
            released++
        }

        override suspend fun requestPermissions(): Boolean = grants.also { permitted = it }

        @Composable
        override fun rememberSession(): ClipSession = error("no camera in a holder test")
    }

    private fun TestScope.post(room: app.fresence.model.RoomId = Sample.friends, path: String? = "/tmp/a.jpg") =
        closing(PostState(agent, room, clock, Gallery(path))).also { runCurrent() }

    private suspend fun TestScope.singleRoomPost(state: PostState): PostRow {
        val before = state.ui.posts.map { it.media }.toSet()
        agent.post(LocalFile("/tmp/one.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.days, notify = false)
        runCurrent()
        return state.ui.posts.single { it.media !in before }
    }

    @Test
    fun theMenuListsOwnPostsOncePerMediaWithTheRoomsAndTimeLeft() = runTestOnMain {
        val state = post()

        val posts = state.ui.posts
        assertTrue(posts.isNotEmpty())
        assertEquals(posts.map { it.expiresAt }.sorted(), posts.map { it.expiresAt })
        assertEquals(posts.size, posts.map { it.media }.toSet().size)
        assertTrue(posts.all { it.expiresAt > clock.now() && it.rooms.isNotEmpty() })
        assertTrue(posts.any { it.rooms.size > 1 }, "one photo posted to several rooms is one row")
        assertEquals(posts.size + 2, state.ui.count, "a queued and a sending upload count, a failed one does not")
        assertFalse(state.ui.full)
        assertEquals(ArrivalPhase.None, state.ui.flow.post.arrival, "existing posts do not show a success notice")
    }

    @Test
    fun theRoomTheMenuWasOpenedInIsChosenAndRoomsToggle() = runTestOnMain {
        val state = post()
        assertEquals(setOf(Sample.friends), state.ui.chosen)

        state.toggle(Sample.weekend)
        assertEquals(setOf(Sample.friends, Sample.weekend), state.ui.chosen)
        state.toggle(Sample.friends)
        state.toggle(Sample.weekend)
        assertTrue(state.ui.chosen.isEmpty())
        assertFalse(state.ui.canPost)
    }

    @Test
    fun aPickedPhotoGoesToTheChosenRoomsOnly() = runTestOnMain {
        val state = post()
        val before = state.ui.posts.map { it.media }.toSet()

        state.pick(PhotoSource.GALLERY)
        runCurrent()
        state.toggle(Sample.office)
        state.send()
        runCurrent()

        val added = state.ui.posts.filter { it.media !in before }
        assertEquals(1, added.size)
        assertEquals(setOf(Sample.friends, Sample.office), added.single().rooms.map { it.id }.toSet())
        assertEquals(Kind.KIND_PHOTO, added.single().kind)
        assertEquals(clock.now() + 12.hours, added.single().expiresAt, "the account's photo lifetime applies")
        assertEquals(setOf(Sample.friends, Sample.office), assertIs<ArrivalPhase.Flying>(state.ui.flow.post.arrival).sent.rooms.map { it.id }.toSet())
    }

    @Test
    fun aPostThisMenuDidNotSendShowsWithoutASuccessNotice() = runTestOnMain {
        val state = post()
        val before = state.ui.posts.size

        agent.post(LocalFile("/tmp/elsewhere.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.days, notify = false)
        runCurrent()

        assertEquals(before + 1, state.ui.posts.size)
        assertEquals(ArrivalPhase.None, state.ui.flow.post.arrival)
    }

    @Test
    fun aPostFromAnotherDeviceShowsInTheMenuWithoutASuccessNotice() = runTestOnMain {
        val me = checkNotNull(agent.model.value.me)
        val device = me.devices.first { it.id != me.device }.id
        val models = agent.model.map { it.copy(me = it.me?.copy(device = device)) }
            .stateIn(backgroundScope, SharingStarted.Eagerly, agent.model.value.copy(me = me.copy(device = device)))
        val otherDevice = object : Agent by agent {
            override val model = models
        }
        val state = closing(PostState(otherDevice, Sample.friends, clock, Gallery(null)))
        runCurrent()
        val before = state.ui.posts.size

        agent.post(LocalFile("/tmp/remote.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.days, notify = false)
        runCurrent()

        assertEquals(before + 1, state.ui.posts.size)
        assertEquals(ArrivalPhase.None, state.ui.flow.post.arrival)
    }

    @Test
    fun existingPostsAreNotAnnouncedAndANewPhotoIsAnnouncedOnceWithItsExpiry() = runTestOnMain {
        val state = post()
        assertEquals(ArrivalPhase.None, state.ui.flow.post.arrival)
        val before = state.ui.posts.map { it.media }.toSet()

        state.pick(PhotoSource.GALLERY)
        runCurrent()
        state.send()
        runCurrent()

        val added = state.ui.posts.single { it.media !in before }
        val event = assertIs<ArrivalPhase.Flying>(state.ui.flow.post.arrival).sent
        assertEquals(added.rooms, event.rooms)
        assertEquals(clock.now() + 12.hours, added.expiresAt)
    }

    private class HeldUpload(private val sample: SampleAgent, scope: CoroutineScope) : Agent by sample {
        private val rows = MutableStateFlow<List<UploadView>>(emptyList())
        override val model = combine(sample.model, rows) { live, held -> live.copy(media = live.media.copy(uploads = held)) }
            .stateIn(scope, SharingStarted.Eagerly, sample.model.value)

        override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
            sample.uploadsHeld = true
            val id = sample.post(file, kind, rooms, ttl, notify)
            rows.value = listOf(sample.model.value.media.uploads.single { it.id == id })
            return id
        }

        fun progress(percent: Long) {
            rows.value = rows.value.map { it.copy(status = UploadStatus.Uploading(percent, 100)) }
        }

        fun fail() {
            rows.value = rows.value.map { it.copy(status = UploadStatus.Failed(ClientError.Failed("upload"))) }
        }

        fun gone() {
            rows.value = emptyList()
        }

        fun posted() {
            sample.uploadsHeld = false
        }
    }

    private fun TestScope.uploading(held: HeldUpload, events: MutableList<FlowEvent> = mutableListOf()): PostState {
        val state = closing(PostState(held, Sample.friends, clock, Gallery(null)))
        state.moved = { event, _, _ -> events += event }
        runCurrent()
        state.prepare(LocalFile("/tmp/arrival.jpg"), Kind.KIND_PHOTO)
        state.send()
        runCurrent()
        state.closeSend()
        runCurrent()
        assertEquals(ArrivalStage.UPLOADING, assertIs<ArrivalPhase.Flying>(state.ui.flow.post.arrival).stage)
        return state
    }

    @Test
    fun anUploadThatShowsItsPostLandsTheArrivalWithTheLastProgress() = runTestOnMain {
        val held = HeldUpload(agent, backgroundScope)
        val state = uploading(held)

        held.progress(30)
        runCurrent()
        held.progress(60)
        runCurrent()
        held.gone()
        runCurrent()
        held.posted()
        runCurrent()

        val flying = assertIs<ArrivalPhase.Flying>(state.ui.flow.post.arrival)
        assertEquals(ArrivalStage.LANDED, flying.stage)
        assertEquals(0.6f, flying.uploaded)
    }

    @Test
    fun aFailedUploadEndsTheArrivalAtOnceWithNoPill() = runTestOnMain {
        val held = HeldUpload(agent, backgroundScope)
        val events = mutableListOf<FlowEvent>()
        val state = uploading(held, events)

        held.progress(30)
        runCurrent()
        held.fail()
        runCurrent()

        assertEquals(ArrivalPhase.None, state.ui.flow.post.arrival)
        assertTrue(events.none { it is PostEvent.Landed }, "the failed upload landed: $events")
    }

    @Test
    fun anUploadGoneWithNoPostEndsTheArrivalWithNoPillOnceThePostHadTimeToShow() = runTestOnMain {
        val held = HeldUpload(agent, backgroundScope)
        val events = mutableListOf<FlowEvent>()
        val state = uploading(held, events)

        held.gone()
        runCurrent()
        assertEquals(ArrivalStage.UPLOADING, assertIs<ArrivalPhase.Flying>(state.ui.flow.post.arrival).stage, "ended before the post could show")

        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(ArrivalPhase.None, state.ui.flow.post.arrival)
        assertTrue(events.none { it is PostEvent.Landed }, "the cancelled upload landed: $events")
    }

    private class SlowPost(private val sample: SampleAgent) : Agent by sample {
        val released = CompletableDeferred<Unit>()

        override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
            released.await()
            return sample.post(file, kind, rooms, ttl, notify)
        }
    }

    private class LaggingModel(private val sample: SampleAgent, private val post: SlowPost = SlowPost(sample)) : Agent by post {
        private val seen = MutableStateFlow(sample.model.value)
        override val model: StateFlow<AppModel> = seen
        val released get() = post.released

        fun catchUp() {
            seen.value = sample.model.value
        }
    }

    private fun TestScope.send(agent: Agent, events: MutableList<FlowEvent>): PostState {
        val state = closing(PostState(agent, Sample.friends, clock, Gallery(null)))
        state.moved = { event, _, _ -> events += event }
        runCurrent()
        state.prepare(LocalFile("/tmp/next.jpg"), Kind.KIND_PHOTO)
        state.send()
        runCurrent()
        return state
    }

    private suspend fun TestScope.sendWhileAnEarlierClipLands(events: MutableList<FlowEvent>): Pair<PostState, LaggingModel> {
        agent.uploadsHeld = true
        agent.post(LocalFile("/tmp/earlier.mp4"), Kind.KIND_CLIP, setOf(Sample.friends), 1.hours, false)
        val lagging = LaggingModel(agent)
        val state = send(lagging, events)

        agent.uploadsHeld = false
        agent.uploadsHeld = true
        lagging.catchUp()
        lagging.released.complete(Unit)
        runCurrent()
        state.closeSend()
        runCurrent()
        return state to lagging
    }

    @Test
    fun anEarlierClipThatLandsLateDoesNotLandTheNextSend() = runTestOnMain {
        val events = mutableListOf<FlowEvent>()
        val (state, lagging) = sendWhileAnEarlierClipLands(events)
        assertEquals(ArrivalStage.UPLOADING, assertIs<ArrivalPhase.Flying>(state.ui.flow.post.arrival).stage)

        lagging.catchUp()
        runCurrent()
        assertTrue(events.none { it is PostEvent.Landed }, "the earlier clip landed the photo: $events")

        agent.uploadsHeld = false
        lagging.catchUp()
        runCurrent()
        assertEquals(ArrivalStage.LANDED, assertIs<ArrivalPhase.Flying>(state.ui.flow.post.arrival).stage)
    }

    @Test
    fun aCancelledSendIsNotLandedByAnEarlierClipThatLandedLate() = runTestOnMain {
        val events = mutableListOf<FlowEvent>()
        val (state, lagging) = sendWhileAnEarlierClipLands(events)

        lagging.catchUp()
        runCurrent()
        agent.cancelUpload(agent.model.value.media.uploads.last().id)
        lagging.catchUp()
        advanceTimeBy(2.seconds)
        runCurrent()

        assertEquals(ArrivalPhase.None, state.ui.flow.post.arrival)
        assertTrue(events.none { it is PostEvent.Landed }, "the earlier clip landed the cancelled photo: $events")
    }

    @Test
    fun aSendWhoseUploadRowNeverShowedStillLandsOnItsPost() = runTestOnMain {
        agent.uploadsHeld = true
        val lagging = LaggingModel(agent)
        lagging.released.complete(Unit)
        val state = send(lagging, mutableListOf())
        state.closeSend()
        runCurrent()

        agent.uploadsHeld = false
        lagging.catchUp()
        runCurrent()

        assertEquals(ArrivalStage.LANDED, assertIs<ArrivalPhase.Flying>(state.ui.flow.post.arrival).stage)
    }

    @Test
    fun aPhotoArrivingDuringASendOpensNoMenuUnderTheSendStepAndIsTakenAfterIt() = runTestOnMain {
        val slow = SlowPost(agent)
        val state = closing(PostState(slow, Sample.friends, clock, Gallery(null)))
        runCurrent()
        state.prepare(LocalFile("/tmp/first.jpg"), Kind.KIND_PHOTO)
        state.send()
        runCurrent()
        val arrived = PostRequest.Share(TakenMedia.Photo("/tmp/second.jpg"))

        assertFalse(state.accept(arrived, null) {}, "the send under way took the photo")
        assertFalse(state.ui.flow.post.menuOpen, "a menu opened under the send step")

        slow.released.complete(Unit)
        runCurrent()

        assertTrue(state.accept(arrived, null) {})
        assertEquals("/tmp/second.jpg", state.ui.pending?.file?.path)
    }

    private class Videos : ClipMaker {
        var gate = CompletableDeferred(Unit)
        val video = VideoFile("/tmp/trip.mp4", 38.seconds, 1080, 1920)

        var readable = true

        override suspend fun open(file: String): VideoFile? {
            if (file != video.file) return VideoFile(file, video.length, video.width, video.height)
            gate.await()
            return video.takeIf { readable }
        }

        override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()

        var encoded = CompletableDeferred(Unit)

        override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T {
            encoded.await()
            return use(video.file)
        }
    }

    private fun PostState.arrive(media: TakenMedia, maker: ClipMaker? = null) = assertTrue(accept(PostRequest.Share(media), maker) {})

    @Test
    fun aVideoArrivingOverAWaitingPhotoTakesItsPlace() = runTestOnMain {
        val state = post()
        val videos = Videos()
        state.arrive(TakenMedia.Photo("/tmp/first.jpg"))

        state.arrive(TakenMedia.Video(videos.video.file), videos)
        runCurrent()

        assertNull(state.ui.pending, "the photo's send step stayed under the cut screen")
        assertEquals(videos.video, state.ui.flow.post.cutting)
    }

    @Test
    fun aVideoThatOpensAfterANewerPhotoDoesNotEraseIt() = runTestOnMain {
        val state = post()
        val videos = Videos().apply { gate = CompletableDeferred() }
        state.arrive(TakenMedia.Video(videos.video.file), videos)
        runCurrent()
        state.arrive(TakenMedia.Photo("/tmp/newer.jpg"))

        videos.gate.complete(Unit)
        runCurrent()

        assertEquals("/tmp/newer.jpg", state.ui.pending?.file?.path)
        assertNull(state.ui.flow.post.cutting, "the older video landed over the newer photo")
    }

    private fun TestScope.slowVideo(state: PostState): Videos {
        val videos = Videos().apply { gate = CompletableDeferred() }
        state.arrive(TakenMedia.Video(videos.video.file), videos)
        runCurrent()
        return videos
    }

    private fun TestScope.opens(videos: Videos) {
        videos.gate.complete(Unit)
        runCurrent()
    }

    private fun inTurn(name: String) = PostRequest.Share(TakenMedia.Photo("/tmp/$name.jpg", inLine = true))

    @Test
    fun aPhotoOfABatchWaitsUntilTheOneBeforeItIsClosed() = runTestOnMain {
        val state = post()
        val second = inTurn("second")
        assertTrue(state.accept(inTurn("first"), null) {})
        runCurrent()

        assertFalse(state.accept(second, null) {})
        assertEquals("/tmp/first.jpg", state.ui.pending?.file?.path)

        state.dismissPending()
        state.closeSend()
        assertTrue(state.accept(second, null) {})
        assertEquals("/tmp/second.jpg", state.ui.pending?.file?.path)
    }

    @Test
    fun aVideoOfABatchThatIsStillOpeningIsNotReplacedByTheNextFile() = runTestOnMain {
        val state = post()
        val videos = Videos().apply { gate = CompletableDeferred() }
        assertTrue(state.accept(PostRequest.Share(TakenMedia.Video(videos.video.file, inLine = true)), videos) {})
        runCurrent()

        assertFalse(state.accept(inTurn("second"), videos) {})
        opens(videos)

        assertEquals(videos.video, state.ui.flow.post.cutting)
    }

    @Test
    fun aDropOverTheLastFileOfABatchDoesNotReplaceIt() = runTestOnMain {
        val state = post()
        assertTrue(state.accept(inTurn("last"), null) {})
        runCurrent()

        assertFalse(state.accept(PostRequest.Share(TakenMedia.Photo("/tmp/newer.jpg")), null) {})

        assertEquals("/tmp/last.jpg", state.ui.pending?.file?.path)
    }

    @Test
    fun aVideoDroppedForAPhotoThatHasToWaitLeavesNoStepBehind() = runTestOnMain {
        val state = post()
        slowVideo(state)
        repeat(10) { agent.post(LocalFile("/tmp/$it.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.days, notify = false) }
        runCurrent()

        assertFalse(state.accept(PostRequest.Share(TakenMedia.Photo("/tmp/newer.jpg")), null) {})
        runCurrent()

        assertFalse(state.ui.stepUp, "the cancelled video still counts as opening and holds every waiting file")
    }

    @Test
    fun aSlowVideoDoesNotLandOverANewerVideo() = runTestOnMain {
        val state = post()
        val videos = slowVideo(state)
        state.arrive(TakenMedia.Video("/tmp/newer.mp4"), videos)
        runCurrent()

        opens(videos)

        assertEquals("/tmp/newer.mp4", state.ui.flow.post.cutting?.file)
    }

    @Test
    fun aSlowVideoDoesNotReturnAfterANewerPhotoWasSent() = runTestOnMain {
        val state = post()
        val videos = slowVideo(state)
        state.arrive(TakenMedia.Photo("/tmp/newer.jpg"))
        state.send()
        runCurrent()

        opens(videos)

        assertNull(state.ui.flow.post.cutting)
    }

    @Test
    fun aSlowVideoDoesNotReturnAfterANewerPhotoWasDismissed() = runTestOnMain {
        val state = post()
        val videos = slowVideo(state)
        state.arrive(TakenMedia.Photo("/tmp/newer.jpg"))
        state.dismissPending()

        opens(videos)

        assertNull(state.ui.flow.post.cutting)
    }

    @Test
    fun anOlderVideoThatFailsToOpenSaysNothingOverANewerPhoto() = runTestOnMain {
        val state = post()
        val videos = slowVideo(state).apply { readable = false }
        state.arrive(TakenMedia.Photo("/tmp/newer.jpg"))

        opens(videos)

        assertEquals(emptyList(), state.ui.events)
    }

    @Test
    fun aVideoThatOpensAfterSendWasTappedWaitsForTheSend() = runTestOnMain {
        val slow = SlowPost(agent)
        val state = closing(PostState(slow, Sample.friends, clock, Gallery(null)))
        runCurrent()
        state.prepare(LocalFile("/tmp/first.jpg"), Kind.KIND_PHOTO)
        val videos = slowVideo(state)
        state.send()
        runCurrent()

        opens(videos)
        assertNull(state.ui.flow.post.cutting, "the cut screen covered the send")

        slow.released.complete(Unit)
        runCurrent()
        assertEquals(videos.video, state.ui.flow.post.cutting)
    }

    private fun TestScope.outbox(agent: Agent = this@MediaStatesTest.agent) = closing(OutboxState(agent)).also { runCurrent() }

    private fun PostState.cutJob(videos: Videos) = clipJob(videos.video, ClipCut(Duration.ZERO, 5.seconds), videos, decoder = null)

    private fun TestScope.sendCut(state: PostState, outbox: OutboxState, videos: Videos) {
        state.on(PostEvent.VideoPicked(videos.video))
        outbox.sendClip(assertNotNull(state.cutJob(videos)))
        state.on(PostEvent.VideoClosed)
        runCurrent()
    }

    private fun clipsAdded(before: Set<MediaId>) =
        agent.model.value.media.items.values.flatten().map { it.ref }.filter { it.id !in before && it.kind == Kind.KIND_CLIP }.distinct()

    private fun postedIds() = agent.model.value.media.items.values.flatten().map { it.ref.id }.toSet()

    @Test
    fun aCutIsNotSentWhileAPhotoIsOnItsWay() = runTestOnMain {
        val slow = SlowPost(agent)
        val state = closing(PostState(slow, Sample.friends, clock, Gallery(null)))
        runCurrent()
        val videos = Videos()
        state.prepare(LocalFile("/tmp/first.jpg"), Kind.KIND_PHOTO)
        state.send()
        runCurrent()
        state.on(PostEvent.VideoPicked(videos.video))

        assertNull(state.cutJob(videos))
        assertEquals(videos.video, state.ui.flow.post.cutting, "the cut was lost with the refused send")

        slow.released.complete(Unit)
        runCurrent()

        assertNotNull(state.cutJob(videos))
    }

    @Test
    fun aPhotoArrivingWhileAClipEncodesOpensAndStaysAsTheClipPosts() = runTestOnMain {
        val state = post()
        val outbox = outbox()
        val videos = Videos().apply { encoded = CompletableDeferred() }
        val before = postedIds()
        sendCut(state, outbox, videos)

        state.arrive(TakenMedia.Photo("/tmp/newer.jpg"))
        assertEquals("/tmp/newer.jpg", state.ui.pending?.file?.path)

        videos.encoded.complete(Unit)
        runCurrent()
        val posted = assertIs<OutboxEvent.Posted>(outbox.ui.events.single())
        state.arrived(posted.sent)
        runCurrent()

        assertEquals("/tmp/newer.jpg", state.ui.pending?.file?.path, "the clip landing took the photo away")
        assertEquals(1, clipsAdded(before).size)
    }

    @Test
    fun aPhotoOpenedDuringATranscodeThatFailsIsKeptAndTheFailureIsReported() = runTestOnMain {
        val state = post()
        val outbox = outbox()
        val videos = Videos().apply { encoded = CompletableDeferred() }
        val before = postedIds()
        sendCut(state, outbox, videos)
        state.arrive(TakenMedia.Photo("/tmp/newer.jpg"))

        videos.encoded.completeExceptionally(IllegalStateException("encoder"))
        runCurrent()

        assertIs<OutboxEvent.Failed>(outbox.ui.events.single())
        assertEquals("/tmp/newer.jpg", state.ui.pending?.file?.path)
        assertEquals(emptyList(), outbox.ui.clips)
        assertEquals(0, clipsAdded(before).size)
    }

    @Test
    fun aFailedTranscodeSentAgainPostsTheClip() = runTestOnMain {
        val state = post()
        val outbox = outbox()
        val videos = Videos().apply { encoded = CompletableDeferred<Unit>().apply { completeExceptionally(IllegalStateException("encoder")) } }
        val before = postedIds()
        sendCut(state, outbox, videos)
        val failed = assertIs<OutboxEvent.Failed>(outbox.ui.events.single())
        outbox.consumed(failed)
        videos.encoded = CompletableDeferred(Unit)

        outbox.sendClip(failed.job)
        runCurrent()

        assertIs<OutboxEvent.Posted>(outbox.ui.events.single())
        assertEquals(1, clipsAdded(before).size)
    }

    @Test
    fun aClipStillPostsAfterItsRoomIsClosedMidTranscode() = runTestOnMain {
        val state = post()
        val outbox = outbox()
        val videos = Videos().apply { encoded = CompletableDeferred() }
        val before = postedIds()
        sendCut(state, outbox, videos)

        state.close()
        runCurrent()
        videos.encoded.complete(Unit)
        runCurrent()

        assertIs<OutboxEvent.Posted>(outbox.ui.events.single())
        assertEquals(1, clipsAdded(before).size)
    }

    @Test
    fun aVideoArrivingWhileAClipEncodesOpensItsEditorAtOnce() = runTestOnMain {
        val state = post()
        val videos = Videos().apply { encoded = CompletableDeferred() }
        sendCut(state, outbox(), videos)

        state.arrive(TakenMedia.Video("/tmp/next.mp4"), videos)
        runCurrent()

        assertEquals("/tmp/next.mp4", state.ui.flow.post.cutting?.file)
    }

    @Test
    fun aWaitingShareDoesNotReturnOverANewerPick() = runTestOnMain {
        val slow = SlowPost(agent)
        val state = closing(PostState(slow, Sample.friends, clock, Gallery(null)))
        runCurrent()
        state.prepare(LocalFile("/tmp/first.jpg"), Kind.KIND_PHOTO)
        state.send()
        runCurrent()
        val shared = PostRequest.Share(TakenMedia.Photo("/tmp/shared.jpg"))
        assertFalse(state.accept(shared, null) {})
        val picker = object : MediaPicker {
            override val takesDrops = false
            override val taken = emptyFlow<TakenMedia>()
            override val recovered = emptyFlow<TakenMedia>()
            override suspend fun pick() = TakenMedia.Photo("/tmp/picked.jpg")
        }
        backgroundScope.launch { state.pickMedia(picker, null) }
        runCurrent()

        slow.released.complete(Unit)
        runCurrent()

        assertTrue(state.accept(shared, null) {})
        assertEquals("/tmp/picked.jpg", state.ui.pending?.file?.path)
    }

    @Test
    fun aVideoThatOpensAfterTheLastSlotWasTakenWaitsBehindTheMenu() = runTestOnMain {
        val state = post()
        val videos = slowVideo(state)
        repeat(10) { agent.post(LocalFile("/tmp/$it.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.days, notify = false) }
        runCurrent()

        opens(videos)

        assertNull(state.ui.flow.post.cutting, "a cut screen that cannot send opened")
        assertTrue(state.ui.flow.post.menuOpen)
    }

    @Test
    fun theCameraPopupIsGoneWhenAVideoHeldAtThePostLimitOpensAfterADelete() = runTestOnMain {
        val state = post()
        repeat(10) { agent.post(LocalFile("/tmp/$it.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.days, notify = false) }
        runCurrent()
        val videos = Videos()
        val request = PostRequest.Share(TakenMedia.Video(videos.video.file))
        assertFalse(state.accept(request, videos) {})
        assertTrue(state.ui.flow.post.menuOpen)

        state.ui.posts.forEach { state.delete(it.media) }
        runCurrent()
        assertTrue(state.accept(request, videos) {})
        runCurrent()

        assertEquals(videos.video, state.ui.flow.post.cutting)
        assertFalse(state.ui.flow.post.menuOpen, "the popup stayed open under the cut screen")
    }

    @Test
    fun aFailedSendIsSaidBeforeAWaitingPhotoReplacesItsSendStep() = runTestOnMain {
        val state = post()
        state.prepare(LocalFile(""), Kind.KIND_PHOTO)
        state.send()
        runCurrent()
        assertNotNull(state.sendFailure.value)

        state.arrive(TakenMedia.Photo("/tmp/second.jpg"))

        assertEquals(1, state.ui.events.size, "the failed photo and its error vanished at once")
        assertNull(state.sendFailure.value)
    }

    @Test
    fun aFailedSendIsSaidBeforeAWaitingVideoReplacesItsSendStep() = runTestOnMain {
        val state = post()
        val videos = Videos()
        state.prepare(LocalFile(""), Kind.KIND_PHOTO)
        state.send()
        runCurrent()

        state.arrive(TakenMedia.Video(videos.video.file), videos)
        runCurrent()

        assertEquals(1, state.ui.events.size, "the failed photo and its error vanished at once")
        assertNull(state.sendFailure.value)
    }

    @Test
    fun aNewClipAlsoOffersTheNoticeWithItsOwnLifetime() = runTestOnMain {
        val state = post()
        val before = state.ui.posts.map { it.media }.toSet()

        state.deliver(LocalFile("/tmp/a.mp4"), Kind.KIND_CLIP, cover = null)
        runCurrent()

        val event = assertIs<ArrivalPhase.Flying>(state.ui.flow.post.arrival).sent
        assertEquals(Kind.KIND_CLIP, event.media.kind)
        assertEquals(clock.now() + 1.days, state.ui.posts.single { it.media !in before }.expiresAt)
    }

    @Test
    fun aPickCancelledByTheUserPostsNothing() = runTestOnMain {
        val state = post(path = null)
        val before = state.ui.posts

        state.pick(PhotoSource.CAMERA)
        runCurrent()

        assertEquals(before, state.ui.posts)
        assertEquals(ArrivalPhase.None, state.ui.flow.post.arrival)
    }

    @Test
    fun withNoRoomChosenNothingIsPosted() = runTestOnMain {
        val state = post()
        val before = state.ui.posts
        state.pick(PhotoSource.GALLERY)
        runCurrent()
        state.toggle(Sample.friends)
        state.send()
        runCurrent()

        assertEquals(before, state.ui.posts)
        assertNotNull(state.ui.pending)
    }

    @Test
    fun aFullSeriesRefusesAnotherPost() = runTestOnMain {
        val state = post()
        repeat(10) {
            state.pick(PhotoSource.GALLERY)
            runCurrent()
            state.send()
            runCurrent()
        }

        assertTrue(state.ui.full)
        val count = state.ui.posts.size
        state.pick(PhotoSource.GALLERY)
        runCurrent()
        assertEquals(count, state.ui.posts.size)

        state.prepare(LocalFile("/tmp/dropped.jpg"), Kind.KIND_PHOTO)

        assertNotNull(state.ui.pending, "a photo handed to a full series was dropped")
        assertFalse(state.ui.canPost)
    }

    @Test
    fun theNextViewerStaysOpenAfterAPostVanishedWhileItsViewerWaitedToDeleteIt() = runTestOnMain {
        val state = post()
        state.ui.posts.drop(1).forEach { state.delete(it.media) }
        val first = state.ui.posts.single()
        state.view(first.media)
        state.delete(first.media)
        assertEquals(first.media, state.ui.deleteAfterViewer)

        agent.deleteMedia(first.media)
        runCurrent()
        val second = singleRoomPost(state)
        state.view(second.media)

        assertEquals(second.media, state.ui.viewing)
        assertEquals(null, state.ui.deleteAfterViewer)
    }

    @Test
    fun aSecondDeleteWhileTheViewerClosesDoesNotRemoveThePostUnderIt() = runTestOnMain {
        val state = post()
        state.ui.posts.drop(1).forEach { state.delete(it.media) }
        val row = state.ui.posts.single()
        state.view(row.media)

        state.delete(row.media)
        state.delete(row.media)
        runCurrent()

        assertTrue(state.ui.posts.any { it.media == row.media })
        assertEquals(row.media, state.ui.deleteAfterViewer)
        assertTrue(agent.model.value.media.items.values.flatten().any { it.ref.id == row.media })

        state.closeViewer()
        runCurrent()

        assertTrue(state.ui.posts.none { it.media == row.media })
        assertEquals(null, state.ui.deleteAfterViewer)
        assertFalse(onServer(row.media))
    }

    private fun onServer(media: MediaId) = agent.model.value.media.items.values.flatten().any { it.ref.id == media }

    private fun notifyAt(media: MediaId) = agent.model.value.media.items.values.flatten().first { it.ref.id == media }.notifyAt

    private fun TestScope.postOfferingUndo() = post().apply { removals.offerUndo(true) }

    private fun TestScope.undoWindowEnds(state: PostState) {
        state.removals.finish()
        runCurrent()
    }

    @Test
    fun aDeletedPostStaysOnTheServerUntilItsUndoWindowEnds() = runTestOnMain {
        val state = postOfferingUndo()
        val row = state.ui.posts.first()

        state.delete(row.media)
        runCurrent()
        assertEquals(row.media to row.kind, state.ui.removal?.let { it.media to it.kind })
        assertEquals(setOf(row.media.bytes.hex()), state.removed.value)
        assertTrue(onServer(row.media))

        undoWindowEnds(state)
        assertEquals(null, state.ui.removal)
        assertFalse(onServer(row.media))
        assertTrue(state.ui.posts.none { it.media == row.media })
    }

    @Test
    fun undoBringsThePostBackAndNothingIsDeletedLater() = runTestOnMain {
        val state = postOfferingUndo()
        val before = state.ui.posts
        state.delete(before.first().media)
        val removal = assertNotNull(state.ui.removal)

        state.removals.undo(removal)
        assertEquals(before, state.ui.posts)
        assertEquals(null, state.ui.removal)

        state.removals.finish(removal)
        runCurrent()
        assertEquals(before, state.ui.posts)
        assertTrue(onServer(before.first().media))
    }

    @Test
    fun aSecondDeleteSendsTheFirstAtOnceAndUndoReturnsOnlyTheSecond() = runTestOnMain {
        val state = postOfferingUndo()
        val (first, second) = state.ui.posts.map { it.media }

        state.delete(first)
        val firstRemoval = assertNotNull(state.ui.removal)
        state.delete(second)
        state.removals.finish(firstRemoval)
        runCurrent()
        assertFalse(onServer(first))
        val secondRemoval = assertNotNull(state.ui.removal)
        assertEquals(second, secondRemoval.media)

        state.removals.undo(secondRemoval)
        undoWindowEnds(state)
        assertTrue(state.ui.posts.none { it.media == first })
        assertTrue(state.ui.posts.any { it.media == second })
    }

    @Test
    fun leavingTheRoomInsideTheUndoWindowDeletesThePostOnTheServer() = runTestOnMain {
        val state = postOfferingUndo()
        val media = state.ui.posts.first().media
        state.delete(media)

        state.close()
        runCurrent()

        assertFalse(onServer(media))
    }

    @Test
    fun theViewerStaysUnderTheLastRoomQuestion() = runTestOnMain {
        val state = post()
        val row = singleRoomPost(state)
        state.view(row.media)

        state.togglePosted(row.media, row.rooms.single().id)
        assertEquals(row.media, state.ui.lastRoom?.media)
        assertEquals(row.media, state.ui.viewing)

        state.dismissLastRoom()
        assertEquals(null, state.ui.lastRoom)
        assertEquals(row.media, state.ui.viewing)
    }

    @Test
    fun aDeleteLeftForTheViewerRunsWhenTheRoomIsLeftBeforeTheViewerCloses() = runTestOnMain {
        var deletes = 0
        val counting = object : Agent by agent {
            override suspend fun deleteMedia(media: MediaId) {
                deletes++
                agent.deleteMedia(media)
            }
        }
        val state = closing(PostState(counting, Sample.friends, clock, null)).also { runCurrent() }
        val media = state.ui.posts.first().media
        state.view(media)
        state.delete(media)

        state.close()
        state.closeViewer()
        runCurrent()

        assertEquals(1, deletes)
        assertEquals(null, state.ui.deleteAfterViewer)
        assertTrue(agent.model.value.media.items.values.flatten().none { it.ref.id == media })
    }

    @Test
    fun aDeleteStillOnItsWayReachesTheServerAfterTheRoomIsLeft() = runTestOnMain {
        val answer = CompletableDeferred<Unit>()
        val held = object : Agent by agent {
            override suspend fun deleteMedia(media: MediaId) {
                answer.await()
                agent.deleteMedia(media)
            }
        }
        val state = closing(PostState(held, Sample.friends, clock, null)).also { runCurrent() }
        val media = state.ui.posts.first().media
        state.view(media)
        state.delete(media)
        state.closeViewer()

        state.close()
        answer.complete(Unit)
        runCurrent()

        assertTrue(agent.model.value.media.items.values.flatten().none { it.ref.id == media })
    }

    @Test
    fun deletingAPostRemovesItFromEveryRoom() = runTestOnMain {
        val state = post()
        val shared = state.ui.posts.first { it.rooms.size > 1 }
        state.delete(shared.media)
        runCurrent()

        assertTrue(state.ui.posts.none { it.media == shared.media })
        assertFalse(onServer(shared.media))
    }

    @Test
    fun aFastDoubleDeleteDeletesOnce() = runTestOnMain {
        val state = post()
        val row = state.ui.posts.first()
        state.delete(row.media)
        state.delete(row.media)
        runCurrent()
        assertTrue(state.ui.posts.none { it.media == row.media })
        assertTrue(state.ui.failures.isEmpty())
    }

    @Test
    fun deletingAPostHidesItBeforeTheAgentAnswers() = runTestOnMain {
        val state = post()
        val row = state.ui.posts.first()
        val count = state.ui.count
        state.delete(row.media)

        assertTrue(state.ui.posts.none { it.media == row.media })
        assertEquals(count - 1, state.ui.count)
        runCurrent()
        assertTrue(state.ui.posts.none { it.media == row.media })
        assertEquals(count - 1, state.ui.count)
    }

    @Test
    fun aPostWithAHeldWriteSaysItWaitsForSpace() = runTestOnMain {
        val waiting = MutableStateFlow(emptyList<PendingWrite>())
        val models = combine(agent.model, waiting) { live, held -> live.copy(pending = held) }
            .stateIn(backgroundScope, SharingStarted.Eagerly, agent.model.value)
        val holding = object : Agent by agent {
            override val model = models
        }
        val state = closing(PostState(holding, Sample.friends, clock, Gallery(null)))
        agent.post(LocalFile("/tmp/one.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.days, notify = true)
        runCurrent()
        val post = state.ui.posts.last()

        waiting.value = listOf(
            PendingWrite(PendingKind.Photo, PendingTarget.Media(post.media), PendingState.Held(ClientError.Limit("room_log_server_quota", null))),
        )
        runCurrent()
        assertTrue(state.ui.posts.single { it.media == post.media }.awaitsSpace)

        waiting.value = emptyList()
        runCurrent()
        assertFalse(state.ui.posts.single { it.media == post.media }.awaitsSpace)
    }

    @Test
    fun aPostGoneFromTheModelAfterItsLifetimeLeavesTheList() = runTestOnMain {
        val state = post()
        val count = state.ui.posts.size

        agent.advance(2.days)
        runCurrent()

        assertTrue(state.ui.posts.size < count)
    }

    @Test
    fun aFailedPostIsKeptAsTheSendFailureNotAsAnEvent() = runTestOnMain {
        val state = post()
        state.prepare(LocalFile(""), Kind.KIND_PHOTO)
        state.send()
        runCurrent()

        assertNotNull(state.sendFailure.value)
        assertEquals(ArrivalPhase.None, state.ui.flow.post.arrival)
    }

    @Test
    fun theSendFailureClearsWhenThePreviewIsDroppedOrReplaced() = runTestOnMain {
        val state = post()
        state.prepare(LocalFile(""), Kind.KIND_PHOTO)
        state.send()
        runCurrent()
        assertNotNull(state.sendFailure.value)

        state.dismissPending()
        assertNull(state.sendFailure.value)

        state.prepare(LocalFile(""), Kind.KIND_PHOTO)
        state.send()
        runCurrent()
        assertNotNull(state.sendFailure.value)
        state.prepare(LocalFile("a.jpg"), Kind.KIND_PHOTO)
        assertNull(state.sendFailure.value)
    }

    @Test
    fun anOfflineSendIsKeptAsOfflineForTheButtonLabel() = runTestOnMain {
        val offline = object : Agent by agent {
            override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId =
                throw ClientError.Offline
        }
        val state = closing(PostState(offline, Sample.friends, clock, null))
        runCurrent()
        state.prepare(LocalFile("a.jpg"), Kind.KIND_PHOTO)
        state.send()
        runCurrent()

        assertEquals(ClientError.Offline, state.sendFailure.value)
    }

    @Test
    fun theOutboxShowsAQueuedASendingAndAFailedUpload() = runTestOnMain {
        val outbox = closing(OutboxState(agent)).also { runCurrent() }

        val rows = outbox.ui.rows
        assertEquals(3, rows.size)
        assertEquals(OutboxPhase.Waiting, rows[0].phase)
        assertEquals(listOf("Friends"), rows[0].rooms)
        assertEquals(0.4f, (rows[1].phase as OutboxPhase.Sending).progress)
        assertEquals(OutboxPhase.Failed(ClientError.Offline), rows[2].phase)
        assertEquals(1, outbox.ui.failed.size)
        assertTrue(outbox.ui.waiting)
        assertEquals(0.4f, outbox.ui.sendingProgress)
    }

    @Test
    fun theArrivalRingOfACutStartsWhereItsLineStood() = runTestOnMain {
        val made = CompletableDeferred<Unit>()
        val videos = Videos()
        val held = object : ClipMaker by videos {
            override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T {
                made.await()
                return videos.make(video, cut, progress, use)
            }
        }
        val state = post()
        val outbox = outbox()
        state.on(PostEvent.VideoPicked(videos.video))
        outbox.sendClip(assertNotNull(state.clipJob(videos.video, ClipCut(Duration.ZERO, 5.seconds), held, decoder = null)))
        backgroundScope.launch(BroadcastFrameClock()) { outbox.ring.follow(null, outbox.ui.sendingProgress, of = outbox.ui.ringSend) }
        runCurrent()

        made.complete(Unit)
        runCurrent()

        val sent = assertIs<OutboxEvent.Posted>(outbox.ui.events.single()).sent
        assertEquals(outbox.ring.drawn(), outbox.ring.takeOver(sent.upload, 0.9f))
    }

    @Test
    fun oneSendOfACutPostsItToTheChosenRoomsAndNotifies() = runTestOnMain {
        val state = post()
        val outbox = outbox()
        val videos = Videos()
        val before = state.ui.posts
        state.on(PostEvent.VideoPicked(videos.video))
        state.toggle(Sample.weekend)
        outbox.sendClip(assertNotNull(state.cutJob(videos)))
        state.on(PostEvent.VideoClosed)
        runCurrent()

        state.arrived(assertIs<OutboxEvent.Posted>(outbox.ui.events.single()).sent)
        runCurrent()

        val event = assertIs<ArrivalPhase.Flying>(state.ui.flow.post.arrival).sent
        assertEquals(setOf(Sample.friends, Sample.weekend), event.rooms.map { it.id }.toSet())
        val added = state.ui.posts.single { it.media !in before.map { post -> post.media } }
        assertEquals(clock.now() + 1.days, added.expiresAt)
        assertNotNull(notifyAt(added.media))
        assertNull(state.ui.pending, "the cut opened a second send step")
        assertNull(state.ui.flow.post.cutting)
    }

    @Test
    fun aClosedOrRecreatedRecorderStateOnlyReleasesTheTake() = runTestOnMain {
        val recorder = Recorder(permitted = true, grants = true)

        closing(ClipRecorderState(recorder)).close()
        closing(ClipRecorderState(recorder))

        assertEquals(3, recorder.released)
    }

    @Test
    fun aDeniedMicrophoneOrCameraStartsNoRecordingAndSaysSo() = runTestOnMain {
        val state = closing(ClipRecorderState(Recorder(permitted = false, grants = false)))

        state.start()
        runCurrent()

        assertEquals(listOf(ClipEvent.PermissionDenied), state.events)
        assertEquals(ClipStage.IDLE, state.control.steady.stage)
    }

    @Test
    fun aGrantedPermissionStartsALockedRecording() = runTestOnMain {
        val state = closing(ClipRecorderState(Recorder(permitted = false, grants = true)))

        state.start()
        runCurrent()

        assertTrue(state.events.isEmpty())
        assertNotNull(state.control.steady.stage.takeIf { it != ClipStage.IDLE })
    }

    @Test
    fun pickingAPhotoOnlyPreparesItAndDiscardDoesNotPost() = runTestOnMain {
        val state = post()
        val before = state.ui.posts
        state.pick(PhotoSource.GALLERY)
        runCurrent()

        assertEquals(PendingMedia(LocalFile("/tmp/a.jpg"), Kind.KIND_PHOTO), state.ui.pending)
        assertEquals(setOf(Sample.friends), state.ui.chosen)
        assertEquals(before, state.ui.posts)
        assertTrue(state.ui.events.isEmpty())
        state.dismissPending()
        assertEquals(null, state.ui.pending)
        assertEquals(before, state.ui.posts)
    }

    @Test
    fun theSendStepIsUpBeforeTheChosenPhotoIsCopied() = runTestOnMain {
        val state = post()
        state.expect(Kind.KIND_PHOTO)

        assertEquals(Kind.KIND_PHOTO, state.ui.preparing)
        assertEquals(SendPhase.Preparing(Kind.KIND_PHOTO), state.ui.send)
        assertFalse(state.ui.canPost)
        val session = state.ui.session
        state.toggle(Sample.office)

        state.prepare(LocalFile("/tmp/a.jpg"), Kind.KIND_PHOTO)

        assertEquals(PendingMedia(LocalFile("/tmp/a.jpg"), Kind.KIND_PHOTO), state.ui.pending)
        assertEquals(null, state.ui.preparing)
        assertIs<SendPhase.Open>(state.ui.send)
        assertEquals(session, state.ui.session)
        assertEquals(setOf(Sample.friends, Sample.office), state.ui.chosen)
        assertTrue(state.ui.canPost)
    }

    @Test
    fun aPhotoSourceRaisesTheSendStepBeforeItReturns() = runTestOnMain {
        val shot = CompletableDeferred<String?>()
        val camera = object : PhotoSources {
            override val sources = listOf(PhotoSource.CAMERA)

            override suspend fun pick(source: PhotoSource): String? = shot.await()
        }
        val state = closing(PostState(agent, Sample.friends, clock, camera)).also { runCurrent() }

        state.pick(PhotoSource.CAMERA)
        runCurrent()
        assertEquals(SendPhase.Preparing(Kind.KIND_PHOTO), state.ui.send)

        shot.complete(null)
        runCurrent()
        assertEquals(null, state.ui.preparing)
        assertEquals(SendPhase.Idle, state.ui.send)
    }

    @Test
    fun aFailedCopyTakesTheSendStepDown() = runTestOnMain {
        val state = post()
        state.expect(Kind.KIND_PHOTO)

        state.abandonExpected()

        assertEquals(null, state.ui.preparing)
        assertEquals(SendPhase.Idle, state.ui.send)
    }

    @Test
    fun eachNewPreviewStartsWithTheCurrentRoom() = runTestOnMain {
        val state = post()
        state.prepare(LocalFile("first.jpg"), Kind.KIND_PHOTO)
        state.toggle(Sample.office)
        state.dismissPending()
        state.prepare(LocalFile("second.jpg"), Kind.KIND_PHOTO)

        assertEquals(setOf(Sample.friends), state.ui.chosen)
        assertEquals("second.jpg", state.ui.pending?.file?.path)
    }

    @Test
    fun aFailedSendKeepsThePreviewAndChoicesForRetry() = runTestOnMain {
        val state = post()
        state.prepare(LocalFile(""), Kind.KIND_PHOTO)
        state.toggle(Sample.office)
        state.send()
        runCurrent()

        assertNotNull(state.sendFailure.value)
        assertNotNull(state.ui.pending)
        assertEquals(setOf(Sample.friends, Sample.office), state.ui.chosen)
        assertFalse(state.ui.submitting)
    }

    @Test
    fun sendCannotSubmitTheSamePendingMediaTwice() = runTestOnMain {
        val state = post()
        val before = state.ui.posts.size
        state.prepare(LocalFile("a.jpg"), Kind.KIND_PHOTO)
        state.send()
        state.send()
        runCurrent()

        assertEquals(before + 1, state.ui.posts.size)
    }

    @Test
    fun aTrimmedClipStaysInItsUseCallbackUntilThePostReturns() = runTestOnMain {
        val slow = SlowPost(agent)
        val state = closing(PostState(slow, Sample.friends, clock, Gallery(null))).also { runCurrent() }
        var released = false
        val videos = Videos()
        val maker = object : ClipMaker by videos {
            override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T =
                videos.make(video, cut, progress, use).also { released = true }
        }
        state.on(PostEvent.VideoPicked(videos.video))
        outbox(slow).sendClip(assertNotNull(state.clipJob(videos.video, ClipCut(Duration.ZERO, 5.seconds), maker, decoder = null)))
        runCurrent()
        assertFalse(released, "the clip file was deleted before it was posted")

        slow.released.complete(Unit)
        runCurrent()

        assertTrue(released)
    }

    @Test
    fun postedRoomsCanBeRemovedAndAddedWithoutChangingTheLifetime() = runTestOnMain {
        val state = post()
        val shared = state.ui.posts.first { it.rooms.size > 1 }
        val removed = shared.rooms.first().id
        val announced = notifyAt(shared.media)
        state.togglePosted(shared.media, removed)
        runCurrent()
        assertEquals(shared.rooms.map { it.id }.toSet() - removed, state.ui.posts.first { it.media == shared.media }.rooms.map { it.id }.toSet())
        assertEquals(null, state.ui.lastRoom)
        state.togglePosted(shared.media, removed)
        runCurrent()
        val updated = state.ui.posts.first { it.media == shared.media }
        assertEquals(shared.rooms, updated.rooms)
        assertEquals(shared.expiresAt, updated.expiresAt)
        assertEquals(announced, notifyAt(shared.media))
        assertTrue(state.ui.events.isEmpty())
    }

    @Test
    fun aRoomToggleOnAPostFlipsAtOnceInsteadOfBlinkingTheRowWhileTheChangeIsSent() = runTestOnMain {
        val sending = CompletableDeferred<Unit>()
        val slow = object : Agent by agent {
            override suspend fun setMediaRooms(media: MediaId, rooms: Set<RoomId>) {
                sending.await()
                agent.setMediaRooms(media, rooms)
            }
        }
        val state = closing(PostState(slow, Sample.friends, clock, Gallery("/tmp/a.jpg"))).also { runCurrent() }
        val shared = state.ui.posts.first { it.rooms.size > 1 }
        val removed = shared.rooms.first().id
        val wanted = shared.rooms.map { it.id }.toSet() - removed

        state.togglePosted(shared.media, removed)
        runCurrent()
        assertEquals(wanted, state.ui.changingRooms[shared.media])

        sending.complete(Unit)
        runCurrent()
        assertEquals(wanted, state.ui.posts.first { it.media == shared.media }.rooms.map { it.id }.toSet())
        assertNull(state.ui.changingRooms[shared.media])
    }

    @Test
    fun aFailedRoomToggleOnAPostFallsBackToTheRoomsItHas() = runTestOnMain {
        val failing = object : Agent by agent {
            override suspend fun setMediaRooms(media: MediaId, rooms: Set<RoomId>) = throw ClientError.Offline
        }
        val state = closing(PostState(failing, Sample.friends, clock, Gallery("/tmp/a.jpg"))).also { runCurrent() }
        val shared = state.ui.posts.first { it.rooms.size > 1 }

        state.togglePosted(shared.media, shared.rooms.first().id)
        runCurrent()
        assertNull(state.ui.changingRooms[shared.media])
        assertEquals(shared.rooms, state.ui.posts.first { it.media == shared.media }.rooms)
        assertEquals(PostAct.ROOMS, state.ui.failures[shared.media]?.act)
    }

    @Test
    fun removingTheLastRoomCanBeCancelledOrConfirmed() = runTestOnMain {
        val state = post()
        val row = singleRoomPost(state)
        state.togglePosted(row.media, row.rooms.single().id)
        runCurrent()
        assertEquals(LastRoom(row.media, row.rooms.single()), state.ui.lastRoom)
        state.dismissLastRoom()
        assertEquals(null, state.ui.lastRoom)

        state.togglePosted(row.media, row.rooms.single().id)
        val request = state.ui.lastRoom
        state.dismissLastRoom()
        state.confirmLastRoom(request)
        runCurrent()
        assertTrue(state.ui.posts.none { it.media == row.media })
        assertEquals(null, state.ui.lastRoom)
    }

    @Test
    fun aSendLeavesEveryCardLayoutAsItWas() = runTestOnMain {
        val state = post()
        val before = assertNotNull(agent.model.value.me).content
        state.toggle(Sample.weekend)

        state.deliver(LocalFile("/tmp/c.mp4"), Kind.KIND_CLIP, cover = null)
        runCurrent()

        val after = assertNotNull(agent.model.value.me).content
        assertEquals(before.main_card?.layout, after.main_card?.layout)
        assertEquals(before.room_cards.mapValues { it.value.layout }, after.room_cards.mapValues { it.value.layout })
    }

    @Test
    fun aLastRoomConfirmationDoesNotDeleteAPostWhoseAudienceChanged() = runTestOnMain {
        val state = post()
        val row = singleRoomPost(state)
        state.togglePosted(row.media, row.rooms.single().id)
        val request = state.ui.lastRoom
        agent.setMediaRooms(row.media, setOf(Sample.friends, Sample.weekend))
        runCurrent()
        state.confirmLastRoom(request)
        runCurrent()
        assertTrue(state.ui.posts.any { it.media == row.media })
        assertEquals(null, state.ui.lastRoom)
    }
}
