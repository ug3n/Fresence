package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.Heard
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleConfig
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.ui.platform.MediaPicker
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.report.FeedbackReport
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.media_pick_failed
import app.fresence.ui.room.IdleClipRecorder
import app.fresence.ui.room.MEDIA_MENU_TAG
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private const val NOTICE_FRAMES = 30

@OptIn(ExperimentalTestApi::class)
class PostEntryTest : MainClockTest() {
    private fun runBare(block: ComposeUiTest.() -> Unit) = runSkikoOnMainClock { block() }

    private val actions = CoroutineScope(Dispatchers.Unconfined)
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val state = AppState(agent, "0.30.1", actions) {}

    private class Camera : PhotoSources {
        override val sources = listOf(PhotoSource.CAMERA, PhotoSource.GALLERY)
        val picks = mutableListOf<PhotoSource>()

        override suspend fun pick(source: PhotoSource): String? {
            picks += source
            return "/tmp/${source.name.lowercase()}.jpg"
        }
    }

    private class Drops : MediaPicker {
        val dropped = MutableSharedFlow<TakenMedia>(extraBufferCapacity = 4)
        override val takesDrops = true
        override val taken: Flow<TakenMedia> = dropped
        override val recovered: Flow<TakenMedia> = emptyFlow()

        override suspend fun pick(): TakenMedia? = null
    }

    private class Posting(
        override val photoSources: PhotoSources?,
        override val mediaPicker: MediaPicker? = null,
        override val clipRecorder: ClipRecorder? = null,
        override val clipMaker: ClipMaker? = null,
        override val feedback: FeedbackChannel? = null,
    ) : BarePlatform() {
        val warned = mutableListOf<Throwable?>()

        override fun logWarn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
            if (event == "video_unreadable") warned += cause
        }
    }

    private class Unreadable : ClipMaker {
        val failure = IllegalStateException("unreadable")

        override suspend fun open(file: String): VideoFile? = if (file.endsWith("trip.mp4")) VideoFile(file, 38.seconds, 1080, 1920) else throw failure

        override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()

        override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T = use(video.file)
    }

    @Test
    fun anUnreadableVideoIsNamedAndLoggedWhileTheSamplesHideTheButton() = runBare {
        val full = sampleModel(clock.now(), sampleConfig().copy(samples_gone = false, launch_shown = true))
        val me = full.me?.account
        val room = full.rooms.first()
        val alone = full.copy(rooms = listOf(room.copy(members = room.members.filter { it.account == me })), cards = emptyMap(), people = emptyMap())
        val drops = Drops()
        val maker = Unreadable()
        val platform = Posting(Camera(), drops, clipMaker = maker)
        setContent { TestShell(AppState(SampleAgent(clock, alone), "0.30.1", actions) {}, platform, actions, computer = false, clock = clock) }
        waitForIdle()
        onNodeWithContentDescription("Photos and clips").assertDoesNotExist()

        mainClock.autoAdvance = false
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/broken.mp4"))
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }

        onAllNodes(hasText("Could not open this video") and hasAnyAncestor(hasTestTag(NOTICE_TAG)), useUnmergedTree = true).assertCountEquals(1)
        assertEquals(listOf<Throwable?>(maker.failure), platform.warned)
    }

    @Test
    fun anUnreadableVideoIsNamedWhileTheCutScreenCoversTheButton() = runBare {
        val drops = Drops()
        home(Posting(Camera(), drops, clipMaker = Unreadable()))
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/trip.mp4"))
        waitForIdle()

        mainClock.autoAdvance = false
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/broken.mp4"))
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }

        onAllNodes(hasText("Could not open this video") and hasAnyAncestor(hasTestTag(NOTICE_TAG)), useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun anUnreadableVideoIsNamedOverTheSendStepOfAPhone() = anUnreadableVideoIsNamedOverAWaitingPhoto(computer = false)

    @Test
    fun anUnreadableVideoIsNamedOverTheSendDialogOfAComputer() = anUnreadableVideoIsNamedOverAWaitingPhoto(computer = true)

    private fun anUnreadableVideoIsNamedOverAWaitingPhoto(computer: Boolean) = runBare {
        val drops = Drops()
        setContent { TestShell(state, Posting(Camera(), drops, clipMaker = Unreadable()), actions, computer = computer, clock = clock) }
        waitForIdle()
        drops.dropped.tryEmit(TakenMedia.Photo("/tmp/waiting.jpg"))
        waitForIdle()
        onNodeWithText("Send").assertExists()

        mainClock.autoAdvance = false
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/broken.mp4"))
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }

        val named = hasText("Could not open this video")
        onAllNodes(named, useUnmergedTree = true).assertCountEquals(1)
        onAllNodes(named and hasAnyAncestor(hasTestTag(NOTICE_TAG)), useUnmergedTree = true).assertCountEquals(1)
    }

    @Test
    fun aRefusedVideoIsANoticeWhileTheCameraMenuCoversTheButton() = runBare {
        val drops = Drops()
        home(Posting(Camera(), drops, clipMaker = Unreadable()))
        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()
        assertTrue(menuShown())

        mainClock.autoAdvance = false
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/broken.mp4"))
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }

        assertSaidOnceInANotice("Could not open this video")
    }

    @Test
    fun aRefusedVideoIsANoticeWhileAnOwnPostIsFullScreen() = runBare {
        withoutFailedUpload()
        val drops = Drops()
        home(Posting(Camera(), drops, clipMaker = Unreadable()))
        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()
        onAllNodesWithTag(POST_THUMB_TAG).onLast().performClick()
        waitForIdle()

        mainClock.autoAdvance = false
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/broken.mp4"))
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }

        assertSaidOnceInANotice("Could not open this video")
    }

    private fun ComposeUiTest.assertSaidOnceInANotice(text: String) {
        onAllNodes(hasText(text), useUnmergedTree = true).assertCountEquals(1)
        onAllNodes(hasText(text) and hasAnyAncestor(hasTestTag(NOTICE_TAG)), useUnmergedTree = true).assertCountEquals(1)
    }

    private class SlowCut : ClipMaker {
        val made = CompletableDeferred<Unit>()

        override suspend fun open(file: String): VideoFile = VideoFile(file, 38.seconds, 1080, 1920)

        override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()

        override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T {
            made.await()
            return use(video.file)
        }
    }

    @Test
    fun aVideoDroppedWhileASentClipIsStillBeingCutOpensAtOnce() = runBare {
        val drops = Drops()
        val maker = SlowCut()
        home(Posting(Camera(), drops, clipMaker = maker))
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/older.mp4"))
        waitForIdle()
        val before = posts()
        mainClock.autoAdvance = false
        onNodeWithText("Send").performClick()
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/newer.mp4"))
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }
        onNodeWithText("Send").assertExists()
        assertEquals(before, posts(), "the clip was posted before it was cut")

        maker.made.complete(Unit)
        mainClock.autoAdvance = true
        waitForIdle()

        assertEquals(1, (posts() - before).size, "the sent cut did not reach the room")
        onNodeWithContentDescription("Delete").assertExists()
    }

    private class FailsOnce : ClipMaker {
        private var failed = false

        override suspend fun open(file: String): VideoFile = VideoFile(file, 38.seconds, 1080, 1920)

        override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()

        override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T {
            if (!failed) {
                failed = true
                error("encoder")
            }
            return use(video.file)
        }
    }

    @Test
    fun aClipThatFailedToBeCutIsOfferedAgainInANotice() = runBare {
        val drops = Drops()
        home(Posting(Camera(), drops, clipMaker = FailsOnce()))
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/trip.mp4"))
        waitForIdle()
        val before = posts()
        mainClock.autoAdvance = false
        onNodeWithText("Send").performClick()
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }
        assertEquals(before, posts())

        onNode(hasText("Retry") and hasAnyAncestor(hasTestTag(NOTICE_TAG)), useUnmergedTree = true).performClick()
        mainClock.autoAdvance = true
        waitForIdle()

        assertEquals(1, (posts() - before).size, "the retried clip did not reach the room")
    }

    @Test
    fun theCutEditorFadesAwayAfterSend() = runBare {
        val drops = Drops()
        home(Posting(Camera(), drops, clipMaker = SlowCut()))
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/trip.mp4"))
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithText("Send").performClick()
        repeat(3) { mainClock.advanceTimeByFrame() }
        onNodeWithText("Send").assertExists()

        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }
        onNodeWithText("Send").assertDoesNotExist()
    }

    @Test
    fun theCutOffersRoomsOnlyWhenThereIsMoreThanOne() = runBare {
        rooms.value = joined.copy(rooms = joined.rooms.take(1))
        val drops = Drops()
        setContent { TestShell(roomless(), Posting(Camera(), drops, clipMaker = SlowCut()), actions, computer = false, clock = clock) }
        waitForIdle()
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/trip.mp4"))
        waitForIdle()
        val toggles = isToggleable() and joined.rooms.map { hasText(it.name.value, substring = true) }.reduce { a, b -> a or b }
        onAllNodes(toggles).assertCountEquals(0)

        rooms.value = joined.copy(rooms = joined.rooms.take(2))
        waitForIdle()

        onAllNodes(toggles).assertCountEquals(2)
    }

    @Test
    fun aPhotoWaitingUnderTheCutScreenShowsTheCameraPopupOnlyOnceTheCutCloses() = runBare {
        val drops = Drops()
        home(Posting(Camera(), drops, clipMaker = SlowCut()))
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/trip.mp4"))
        waitForIdle()
        fillPosts(MAX_POSTS)
        drops.dropped.tryEmit(TakenMedia.Photo("/tmp/waiting.jpg"))
        waitForIdle()
        assertFalse(menuShown(), "the camera popup opened under the cut screen")

        onNodeWithContentDescription("Delete").performClick()
        waitForIdle()

        assertTrue(menuShown(), "nothing says that the dropped photo is waiting for a free post")
    }

    private fun posts(): Set<MediaId> {
        val model = agent.model.value
        val me = model.me?.account
        return model.media.items.values.flatten().filter { it.owner == me }.map { it.ref.id }.toSet()
    }

    private fun withoutFailedUpload() = runBlocking {
        agent.model.value.media.uploads.filter { it.status is UploadStatus.Failed }.forEach { agent.cancelUpload(it.id) }
    }

    private fun ComposeUiTest.home(platform: BarePlatform, requests: Flow<PostRequest> = emptyFlow()) {
        setContent { TestShell(state, platform, actions, computer = false, clock = clock, postRequests = requests) }
        waitForIdle()
    }

    private class SlowPost(private val sample: SampleAgent) : Agent by sample {
        val released = CompletableDeferred<Unit>()

        override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
            released.await()
            return sample.post(file, kind, rooms, ttl, notify)
        }
    }

    private fun fillPosts(upTo: Int) = runBlocking {
        val uploading = agent.model.value.media.uploads.count { it.status !is UploadStatus.Failed }
        val room = agent.model.value.rooms.first().id
        repeat(upTo - posts().size - uploading) { agent.post(LocalFile("/tmp/$it.jpg"), Kind.KIND_PHOTO, setOf(room), 1.days, notify = false) }
    }

    @Test
    fun aPhotoDroppedDuringTheSendThatTakesTheLastPostIsNotForgotten() = runBare {
        fillPosts(MAX_POSTS - 1)
        val slow = SlowPost(agent)
        val drops = Drops()
        setContent { TestShell(AppState(slow, "0.30.1", actions) {}, Posting(Camera(), drops), actions, computer = false, clock = clock) }
        waitForIdle()
        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()
        onNodeWithText("Gallery").performClick()
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithText("Send").performClick()
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }

        drops.dropped.tryEmit(TakenMedia.Photo("/tmp/second.jpg"))
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }
        assertFalse(menuShown(), "the media menu opened under the send step")

        slow.released.complete(Unit)
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }

        assertTrue(menuShown(), "nothing says that the dropped photo is waiting for a free post")
    }

    private val joined = agent.model.value.run { copy(config = config.copy(samples_gone = true, launch_shown = true)) }
    private val rooms = MutableStateFlow(joined.copy(rooms = emptyList(), cards = emptyMap()))

    private fun roomless(): AppState {
        val later = object : Agent by agent {
            override val model = rooms
        }
        return AppState(later, "0.30.1", actions) {}
    }

    @Test
    fun theSamePhotoSharedAgainWhileItWaitsBringsThePersonHomeAgain() = runBare {
        val drops = Drops()
        setContent { TestShell(roomless(), Posting(Camera(), drops), actions, computer = false, clock = clock) }
        waitForIdle()
        drops.dropped.tryEmit(TakenMedia.Photo("/tmp/shared.jpg"))
        waitForIdle()
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithContentDescription("Settings").assertDoesNotExist()

        drops.dropped.tryEmit(TakenMedia.Photo("/tmp/shared.jpg"))
        waitForIdle()

        onNodeWithContentDescription("Settings").assertExists()
    }

    @Test
    fun aRefusedDropIsSaidAndLeavesTheWaitingPhoto() = runBare {
        val drops = Drops()
        setContent { TestShell(roomless(), Posting(Camera(), drops), actions, computer = false, clock = clock) }
        waitForIdle()
        drops.dropped.tryEmit(TakenMedia.Photo("/tmp/shared.jpg"))
        waitForIdle()

        mainClock.autoAdvance = false
        drops.dropped.tryEmit(TakenMedia.Rejected(Res.string.media_pick_failed))
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }
        onAllNodes(hasText("Could not open photos") and hasAnyAncestor(hasTestTag(NOTICE_TAG)), useUnmergedTree = true).assertCountEquals(1)

        rooms.value = joined
        mainClock.autoAdvance = true
        waitForIdle()

        onNodeWithText("Send").assertExists()
    }

    @Test
    fun openingAnOwnPostKeepsThePostsOfTheRoomCardsAheadInTheFetchQueue() = runBare {
        withoutFailedUpload()
        val asked = mutableListOf<Set<MediaId>>()
        val watched = object : Agent by agent {
            override fun mediaOnScreen(ids: Set<MediaId>) {
                asked += ids
                agent.mediaOnScreen(ids)
            }
        }
        setContent { TestShell(AppState(watched, "0.30.1", actions) {}, Posting(Camera()), actions, computer = false, clock = clock) }
        waitForIdle()
        val onCards = asked.last()
        assertTrue(onCards.any { it !in posts() })

        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()
        onAllNodesWithTag(POST_THUMB_TAG).onLast().performClick()
        waitForIdle()

        assertTrue(asked.last().containsAll(onCards), "the viewer of an own post dropped ${onCards - asked.last()} from the fetch queue")
    }

    @Test
    fun aPlatformWithoutCaptureHasNoWayToPost() = runBare {
        home(BarePlatform())

        onNodeWithContentDescription("Photos and clips").assertDoesNotExist()
    }

    @Test
    fun theButtonOpensTheMenuAndASourcePreparesAPhotoForTheCurrentRoom() = runBare {
        home(Posting(Camera()))
        val before = posts()

        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()
        onNodeWithTag(POST_STRIP_TAG, useUnmergedTree = true).assertExists()
        onNodeWithText("To").assertDoesNotExist()

        onNodeWithText("Gallery").performClick()
        waitForIdle()

        assertEquals(before, posts())
        onNodeWithText("Send").performClick()
        waitForIdle()

        val added = posts() - before
        assertEquals(1, added.size)
        val rooms = agent.model.value.media.items.filterValues { items -> items.any { it.ref.id in added } }.keys
        assertEquals(setOf(agent.model.value.rooms.first().id), rooms)
    }

    @Test
    fun desktopFilePickOffersVideos() = runBare {
        val files = object : PhotoSources {
            override val sources = listOf(PhotoSource.FILE)
            var picks = 0

            override suspend fun pick(source: PhotoSource): String? {
                picks++
                return null
            }
        }
        var mediaPicks = 0
        val picker = object : MediaPicker {
            override val takesDrops = false
            override val taken: Flow<TakenMedia> = emptyFlow()
            override val recovered: Flow<TakenMedia> = emptyFlow()

            override suspend fun pick(): TakenMedia? {
                mediaPicks++
                return TakenMedia.Photo("/tmp/file.jpg")
            }
        }
        val maker = object : ClipMaker {
            override suspend fun open(file: String): VideoFile? = null

            override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()

            override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T = use(video.file)
        }
        home(Posting(files, picker, clipMaker = maker))
        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()

        onNodeWithText("Choose a file").performClick()
        waitForIdle()

        assertEquals(1, mediaPicks)
        assertEquals(0, files.picks)
        onNodeWithText("Send").assertExists()
    }

    @Test
    fun aFilePickWithoutAClipMakerStaysInThePhotoChooser() = runBare {
        val files = object : PhotoSources {
            override val sources = listOf(PhotoSource.FILE)
            var picks = 0

            override suspend fun pick(source: PhotoSource): String? {
                picks++
                return null
            }
        }
        home(Posting(files, Drops()))
        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()

        onNodeWithText("Choose a file").performClick()
        waitForIdle()

        assertEquals(1, files.picks)
    }

    @Test
    fun theMenuIsGoneWhileThePickedPhotoIsCopiedSoTheSendSheetFollowsThePickerDirectly() = runBare {
        val copied = CompletableDeferred<String>()
        val slow = object : PhotoSources {
            override val sources = listOf(PhotoSource.GALLERY)

            override suspend fun pick(source: PhotoSource): String = copied.await()
        }
        home(Posting(slow))
        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()

        onNodeWithText("Gallery").performClick()
        waitForIdle()

        assertTrue(onAllNodesWithTag(MEDIA_MENU_TAG, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
        copied.complete("/tmp/gallery.jpg")
        mainClock.advanceTimeByFrame()
        waitForIdle()
        onNodeWithText("Send").assertExists()
        assertTrue(onAllNodesWithTag(MEDIA_MENU_TAG, useUnmergedTree = true).fetchSemanticsNodes().isEmpty())
    }

    private class Chooser : MediaPicker {
        val chosen = CompletableDeferred<TakenMedia?>()
        override val takesDrops = false
        override val taken: Flow<TakenMedia> = emptyFlow()
        override val recovered: Flow<TakenMedia> = emptyFlow()

        override suspend fun pick(): TakenMedia? = chosen.await()
    }

    private class NoVideos : ClipMaker {
        override suspend fun open(file: String): VideoFile? = null

        override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()

        override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T = use(video.file)
    }

    private fun ComposeUiTest.openGallery(chooser: Chooser) {
        home(Posting(Camera(), chooser, clipMaker = NoVideos()))
        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()
        onNodeWithText("Gallery").performClick()
        waitForIdle()
    }

    @Test
    fun theRoomDoesNotShowBetweenThePickerClosingAndTheSendStep() = runBare {
        val chooser = Chooser()
        openGallery(chooser)

        onNodeWithText("Send").assertExists()
        chooser.chosen.complete(TakenMedia.Photo("/tmp/gallery.jpg"))
        waitForIdle()
        onNodeWithText("Send").assertExists()
    }

    @Test
    fun aCancelledPickTakesTheWaitingSendStepDown() = runBare {
        val chooser = Chooser()
        openGallery(chooser)

        chooser.chosen.complete(null)
        waitForIdle()

        onNodeWithText("Send").assertDoesNotExist()
    }

    @Test
    fun aDroppedPhotoOpensTheSendSheetWithoutPosting() = runBare {
        val drops = Drops()
        home(Posting(Camera(), drops))
        val before = posts()

        drops.dropped.tryEmit(TakenMedia.Photo("/tmp/dropped.jpg"))
        waitForIdle()

        assertEquals(before, posts())
        onNodeWithText("Send").assertExists()
    }

    private fun ComposeUiTest.opensTheSendStepAfter(leave: ComposeUiTest.() -> Unit, editCards: Flow<Unit> = emptyFlow()) {
        val drops = Drops()
        setContent { TestShell(state, Posting(Camera(), drops), actions, computer = false, clock = clock, editCards = editCards) }
        waitForIdle()
        leave()
        waitForIdle()
        onNodeWithContentDescription("Photos and clips").assertDoesNotExist()
        val before = posts()

        drops.dropped.tryEmit(TakenMedia.Photo("/tmp/dropped.jpg"))
        waitForIdle()

        onNodeWithText("Send").performClick()
        waitForIdle()
        assertEquals(1, (posts() - before).size)
    }

    @Test
    fun aPhotoDroppedOverSettingsIsNotLeftUnseen() = runBare {
        opensTheSendStepAfter({ onNodeWithContentDescription("Settings").performClick() })
    }

    @Test
    fun aPhotoDroppedOverTheCardEditorIsNotLeftUnseen() = runBare {
        val edits = Channel<Unit>(Channel.UNLIMITED)
        opensTheSendStepAfter({ edits.trySend(Unit) }, edits.receiveAsFlow())
    }

    @Test
    fun aPhotoDroppedOverARoomPageIsNotLeftUnseen() = runBare {
        opensTheSendStepAfter({
            onNodeWithTag("room_title").performClick()
            waitForIdle()
            onNodeWithText("Members").performClick()
        })
    }

    @Test
    fun aPhotoDroppedAfterSwitchingRoomsGoesToTheRoomOnScreen() = runBare {
        val drops = Drops()
        val opens = MutableSharedFlow<RoomId>(extraBufferCapacity = 1)
        setContent { TestShell(state, Posting(Camera(), drops), actions, computer = false, clock = clock, roomOpens = opens) }
        waitForIdle()
        val other = agent.model.value.rooms[1].id
        val before = posts()

        opens.tryEmit(other)
        waitForIdle()
        drops.dropped.tryEmit(TakenMedia.Photo("/tmp/dropped.jpg"))
        waitForIdle()
        onNodeWithText("Send").performClick()
        waitForIdle()

        val added = (posts() - before).single()
        val rooms = agent.model.value.media.items.filterValues { items -> items.any { it.ref.id == added } }.keys
        assertEquals(setOf(other), rooms)
    }

    private fun Drops.together(vararg names: String) = names.forEach { dropped.tryEmit(TakenMedia.Photo("/tmp/$it.jpg", inLine = true)) }

    @Test
    fun photosWaitingBehindTheOpenOneFollowToTheRoomOnScreen() = runBare {
        val drops = Drops()
        val opens = MutableSharedFlow<RoomId>(extraBufferCapacity = 1)
        setContent { TestShell(state, Posting(Camera(), drops), actions, computer = false, clock = clock, roomOpens = opens) }
        waitForIdle()
        drops.together("first", "second")
        waitForIdle()
        assertTrue(state.posting != null, "the second photo did not wait")

        opens.tryEmit(agent.model.value.rooms[1].id)
        waitForIdle()

        onNodeWithText("Send").assertExists()
        assertNull(state.posting, "the waiting photo did not open in the other room")
    }

    @Test
    fun aRefusedFileInTheMiddleOfADropIsSaidAndTheRestStillOpen() = runBare {
        val drops = Drops()
        home(Posting(Camera(), drops))
        mainClock.autoAdvance = false
        drops.together("first")
        drops.dropped.tryEmit(TakenMedia.Rejected(Res.string.media_pick_failed))
        drops.together("last")
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }

        assertSaidOnceInANotice(runBlocking { getString(Res.string.media_pick_failed) })
        assertEquals("/tmp/last.jpg", ((state.posting as PostRequest.Share).media as TakenMedia.Photo).path)
    }

    @Test
    fun closingTheMenuAtThePostLimitGivesUpEveryWaitingPhoto() = runBare {
        fillPosts(MAX_POSTS)
        val drops = Drops()
        home(Posting(Camera(), drops))
        drops.together("first", "second")
        waitForIdle()
        assertTrue(menuShown())

        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()

        assertFalse(menuShown())
        assertNull(state.posting)
    }

    @Test
    fun closingTheMenuWithEveryRoomJoiningKeepsThePhotoWaitingBehindAVideo() = runBare {
        val sample = sampleModel(clock.now(), sampleConfig().copy(samples_gone = false, launch_shown = true))
        val joining = AppState(SampleAgent(clock, sample.copy(rooms = sample.rooms.map { it.copy(joining = true) })), "0.30.1", actions) {}
        val drops = Drops()
        val opened = CompletableDeferred<Unit>()
        val maker = object : ClipMaker by Unreadable() {
            override suspend fun open(file: String): VideoFile? = opened.await().let { null }
        }
        setContent { TestShell(joining, Posting(Camera(), drops, clipMaker = maker), actions, computer = false, clock = clock) }
        waitForIdle()
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/slow.mp4", inLine = true))
        drops.together("waiting")
        waitForIdle()

        repeat(2) {
            onNodeWithContentDescription("Photos and clips").performClick()
            waitForIdle()
        }
        assertFalse(menuShown())
        opened.complete(Unit)
        waitUntil { joining.posting == null }
        waitForIdle()

        onNodeWithText("Send").assertExists()
    }

    @Test
    fun aDropAtThePostLimitShowsTheMenuAgainAfterItWasLeftForTheConnection() = runBare {
        fillPosts(MAX_POSTS)
        val post = closing(PostState(agent, Sample.friends, clock, null))
        val line = PostLine()
        setContent {
            MaterialTheme {
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides rememberRunner(actions), LocalMinute provides rememberMinute(now), LocalTileMotion provides false) {
                    Box(Modifier.fillMaxSize()) {
                        PostLayer(post, remember { closing(OutboxState(agent)) }, null, Posting(Camera()), desktop = false, posts = line)
                    }
                }
            }
        }
        line.add(PostRequest.Share(TakenMedia.Photo("/tmp/first.jpg")))
        waitForIdle()
        assertTrue(post.ui.flow.post.menuOpen)
        runOnIdle { post.on(PostEvent.MenuClosed) }
        waitForIdle()

        line.add(PostRequest.Share(TakenMedia.Photo("/tmp/second.jpg")))
        waitForIdle()

        assertTrue(post.ui.flow.post.menuOpen, "the drop said nothing about the limit")
    }

    @Test
    fun aRefusedFileDroppedOverDevicesLeavesThePageAndIsSaidOverIt() = runBare {
        val drops = Drops()
        setContent { TestShell(state, Posting(Camera(), drops), actions, computer = true, clock = clock) }
        waitForIdle()
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText("Devices").performClick()
        waitForIdle()

        mainClock.autoAdvance = false
        drops.dropped.tryEmit(TakenMedia.Rejected(Res.string.media_pick_failed))
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }

        assertSaidOnceInANotice(runBlocking { getString(Res.string.media_pick_failed) })
        mainClock.autoAdvance = true
        waitForIdle()
        onNodeWithTag("route_Settings").assertExists()
    }

    private fun ComposeUiTest.videoOverAReportBeingTyped(maker: ClipMaker, back: TestBack): Drops {
        val drops = Drops()
        val reports = object : FeedbackChannel {
            override suspend fun send(report: FeedbackReport): String = error("not sent")
        }
        setContent {
            Heard(back)
            TestShell(state, Posting(Camera(), drops, clipMaker = maker, feedback = reports), actions, computer = true, clock = clock)
        }
        waitForIdle()
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText("About Fresence").performClick()
        waitForIdle()
        onNodeWithText("Report a problem").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("What happened? What were you doing?").performTextInput("Card stuck")
        waitForIdle()
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/trip.mp4"))
        waitForIdle()
        return drops
    }

    @Test
    fun aVideoRefusedOverACutWithADialogUnderItIsSaidOnTheCut() = runBare {
        val drops = videoOverAReportBeingTyped(Unreadable(), TestBack())

        mainClock.autoAdvance = false
        drops.dropped.tryEmit(TakenMedia.Video("/tmp/broken.mp4"))
        repeat(NOTICE_FRAMES) { mainClock.advanceTimeByFrame() }

        val text = "Could not open this video"
        assertSaidOnceInANotice(text)
        val cutSayingIt = isDialog() and hasAnyDescendant(hasContentDescription("Delete")) and hasAnyDescendant(hasText(text))
        onAllNodes(cutSayingIt, useUnmergedTree = true).assertCountEquals(1)
    }

    private fun ComposeUiTest.assertInADialog(description: String) {
        onNode(hasContentDescription(description) and hasAnyAncestor(isDialog())).assertExists()
    }

    @Test
    fun aVideoDroppedOverADialogOpensTheCutOnTopOfIt() = runBare {
        videoOverAReportBeingTyped(Unreadable(), TestBack())

        assertInADialog("Delete")
    }

    @Test
    fun escapeOnACutOverADialogClosesTheCutAndKeepsWhatWasTyped() = runBare {
        val back = TestBack()
        videoOverAReportBeingTyped(Unreadable(), back)
        assertInADialog("Delete")

        runOnIdle { back.back() }
        waitForIdle()

        onNodeWithContentDescription("Delete").assertDoesNotExist()
        onNodeWithText("Card stuck").assertExists()
    }

    private fun ComposeUiTest.photoSharedOverTheRoomList(back: TestBack) {
        val drops = Drops()
        setContent {
            Heard(back)
            TestShell(state, Posting(Camera(), drops), actions, computer = false, clock = clock)
        }
        waitForIdle()
        onNodeWithText("Friends").performClick()
        waitForIdle()
        onNodeWithText("New room").assertExists()
        drops.dropped.tryEmit(TakenMedia.Photo("/tmp/shared.jpg"))
        waitForIdle()
    }

    @Test
    fun aPhotoSharedOverTheOpenRoomListOfAPhoneOpensOnTopOfIt() = runBare {
        photoSharedOverTheRoomList(TestBack())

        onNode(hasText("Send") and hasAnyAncestor(isDialog())).assertExists()
    }

    @Test
    fun backOnAPhotoSharedOverTheOpenRoomListClosesThePhotoOnly() = runBare {
        val back = TestBack()
        photoSharedOverTheRoomList(back)
        onNode(hasText("Send") and hasAnyAncestor(isDialog())).assertExists()

        runOnIdle { back.back() }
        waitForIdle()

        onNodeWithText("Send").assertDoesNotExist()
        onNodeWithText("New room").assertExists()
    }

    @Test
    fun aPhotoOfTheWidgetTakenOverTheOpenRoomListOpensOnTopOfIt() = runBare {
        val requests = Channel<PostRequest>(Channel.UNLIMITED)
        home(Posting(Camera()), requests.receiveAsFlow())
        onNodeWithText("Friends").performClick()
        waitForIdle()
        onNodeWithText("New room").assertExists()

        requests.trySend(PostRequest.TakePhoto)
        waitForIdle()

        onNode(hasText("Send") and hasAnyAncestor(isDialog())).assertExists()
    }

    @Test
    fun aSecondPhotoSharedOnTheBareHomeOfAPhoneStaysInItsWindow() = runBare {
        val drops = Drops()
        home(Posting(Camera(), drops))
        drops.dropped.tryEmit(TakenMedia.Photo("/tmp/shared.jpg"))
        waitForIdle()
        onNodeWithText("Send").assertExists()

        drops.dropped.tryEmit(TakenMedia.Photo("/tmp/another.jpg"))
        waitForIdle()

        onNodeWithText("Send").assertExists()
        onNode(isDialog()).assertDoesNotExist()
    }

    @Test
    fun aPhotoSharedOverTheBareHomeOfAPhoneStaysInItsWindow() = runBare {
        val drops = Drops()
        home(Posting(Camera(), drops))
        drops.dropped.tryEmit(TakenMedia.Photo("/tmp/shared.jpg"))
        waitForIdle()

        onNodeWithText("Send").assertExists()
        onNode(isDialog()).assertDoesNotExist()
    }

    private fun ComposeUiTest.homeAfterARoomSwitch(platform: BarePlatform, back: TestBack? = null) {
        val opens = MutableSharedFlow<RoomId>(extraBufferCapacity = 1)
        setContent {
            if (back != null) Heard(back)
            TestShell(state, platform, actions, computer = false, clock = clock, roomOpens = opens)
        }
        waitForIdle()
        val other = agent.model.value.rooms[1]
        opens.tryEmit(other.id)
        waitForIdle()
        onNodeWithTag("room_title").assertTextEquals(other.name.value)
    }

    private fun ComposeUiTest.menuShown() = onAllNodesWithTag(MEDIA_MENU_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun theCameraButtonStillOpensTheCameraAfterARoomSwitch() = runBare {
        homeAfterARoomSwitch(Posting(Camera(), clipRecorder = IdleClipRecorder))

        onNodeWithContentDescription("Camera").performClick()
        waitForIdle()

        onNodeWithText("Video").assertExists()
        assertFalse(menuShown())
    }

    @Test
    fun backStillClosesTheMenuAfterARoomSwitch() = runBare {
        val back = TestBack()
        homeAfterARoomSwitch(Posting(Camera()), back)
        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()
        assertTrue(menuShown())

        runOnIdle { back.back() }
        waitForIdle()

        assertFalse(menuShown())
    }

    @Test
    fun aSharedPhotoReturnsFromSettingsAndWaitsForSendWithoutOpeningAPicker() = runBare {
        val camera = Camera()
        val requests = Channel<PostRequest>(Channel.UNLIMITED)
        home(Posting(camera), requests.receiveAsFlow())
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        val before = posts()

        requests.trySend(PostRequest.Share(TakenMedia.Photo("/tmp/shared.jpg")))
        waitForIdle()

        assertEquals(before, posts())
        onNodeWithText("Send").performClick()
        waitForIdle()
        val added = (posts() - before).single()
        val rooms = agent.model.value.media.items.filterValues { items -> items.any { it.ref.id == added } }.keys
        assertEquals(setOf(agent.model.value.rooms.first().id), rooms)
        assertTrue(camera.picks.isEmpty())
        assertNull(state.posting)
        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()
        assertEquals(setOf(added), posts() - before)
    }

    @Test
    fun aPhotoSharedBeforeThereIsARoomOpensOnceOneExists() = runBare {
        val joined = agent.model.value.run { copy(config = config.copy(samples_gone = true, launch_shown = true)) }
        val rooms = MutableStateFlow(joined.copy(rooms = emptyList(), cards = emptyMap()))
        val later = object : Agent by agent {
            override val model = rooms
        }
        val requests = Channel<PostRequest>(Channel.UNLIMITED)
        val shared = AppState(later, "0.30.1", actions) {}
        setContent { TestShell(shared, Posting(Camera()), actions, computer = false, clock = clock, postRequests = requests.receiveAsFlow()) }
        waitForIdle()
        requests.trySend(PostRequest.Share(TakenMedia.Photo("/tmp/shared.jpg")))
        waitForIdle()
        onNodeWithText("Send").assertDoesNotExist()

        rooms.value = joined
        waitForIdle()

        onNodeWithText("Send").assertExists()
    }

    @Test
    fun aPhotoShortcutReceivedBeforeHomeOpensTheCameraOnce() = runBare {
        val camera = Camera()
        val requests = Channel<PostRequest>(Channel.UNLIMITED)
        requests.trySend(PostRequest.TakePhoto)
        val before = posts()

        home(Posting(camera), requests.receiveAsFlow())

        assertEquals(listOf(PhotoSource.CAMERA), camera.picks)
        assertEquals(before, posts())
        onNodeWithText("Send").performClick()
        waitForIdle()
        assertEquals(1, (posts() - before).size)
        assertNull(state.posting)
        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()
        assertEquals(listOf(PhotoSource.CAMERA), camera.picks)
    }

    @Test
    fun aClipShortcutRequestsPermissionThroughTheRecorder() = runBare {
        var requests = 0
        val session = FakeClipSession()
        val recorder = object : ClipRecorder {
            override val permitted = false

            @Composable
            override fun rememberSession(): ClipSession = session

            override suspend fun requestPermissions(): Boolean {
                requests++
                return false
            }
        }
        state.preparePost(PostRequest.RecordClip)

        mainClock.autoAdvance = false
        home(Posting(Camera(), clipRecorder = recorder))
        mainClock.advanceTimeBy(500)
        waitForIdle()

        assertEquals(1, requests)
        assertEquals(0, session.started)
        assertNull(state.posting)
        onNodeWithText("Needs camera and mic").assertExists()
    }

    @Test
    fun aSendNotifiesFriendsWithNothingToSwitch() = runBare {
        home(Posting(Camera()))
        val before = posts()
        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()
        onNodeWithText("Gallery").performClick()
        waitForIdle()
        assertEquals(before, posts())
        onNodeWithContentDescription("Notify").assertDoesNotExist()
        onNodeWithText("Send").performClick()
        waitForIdle()

        val added = (posts() - before).single()
        val copies = agent.model.value.media.items.values.flatten().filter { it.ref.id == added }
        assertTrue(copies.isNotEmpty() && copies.all { it.notifyAt != null })
        onNodeWithText("Send").assertDoesNotExist()
        onNodeWithText("Visible until", substring = true).assertDoesNotExist()
        onNodeWithText("Notify friends").assertDoesNotExist()
    }

    @Test
    fun theSentPillGivesWayToTheMenuReopenedOverIt() = runBare {
        home(Posting(Camera()))
        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()
        onNodeWithText("Gallery").performClick()
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithText("Send").performClick()
        repeat(50) { if (onAllNodesWithTag(ARRIVAL_PILL_TAG).fetchSemanticsNodes().isEmpty()) mainClock.advanceTimeBy(100) }
        onNodeWithTag(ARRIVAL_PILL_TAG).assertExists()

        onNodeWithContentDescription("Photos and clips").performClick()
        mainClock.advanceTimeBy(400)

        onNodeWithTag(ARRIVAL_PILL_TAG).assertDoesNotExist()
    }

    @Test
    fun aPostInTheOnlyRoomIsFollowedByNoSentPill() = runBare {
        assertFalse(sentPillShownAfterASend(rooms = 1))
    }

    @Test
    fun aPostWithTwoRoomsToChooseFromIsFollowedByTheSentPill() = runBare {
        assertTrue(sentPillShownAfterASend(rooms = 2))
    }

    private fun ComposeUiTest.sentPillShownAfterASend(rooms: Int): Boolean {
        val model = sampleModel(clock.now()).let { it.copy(rooms = it.rooms.take(rooms)) }
        val sample = SampleAgent(clock, model)
        fun sent() = sample.model.value.media.items.values.flatten().filter { it.owner == model.me?.account }.map { it.ref.id }.toSet()
        setContent { TestShell(AppState(sample, "0.30.1", actions) {}, Posting(Camera()), actions, computer = false, clock = clock) }
        waitForIdle()
        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()
        onNodeWithText("Gallery").performClick()
        waitForIdle()
        val before = sent()

        mainClock.autoAdvance = false
        onNodeWithText("Send").performClick()
        var shown = false
        repeat(50) {
            mainClock.advanceTimeBy(100)
            shown = shown || onAllNodesWithTag(ARRIVAL_PILL_TAG).fetchSemanticsNodes().isNotEmpty()
        }

        assertEquals(1, (sent() - before).size)
        return shown
    }

    @Test
    fun aTapThatWobblesAPixelStillOpensTheOwnPost() = runBare {
        withoutFailedUpload()
        home(Posting(Camera()))

        onNodeWithContentDescription("Photos and clips").performClick()
        waitForIdle()
        onAllNodesWithTag(POST_THUMB_TAG).onLast().performTouchInput {
            down(center)
            moveBy(Offset(2f, 1f))
            up()
        }
        waitForIdle()

        onNodeWithTag(VIEWER_CLOSE).assertExists()
    }
}
