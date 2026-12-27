package app.fresence.ui.media

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipeLeft
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_DELETE
import app.fresence.card.motion.LocalTileMotion
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.media.FakeClipEngine
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.ModelSource
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import app.fresence.model.UploadView
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.ColdCache
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.model.RoomChoice
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.room.FabRingSize
import app.fresence.ui.room.FabRingStroke
import app.fresence.ui.room.MEDIA_MENU_TAG
import app.fresence.ui.room.NoMotion
import app.fresence.ui.room.RoomToggles
import app.fresence.ui.settings.solidPhoto
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NOTICE_TAG
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.Runner
import app.fresence.uikit.captureToImage
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.StateLayerIndication
import app.fresence.uikit.traceFrames
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okio.ByteString.Companion.encodeUtf8
import okio.buffer
import java.io.File
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import java.awt.Color as AwtColor

private const val FRAME_MS = 16L
private const val WINDOW_WIDTH = 400
private const val WINDOW_HEIGHT = 800
private const val SLACK_PX = 0.5f
private const val ABOVE_FAB_PX = 4
private const val THUMB_EDGE_PX = 10f
private const val SETTLED_MS = 500L
private const val LEAVE_MIN_MS = 400L
private const val STILL_WHILE_FADING_MS = 80L
private const val WAIT_MS = 6_000L
private const val FAB_LABEL = "Photos and clips"
private const val WINDOW_CLIP = "/tmp/own-window.mp4"
private const val FACE_CLIP = "/tmp/own-face.mp4"
private const val STRAY_BLEND_PX = 100
private const val LATE_CLIP_FRAMES = 62
private const val THUMB_PIXELS = 50
private const val DARK_ROOM = 0.02f
private const val SHORT_WINDOW_HEIGHT = 500
private const val SETTLE_FRAMES = (SETTLED_MS * 2 / FRAME_MS).toInt()
private const val PULL_STEP_PX = 12f
private const val PULL_FRAMES = 20
private const val SHORT_PULL_FRAMES = 6
private const val PAUSE_MOVES = 3
private const val PAUSE_MOVE_MS = 100L
private const val SCRIM_TAP_PX = 10f
private const val POSTS_LABEL = "Your posts"
private const val OPEN_FULL_LABEL = "Open full size"
private const val DELETE_CLIP_LABEL = "Delete clip"
private const val SEND_LABEL = "Send"
private const val RING_TAG = "ring"
private const val RING_TOLERANCE = 0.05f
private const val MARK_REACH_PX = 8f
private const val ROW_TEXT = "h left"
private const val PLAIN_COLORS = 8
private const val THUMB_SNAP_INK = 0.02f
private const val MIN_LANDING_FRAMES = 10
private const val ROW_HOVER_OFFSET_PX = 40f
private const val OPENING_FRAMES = 6
private const val BADGE_LAG_FRAMES = 6

private enum class PostSource { CARDS, MEDIA_ITEMS }

private data class Missing(val post: MediaId, val from: PostSource) {
    fun outOf(model: AppModel): AppModel = when (from) {
        PostSource.MEDIA_ITEMS -> model.copy(media = model.media.copy(items = model.media.items.mapValues { (_, items) -> items.filter { it.ref.id != post } }))
        PostSource.CARDS -> model.copy(
            cards = model.cards.mapValues { (_, members) ->
                members.mapValues { (_, card) ->
                    card.copy(elements = card.elements.mapValues { (_, elements) -> elements.filterValues { it.clip?.media_id != post.bytes } })
                }
            },
        )
    }
}

private data class LateOwnClip(
    val source: PostSource? = null,
    val tappedIsLate: Boolean = false,
    val otherIsNewer: Boolean = false,
    val joinsAt: Int = 0,
    val fileAt: Int? = null,
    val leavesAt: Int? = null,
)

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class PostMotionTest : MainClockTest() {
    private val actions = CoroutineScope(Dispatchers.Unconfined)
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private var holdsFiles = false
    private val missing = MutableStateFlow<Missing?>(null)
    private val partial = combine(sample.model, missing) { model, gap -> gap?.outOf(model) ?: model }
        .stateIn(actions, SharingStarted.Eagerly, sample.model.value)
    private val agent = object : Agent by sample {
        override val model = partial

        override fun mediaOnScreen(ids: Set<MediaId>) {
            if (!holdsFiles) sample.mediaOnScreen(ids)
        }
    }
    private var fab = Rect(180f, 700f, 236f, 756f)
    private val engine = FakeClipEngine()

    private var closing by mutableStateOf(false)
    private var closed = 0

    private fun ComposeUiTest.sendStep() {
        mainClock.autoAdvance = false
        val post = closing(PostState(agent, Sample.friends, clock, null))
        post.prepare(LocalFile("/tmp/send-motion.jpg"), Kind.KIND_PHOTO)
        setContent {
            WithRunner {
                Box(Modifier.size(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)) {
                    val ui = post.ui
                    val media = ui.pending
                    val shown = if (closing && media != null) ui.copy(flow = ui.flow.copy(send = SendPhase.Closing(ui, media))) else ui
                    SendStep(post, shown, fab, 16.dp, onClose = { closed++ })
                }
            }
        }
    }

    private fun ComposeUiTest.preview() = onNodeWithTag(SEND_PREVIEW_TAG).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.frames(count: Int, each: () -> Unit = {}) = repeat(count) {
        mainClock.advanceTimeBy(FRAME_MS)
        each()
    }

    @Test
    fun aPhotoArrivingInTheWaitingPreviewFadesInInsteadOfCuttingIn() = runEagerOnMainClock {
        val cold = ColdCache()
        cold.install()
        try {
            val photo = File.createTempFile("send-preview", ".png").apply { deleteOnExit() }
            photo.writeBytes(solidPhoto(AwtColor.RED))
            mainClock.autoAdvance = false
            val post = closing(PostState(agent, Sample.friends, clock, null))
            post.expect(Kind.KIND_PHOTO)
            setContent {
                WithRunner {
                    Box(Modifier.size(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)) {
                        val ui by post.uiState.collectAsState()
                        SendStep(post, ui, fab, 16.dp)
                    }
                }
            }
            frames((SETTLED_MS / FRAME_MS).toInt()) { cold.frames.value += 1 }
            runOnIdle { post.prepare(LocalFile(photo.path), Kind.KIND_PHOTO) }
            val shots = mutableListOf<PixelMap>()
            frames((SETTLED_MS * 2 / FRAME_MS).toInt()) {
                cold.frames.value += 1
                shots += onRoot().captureToImage().toPixelMap()
            }
            val center = preview().center
            val greens = shots.map { it[center.x.toInt(), center.y.toInt()].green }

            val change = greens.first() - greens.last()
            assertTrue(change > 0.5f, "the photo never showed in the preview: $greens")
            val step = greens.zipWithNext { a, b -> a - b }.max()
            assertTrue(step < change / 3f, "the photo cut into the preview in one frame: $greens")
        } finally {
            cold.release()
        }
    }

    @Test
    fun theSendPreviewReachesFullSizeWithoutGrowingPastIt() = runEagerOnMainClock {
        sendStep()
        mainClock.advanceTimeByFrame()
        val widths = mutableListOf(preview().width)
        frames((SETTLED_MS / FRAME_MS).toInt()) { widths += preview().width }
        val rest = widths.last()
        frames(30)
        val full = preview().width

        assertTrue(widths.first() < full - 1f, "starts smaller than it ends: ${widths.first()} of $full")
        assertTrue(widths.max() <= full + SLACK_PX, "grew past full size: ${widths.max()} of $full")
        assertTrue(rest >= full - SLACK_PX, "not at full size within $SETTLED_MS ms: $rest of $full")
        assertEquals(widths.sorted(), widths, "the preview only grows while it opens")
    }

    @Test
    fun aNoticeDuringTheSendStepDoesNotCoverTheRoomToggles() = runEagerOnMainClock {
        val post = closing(PostState(agent, Sample.friends, clock, null))
        post.prepare(LocalFile("/tmp/send-motion.jpg"), Kind.KIND_PHOTO)
        lateinit var runner: Runner
        mainClock.autoAdvance = false
        setContent {
            runner = rememberRunner(rememberCoroutineScope())
            CompositionLocalProvider(LocalRunner provides runner) {
                Box(Modifier.size(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)) {
                    SendStep(post, post.ui, fab, 16.dp)
                    NoticeHost(runner.notices)
                }
            }
        }
        mainClock.advanceTimeBy(SETTLED_MS)
        val restingTop = preview().top
        runner.tell("Upload failed")
        mainClock.advanceTimeBy(SETTLED_MS)
        val notice = onNodeWithTag(NOTICE_TAG).fetchSemanticsNode().boundsInRoot
        val toggles = onNodeWithText("Friends").fetchSemanticsNode().boundsInRoot
        assertTrue(notice.bottom <= toggles.top, "notice $notice covers the room toggles $toggles")
        assertTrue(notice.bottom <= sendButton().top, "notice $notice covers Send ${sendButton()}")
        assertTrue(notice.bottom <= preview().top, "notice $notice covers the preview ${preview()}")
        assertTrue(preview().top >= restingTop, "the preview moved up from $restingTop to ${preview().top}")
    }

    @Test
    fun aSendStepClosedMidOpenFliesOnFromItsPoseAndClosesOnce() = runEagerOnMainClock {
        sendStep()
        frames(6)
        val before = preview()
        closing = true
        val steps = mutableListOf<Float>()
        var last = before
        repeat(100) {
            mainClock.advanceTimeBy(FRAME_MS)
            val now = preview()
            steps += maxOf(abs(now.center.x - last.center.x), abs(now.center.y - last.center.y), abs(now.width - last.width))
            last = now
        }

        assertEquals(1, closed)
        assertTrue(steps.max() < before.width / 4, "a frame jumped by ${steps.max()}")
        assertTrue(last.width < before.width / 2, "did not shrink towards the button: ${last.width} of ${before.width}")
    }

    @Test
    fun theFlyingPhotoLandsInTheButtonsSquareCropSoThePictureDoesNotJumpOnHandoff() = runEagerOnMainClock {
        sendStep()
        frames((SETTLED_MS / FRAME_MS).toInt())
        val open = preview()
        closing = true
        var landed = open
        repeat((SETTLED_MS / FRAME_MS).toInt() + 20) {
            mainClock.advanceTimeBy(FRAME_MS)
            if (closed == 0) landed = preview()
        }

        assertEquals(1, closed)
        assertTrue(open.height > open.width + 1f, "the open preview is not taller than wide: $open")
        assertEquals(landed.width, landed.height, SLACK_PX, "the landing picture is not the button's square crop: $landed")
    }

    private fun ComposeUiTest.sendButton() = onNodeWithText(SEND_LABEL).fetchSemanticsNode().boundsInRoot

    @Test
    fun theSendButtonRidesToTheClipButtonWhileThePreviewFliesAndNeverGoesGrey() = runEagerOnMainClock {
        sendStep()
        frames((SETTLED_MS / FRAME_MS).toInt())
        val before = sendButton()
        closing = true
        val distances = mutableListOf<Float>()
        repeat((SETTLED_MS / FRAME_MS).toInt() + 20) {
            mainClock.advanceTimeBy(FRAME_MS)
            if (closed == 0) {
                onNodeWithText(SEND_LABEL).assertIsEnabled()
                distances += (sendButton().center - fab.center).getDistance()
            }
        }

        assertEquals(1, closed)
        assertTrue(distances.first() > (before.center - fab.center).getDistance() * 0.5f, "did not start from the button: ${distances.first()}")
        assertTrue(distances.last() < 8f, "did not reach the clip button: ${distances.last()} px away")
        assertEquals(distances.sortedDescending(), distances, "the button only moves towards the clip button")
    }

    @Test
    fun theSendButtonCollapsesIntoARoundClipButtonInsteadOfAnOvalTallerThanIt() = runEagerOnMainClock {
        fab = Rect(180f, 700f, 224f, 744f)
        sendStep()
        frames((SETTLED_MS / FRAME_MS).toInt())
        assertTrue(sendButton().height > fab.height + 2 * ABOVE_FAB_PX, "the send button is not taller than the clip button: ${sendButton()}")
        closing = true
        var above = Color.Unspecified
        var beside = Color.Unspecified
        repeat((SETTLED_MS / FRAME_MS).toInt() + 20) {
            mainClock.advanceTimeBy(FRAME_MS)
            if (closed == 0) {
                val pixels = onRoot().captureToImage().toPixelMap()
                above = pixels[fab.center.x.toInt(), (fab.center.y - fab.height / 2 - ABOVE_FAB_PX).toInt()]
                beside = pixels[fab.center.x.toInt() + 100, (fab.center.y - fab.height / 2 - ABOVE_FAB_PX).toInt()]
            }
        }
        assertEquals(1, closed)
        assertEquals(beside, above, "the landing pill still covers the pixels above the round clip button")
    }

    @Test
    fun atScaleZeroTheSendPreviewIsFullAtOnceAndTheCloseIsOneFrameLong() = runEagerOnMainClock(effectContext = NoMotion) {
        sendStep()
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        val open = preview().width
        frames(1)
        assertEquals(open, preview().width)
        assertEquals(0, closed)

        closing = true
        frames(3)
        assertEquals(1, closed)
    }

    private var stage by mutableStateOf(ArrivalStage.LANDED)
    private var menuOpen by mutableStateOf(false)
    private var finished = 0

    private fun ComposeUiTest.arrival() {
        val sent = MediaEvent.Sent(PendingMedia(LocalFile("/tmp/arrival.jpg"), Kind.KIND_PHOTO), emptyList(), false, UploadId("none"))
        setContent {
            Box(Modifier.size(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)) {
                PostArrival(sent, fab, stage, menuOpen, { stage = it }) { finished++ }
            }
        }
    }

    @Test
    fun theArrivalRingSweepsFromWhereTheUploadWasToFullInsteadOfSnapping() = runEagerOnMainClock {
        mainClock.autoAdvance = false
        var primary = Color.Unspecified
        val sent = MediaEvent.Sent(PendingMedia(LocalFile("/tmp/ring.jpg"), Kind.KIND_PHOTO), emptyList(), false, UploadId("none"))
        setContent {
            primary = MaterialTheme.colorScheme.primary
            Box(Modifier.size(80.dp).testTag(RING_TAG)) {
                ArrivalFab(sent, landed = true, leaving = false, Modifier.matchParentSize(), flown = true, uploaded = { 0.25f })
            }
        }
        fun ringPixels(): Int {
            val image = onNodeWithTag(RING_TAG).captureToImage().toPixelMap()
            var count = 0
            for (x in 0 until image.width) {
                for (y in 0 until image.height) {
                    val pixel = image[x, y]
                    if (abs(pixel.red - primary.red) + abs(pixel.green - primary.green) + abs(pixel.blue - primary.blue) < RING_TOLERANCE) count++
                }
            }
            return count
        }
        mainClock.advanceTimeByFrame()
        val counts = mutableListOf(ringPixels())
        frames((SETTLED_MS / FRAME_MS).toInt()) { counts += ringPixels() }

        assertEquals(counts.sorted(), counts, "the ring only grows: $counts")
        assertTrue(counts.first() < counts.last() * 0.6f, "the ring started full: ${counts.first()} of ${counts.last()}")
        assertTrue(counts.zipWithNext().maxOf { (a, b) -> b - a } < counts.last() * 0.4f, "the ring jumped to full: $counts")
    }

    @Test
    fun theSentPictureFadesIntoTheButtonOverSeveralFramesInsteadOfShrinkingToADot() = runEagerOnMainClock {
        mainClock.autoAdvance = false
        var leaving by mutableStateOf(false)
        val sent = MediaEvent.Sent(PendingMedia(LocalFile("/tmp/leave.jpg"), Kind.KIND_PHOTO), emptyList(), false, UploadId("none"))
        setContent {
            Box(Modifier.size(80.dp).testTag(RING_TAG)) {
                ArrivalFab(sent, landed = true, leaving = leaving, Modifier.matchParentSize(), flown = true)
            }
        }
        fun ink(): Float {
            val image = onNodeWithTag(RING_TAG).captureToImage().toPixelMap()
            var sum = 0f
            for (x in 0 until image.width) for (y in 0 until image.height) sum += image[x, y].alpha
            return sum
        }
        mainClock.advanceTimeBy(SETTLED_MS * 3)
        val full = ink()
        leaving = true
        val inks = mutableListOf<Float>()
        frames((SETTLED_MS * 2 / FRAME_MS).toInt()) { inks += ink() }

        val visibleFrames = inks.count { it > full * 0.05f }
        assertTrue(visibleFrames * FRAME_MS >= LEAVE_MIN_MS, "the picture was gone after $visibleFrames frames: $inks")
        val steps = (listOf(full) + inks).zipWithNext().map { (a, b) -> a - b }
        assertTrue(steps.max() < full * 0.15f, "the picture dropped ${steps.max() / full} of itself in one frame: $inks")
    }

    private fun ComposeUiTest.pillShown() = onAllNodesWithTag(ARRIVAL_PILL_TAG).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun theArrivalPillComesInStaysAndLeavesBeforeItFinishes() = runEagerOnMainClock {
        arrival()
        frames(10)
        assertTrue(pillShown())
        assertEquals(0, finished)

        waitUntil(timeoutMillis = WAIT_MS) { stage == ArrivalStage.LEAVING }
        assertEquals(0, finished, "finished in the frame the leave began")
        waitUntil(timeoutMillis = WAIT_MS) { finished == 1 }
        assertFalse(pillShown())
    }

    @Test
    fun theMenuOpeningMidArrivalHidesThePillAndClosingItBringsItBack() = runEagerOnMainClock {
        arrival()
        frames(10)
        assertTrue(pillShown())

        menuOpen = true
        frames((SETTLED_MS / FRAME_MS).toInt())
        assertFalse(pillShown())

        menuOpen = false
        frames(3)
        assertTrue(pillShown())
        assertEquals(0, finished)
    }

    @Test
    fun atScaleZeroTheArrivalShowsItsPillAtOnceAndFinishesAfterTheLeave() = runEagerOnMainClock(effectContext = NoMotion) {
        arrival()
        frames(2)
        assertTrue(pillShown())
        waitUntil(timeoutMillis = WAIT_MS) { stage == ArrivalStage.LEAVING }
        waitUntil(timeoutMillis = WAIT_MS) { finished == 1 }
        assertFalse(pillShown())
    }

    private var layerShown by mutableStateOf(true)
    private lateinit var layerPost: PostState

    private object CameraAndGallery : PhotoSources {
        override val sources = listOf(PhotoSource.CAMERA, PhotoSource.GALLERY)

        override suspend fun pick(source: PhotoSource): String? = null
    }

    private fun ComposeUiTest.menuOpen(screen: Boolean = false, sources: PhotoSources? = null, height: Int = WINDOW_HEIGHT, room: Color = Color.Transparent) {
        setContent {
            MaterialTheme {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                layerPost = remember { closing(PostState(agent, Sample.friends, clock, sources)) }
                val outbox = remember { closing(OutboxState(agent)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(
                    now,
                    *LocalCardAmbient providesWithMedia remember { CardAmbient(engine) },
                    LocalRunner provides runner,
                    LocalMinute provides rememberMinute(now),
                    LocalTileMotion provides false,
                    LocalIndication provides StateLayerIndication,
                ) {
                    if (screen) {
                        MediaScreenLayout(Modifier.size(WINDOW_WIDTH.dp, height.dp)) {
                            Box(Modifier.size(WINDOW_WIDTH.dp, height.dp).background(room)) {
                                if (layerShown) PostLayer(layerPost, outbox, null, BarePlatform(), desktop = false)
                            }
                        }
                    } else {
                        Box(Modifier.size(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)) {
                            if (layerShown) PostLayer(layerPost, outbox, null, BarePlatform(), desktop = false)
                        }
                    }
                }
            }
        }
        onNodeWithContentDescription(FAB_LABEL).performClick()
        waitForIdle()
        mainClock.autoAdvance = false
    }

    private fun ComposeUiTest.playing(count: Int, each: () -> Unit = {}) = frames(count) {
        engine.advance(FRAME_MS.milliseconds)
        waitForIdle()
        each()
    }

    private fun ComposeUiTest.pixelsOf(file: String): Int {
        val pixels = onRoot().captureToImage().toPixelMap()
        return (0 until pixels.width step 4).sumOf { x -> (0 until pixels.height step 4).count { y -> engine.shows(file, pixels[x, y]) } }
    }

    private fun ComposeUiTest.ownClipsInThePostsList(): List<MediaId> {
        menuOpen(screen = true)
        val posted = listOf(WINDOW_CLIP, FACE_CLIP).map { file ->
            val before = sample.model.value.media.items.values.flatten().mapTo(HashSet()) { it.ref.id }
            runBlocking { sample.post(LocalFile(file), Kind.KIND_CLIP, setOf(Sample.friends), 1.hours, false) }
            clock.advance(1.minutes)
            sample.model.value.media.items.values.flatten().map { it.ref.id }.single { it !in before }
        }
        runOnIdle { layerPost.openPosts() }
        playing((SETTLED_MS * 2 / FRAME_MS).toInt())
        return posted
    }

    private fun ComposeUiTest.assertViewerShowsOnly(tapped: String, other: String, open: () -> Unit) {
        val (tappedAtRest, otherAtRest) = pixelsOf(tapped) to pixelsOf(other)
        open()
        val opening = List((SETTLED_MS * 2 / FRAME_MS).toInt()) {
            var seen = 0 to 0
            playing(1) { seen = pixelsOf(tapped) to pixelsOf(other) }
            seen
        }
        runOnIdle { layerPost.closeViewer() }
        val report = "(tapped, other) pixels per frame: $opening, players: ${engine.starts.map { it.file }}, rows: ${layerPost.ui.posts.size}"
        assertTrue(opening.any { it.first > tappedAtRest + STRAY_BLEND_PX }, "the tapped clip never showed. $report")
        assertTrue(opening.all { it.second < otherAtRest + STRAY_BLEND_PX }, "the viewer showed the other clip. $report")
    }

    private fun ComposeUiTest.closeViewerByItsButton(each: () -> Unit = {}): List<Pair<Int, Int>> {
        onNodeWithTag(VIEWER_CLOSE).performClick()
        val closing = List(SETTLE_FRAMES) {
            var seen = 0 to 0
            playing(1) {
                seen = pixelsOf(WINDOW_CLIP) to pixelsOf(FACE_CLIP)
                each()
            }
            seen
        }
        assertTrue(onAllNodesWithTag(VIEWER_CLOSE).fetchSemanticsNodes().isEmpty(), "the viewer did not close")
        return closing
    }

    private fun postOwnClip(file: String, ttl: Duration = 1.hours): MediaId {
        val before = sample.model.value.media.items.values.flatten().mapTo(HashSet()) { it.ref.id }
        runBlocking { sample.post(LocalFile(file), Kind.KIND_CLIP, setOf(Sample.friends), ttl, false) }
        clock.advance(1.minutes)
        return sample.model.value.media.items.values.flatten().map { it.ref.id }.single { it !in before }
    }

    private fun assertOpensAndClosesOnTheTappedClip(late: LateOwnClip) = runEagerOnMainClock {
        holdsFiles = late.fileAt != null
        menuOpen(screen = true)
        val posted = (if (late.otherIsNewer) listOf(WINDOW_CLIP, FACE_CLIP) else listOf(FACE_CLIP, WINDOW_CLIP)).associateWith(::postOwnClip)
        val tapped = posted.getValue(WINDOW_CLIP)
        if (holdsFiles) layerPost.files.lend(posted.getValue(FACE_CLIP).bytes.hex(), FACE_CLIP)
        runOnIdle { layerPost.openPosts() }
        playing(LATE_CLIP_FRAMES)
        runOnIdle { layerPost.open(tapped) }
        playing(LATE_CLIP_FRAMES)
        fun step(frame: Int) {
            if (frame == late.joinsAt) missing.value = null
            if (frame == late.fileAt) layerPost.files.lend(tapped.bytes.hex(), WINDOW_CLIP)
            if (frame == late.leavesAt) missing.value = Missing(posted.getValue(FACE_CLIP), PostSource.MEDIA_ITEMS)
        }
        fun record(from: Int) = List(LATE_CLIP_FRAMES) { frame ->
            var seen = 0 to 0
            if (frame > 0) runOnIdle { step(from + frame) }
            playing(1) { seen = pixelsOf(WINDOW_CLIP) to pixelsOf(FACE_CLIP) }
            seen
        }
        runOnIdle { missing.value = late.source?.let { Missing(if (late.tappedIsLate) tapped else posted.getValue(FACE_CLIP), it) } }
        playing(2)
        runOnIdle {
            layerPost.view(tapped)
            step(0)
        }
        val opening = record(0)
        onNodeWithTag(VIEWER_CLOSE).performClick()
        val closing = record(LATE_CLIP_FRAMES)
        val report = "$late, (tapped, other) pixels, opening: $opening, closing: $closing"
        assertTrue(opening.last().first > STRAY_BLEND_PX, "the viewer did not end on the tapped clip. $report")
        assertTrue((opening + closing).all { it.second < STRAY_BLEND_PX }, "the viewer showed the other clip. $report")
        val shownFrom = opening.indexOfFirst { it.first > STRAY_BLEND_PX }
        assertTrue(opening.drop(shownFrom).all { it.first > 0 }, "the tapped clip went blank while opening. $report")
    }

    @Test
    fun anEarlierOwnClipJoiningMidFlightDoesNotReplaceTheTappedOne() = assertOpensAndClosesOnTheTappedClip(LateOwnClip(PostSource.CARDS, joinsAt = 6))

    @Test
    fun anEarlierOwnClipJoiningWhileTheViewerClosesDoesNotReplaceTheTappedOne() =
        assertOpensAndClosesOnTheTappedClip(LateOwnClip(PostSource.MEDIA_ITEMS, joinsAt = LATE_CLIP_FRAMES + 4))

    @Test
    fun anOwnClipWhoseFileArrivesMidFlightOpensOnItself() = assertOpensAndClosesOnTheTappedClip(LateOwnClip(fileAt = 10))

    @Test
    fun anOlderOwnClipListedBeforeThePagerIsMeasuredDoesNotBlankTheTappedOne() =
        assertOpensAndClosesOnTheTappedClip(LateOwnClip(PostSource.MEDIA_ITEMS, joinsAt = 2))

    @Test
    fun anOlderOwnClipLeavingMidFlightDoesNotBlankTheTappedOne() = assertOpensAndClosesOnTheTappedClip(LateOwnClip(leavesAt = 2))

    private fun assertDistinctPictures() = assertTrue(engine.colorAt(WINDOW_CLIP, Duration.ZERO) != engine.colorAt(FACE_CLIP, Duration.ZERO))

    @Test
    fun closingAViewerThatPagedFromAPostsSheetLandsInThePagedPostNeverTheOpenedOne() = runEagerOnMainClock {
        assertDistinctPictures()
        val posted = ownClipsInThePostsList()
        runOnIdle { layerPost.open(posted[0]) }
        playing(SETTLE_FRAMES)
        onNodeWithContentDescription(OPEN_FULL_LABEL).performClick()
        playing(SETTLE_FRAMES)
        onRoot().performTouchInput { swipeLeft() }
        playing(SETTLE_FRAMES)
        val closing = closeViewerByItsButton()
        assertTrue(closing.all { (opened, paged) -> opened == 0 && paged > 0 }, "(opened, paged) pixels per frame: $closing")
        assertEquals(posted[1], layerPost.ui.sheet?.media)
    }

    private fun ComposeUiTest.viewerPagedToAnOffScreenRow(room: Color = Color.Transparent) {
        assertDistinctPictures()
        menuOpen(screen = true, height = SHORT_WINDOW_HEIGHT, room = room)
        val first = postOwnClip(WINDOW_CLIP)
        postOwnClip(FACE_CLIP, ttl = 3.hours)
        repeat(MAX_POSTS - 2) { postOwnClip(WINDOW_CLIP, ttl = 2.hours) }
        runOnIdle { layerPost.openPosts() }
        playing(SETTLE_FRAMES)
        assertTrue(pixelsOf(FACE_CLIP) <= THUMB_PIXELS, "the next clip's row is on screen before the viewer pages to it")
        runOnIdle { layerPost.view(first) }
        playing(SETTLE_FRAMES)
        onRoot().performTouchInput { swipeLeft() }
        playing(SETTLE_FRAMES)
    }

    @Test
    fun closingAViewerThatPagedToAnOffScreenRowLandsInThatRow() = runEagerOnMainClock {
        viewerPagedToAnOffScreenRow()
        val closing = closeViewerByItsButton()
        assertTrue(closing.all { (_, paged) -> paged > 0 }, "(opened, paged) pixels per frame: $closing")
        assertTrue(closing.last().second > THUMB_PIXELS, "the paged clip's row is not shown: ${closing.last()}")
    }

    @Test
    fun deletingThePagedPostFromTheSheetViewerClosesIntoThePostsListWithoutABlankFrame() = runEagerOnMainClock {
        assertDistinctPictures()
        menuOpen(screen = true, room = Color.White)
        val kept = postOwnClip(WINDOW_CLIP)
        val paged = postOwnClip(FACE_CLIP, ttl = 3.hours)
        runOnIdle { layerPost.openPosts() }
        playing(SETTLE_FRAMES)
        runOnIdle { layerPost.open(kept) }
        playing(SETTLE_FRAMES)
        onNodeWithContentDescription(OPEN_FULL_LABEL).performClick()
        playing(SETTLE_FRAMES)
        onRoot().performTouchInput { swipeLeft() }
        playing(SETTLE_FRAMES)
        onNodeWithContentDescription(DELETE_CLIP_LABEL).performClick()
        playing(SETTLE_FRAMES)
        onNodeWithTag(VIEWER_DELETE).performClick()
        playing(SETTLE_FRAMES)
        val panel = mutableListOf<Float>()
        val closing = closeViewerByItsButton { panelOverRoom()?.let(panel::add) }
        assertTrue(closing.all { (shown, deleted) -> shown > 0 && deleted <= STRAY_BLEND_PX }, "(kept, deleted) pixels per frame: $closing")
        val left = layerPost.ui.posts.map { it.media }
        assertTrue(kept in left && paged !in left, "the paged post $paged is not the one deleted: $left")
        assertEquals(null, layerPost.ui.sheet)
        assertTrue(layerPost.ui.postsOpen, "the posts list is not shown after the delete")
        val rest = panel.last()
        assertTrue(rest > 1.5f && panel.all { it > (1 + rest) / 2 }, "panel over room, per frame the room shows: $panel")
        assertTrue(pixelsOf(WINDOW_CLIP) > THUMB_PIXELS, "the kept clip's row is not shown")
    }

    private fun ComposeUiTest.viewerWhoseClipEndsIn(left: Duration) {
        assertDistinctPictures()
        val posted = ownClipsInThePostsList()
        runOnIdle { layerPost.view(posted[0]) }
        playing(SETTLE_FRAMES)
        engine.advance(engine.length - checkNotNull(engine.position(WINDOW_CLIP)) - left)
        playing(1)
    }

    private fun ComposeUiTest.pulledDown(frames: Int): List<Pair<Int, Int>> {
        onRoot().performTouchInput { down(center) }
        return List(frames) {
            var seen = 0 to 0
            onRoot().performTouchInput { moveBy(Offset(0f, PULL_STEP_PX)) }
            playing(1) { seen = pixelsOf(WINDOW_CLIP) to pixelsOf(FACE_CLIP) }
            seen
        }
    }

    private fun ComposeUiTest.releasedPull(): List<Pair<Int, Int>> {
        onRoot().performTouchInput { up() }
        return List(SETTLE_FRAMES) {
            var seen = 0 to 0
            playing(1) { seen = pixelsOf(WINDOW_CLIP) to pixelsOf(FACE_CLIP) }
            seen
        }
    }

    private fun ComposeUiTest.assertClosedOnTheDraggedClip(frames: List<Pair<Int, Int>>) {
        val report = "(dragged, next) pixels per frame: $frames"
        assertTrue(onAllNodesWithTag(VIEWER_CLOSE).fetchSemanticsNodes().isEmpty(), "the viewer did not close")
        assertTrue(frames.all { it.first > THUMB_PIXELS }, "the dragged clip went blank. $report")
        assertTrue(frames.all { it.second < frames.last().second + STRAY_BLEND_PX }, "the next clip took the dragged one's place. $report")
    }

    @Test
    fun aClipThatEndsWhileItIsDraggedAwayDoesNotTurnIntoTheNextOne() = runEagerOnMainClock {
        viewerWhoseClipEndsIn(FRAME_MS.milliseconds * (PULL_FRAMES / 2))
        assertClosedOnTheDraggedClip(pulledDown(PULL_FRAMES) + releasedPull())
    }

    @Test
    fun aClipThatEndsWhileItFliesHomeDoesNotTurnIntoTheNextOne() = runEagerOnMainClock {
        viewerWhoseClipEndsIn(FRAME_MS.milliseconds * (PULL_FRAMES + 4))
        assertClosedOnTheDraggedClip(pulledDown(PULL_FRAMES) + releasedPull())
    }

    @Test
    fun aClipThatEndsInADragLetGoShortOfTheCloseTurnsToTheNextOneOnceItIsBack() = runEagerOnMainClock {
        viewerWhoseClipEndsIn(FRAME_MS.milliseconds * (SHORT_PULL_FRAMES - 1))
        val dragged = pulledDown(SHORT_PULL_FRAMES)
        assertTrue(dragged.all { it.second < STRAY_BLEND_PX }, "the next clip came in under the finger: $dragged")
        onRoot().performTouchInput { repeat(PAUSE_MOVES) { moveBy(Offset(0f, -1f), delayMillis = PAUSE_MOVE_MS) } }
        val released = releasedPull()
        assertTrue(onAllNodesWithTag(VIEWER_CLOSE).fetchSemanticsNodes().isNotEmpty(), "the viewer closed: $dragged, then $released")
        assertTrue(released.last().second > released.first().first / 2, "the viewer stayed on the ended clip: $released")
    }

    // How much lighter the panel's right edge is than the room beside it: 1 when only the room is drawn there.
    private fun ComposeUiTest.panelOverRoom(): Float? {
        val pixels = onRoot().captureToImage().toPixelMap()
        val panel = onNodeWithTag(MEDIA_MENU_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val y = (panel.bottom - panel.height / 4).toInt()
        val room = pixels[panel.left.toInt() / 2, y].red
        return (pixels[panel.right.toInt() - 3, y].red / room).takeIf { room > DARK_ROOM }
    }

    @Test
    fun theYourPostsPanelStaysDrawnWhileTheViewerClosesIntoAnOffScreenRow() = runEagerOnMainClock {
        viewerPagedToAnOffScreenRow(room = Color.White)
        val seen = mutableListOf<Float>()
        closeViewerByItsButton { panelOverRoom()?.let(seen::add) }
        val rest = seen.last()
        assertTrue(rest > 1.5f, "the panel does not stand out from the room at rest: $seen")
        assertTrue(seen.all { it > (1 + rest) / 2 }, "panel over room, per frame the room shows: $seen")
    }

    @Test
    fun aClipInYourPostsShowsItsPictureNotTheCameraSymbol() = runEagerOnMainClock {
        assertDistinctPictures()
        val posted = ownClipsInThePostsList()
        fun assertShown(file: String, place: String) {
            val pixels = pixelsOf(file)
            assertTrue(pixels > THUMB_PIXELS, "$place drew no picture of $file: $pixels pixels")
        }
        assertShown(WINDOW_CLIP, "the list row")
        assertShown(FACE_CLIP, "the list row")

        runOnIdle { layerPost.open(posted[0]) }
        playing((SETTLED_MS * 2 / FRAME_MS).toInt())
        assertShown(WINDOW_CLIP, "the post detail")

        runOnIdle { layerPost.closePosts() }
        playing((SETTLED_MS * 2 / FRAME_MS).toInt())
        assertShown(FACE_CLIP, "the menu tile")
    }

    @Test
    fun aWatchedClipInYourPostsDoesNotCutFromItsStillToTheLastWatchedFrameOnTheTap() = runEagerOnMainClock {
        val posted = ownClipsInThePostsList()
        fun drawn(): Duration? {
            val pixels = onRoot().captureToImage().toPixelMap()
            return (0 until pixels.width step 4).flatMap { x -> (0 until pixels.height step 4).map { y -> pixels[x, y] } }
                .filter { engine.shows(WINDOW_CLIP, it) }
                .mapNotNull(engine::positionIn)
                .maxOrNull()
        }
        runOnIdle { layerPost.view(posted[0]) }
        playing((SETTLED_MS * 4 / FRAME_MS).toInt())
        val watched = checkNotNull(drawn())
        runOnIdle { layerPost.closeViewer() }
        playing((SETTLED_MS * 2 / FRAME_MS).toInt())
        val row = checkNotNull(drawn())
        assertTrue(watched > 1.seconds && row >= watched - 200.milliseconds, "watched to $watched, the list row draws $row")
    }

    @Test
    fun theOwnClipTappedInItsPostDetailNeverTurnsIntoTheOtherOne() = runEagerOnMainClock {
        assertDistinctPictures()
        val posted = ownClipsInThePostsList()
        listOf(0 to WINDOW_CLIP, 1 to FACE_CLIP).forEach { (at, file) ->
            runOnIdle { layerPost.open(posted[at]) }
            playing((SETTLED_MS * 2 / FRAME_MS).toInt())
            assertViewerShowsOnly(file, listOf(WINDOW_CLIP, FACE_CLIP)[1 - at]) { onNodeWithContentDescription(OPEN_FULL_LABEL).performClick() }
            playing((SETTLED_MS * 2 / FRAME_MS).toInt())
            runOnIdle { layerPost.openPosts() }
            playing((SETTLED_MS * 2 / FRAME_MS).toInt())
        }
    }

    @Test
    fun theOwnClipTappedOnItsListRowNeverTurnsIntoTheOtherOne() = runEagerOnMainClock {
        assertDistinctPictures()
        val posted = ownClipsInThePostsList()
        listOf(0 to WINDOW_CLIP, 1 to FACE_CLIP).forEach { (at, file) ->
            assertViewerShowsOnly(file, listOf(WINDOW_CLIP, FACE_CLIP)[1 - at]) { runOnIdle { layerPost.view(posted[at]) } }
            playing((SETTLED_MS * 2 / FRAME_MS).toInt())
        }
    }

    @Test
    fun checkingARoomSlidesTheOtherToggleWidthsInsteadOfJumping() = runEagerOnMainClock {
        val rooms = listOf("Friends", "Weekend", "Office").map { RoomChoice(RoomId(it.encodeUtf8()), it, ready = true) }
        var chosen by mutableStateOf(setOf(rooms[2].id))
        mainClock.autoAdvance = false
        setContent { MaterialTheme { Box(Modifier.width(WINDOW_WIDTH.dp)) { RoomToggles(rooms, chosen, onToggle = {}) } } }
        frames((SETTLED_MS / FRAME_MS).toInt())
        fun width() = onNodeWithText("Friends").fetchSemanticsNode().boundsInRoot.width
        val widths = mutableListOf(width())
        chosen = chosen + rooms[1].id
        frames((SETTLED_MS / FRAME_MS).toInt()) { widths += width() }
        val total = abs(widths.last() - widths.first())
        val step = widths.zipWithNext { a, b -> abs(b - a) }.max()
        assertTrue(total > SLACK_PX, "checking Weekend changed nothing on Friends")
        assertTrue(step < total / 2, "Friends jumped $step of $total px in one frame: $widths")
    }

    @Test
    fun aLandedClipKeepsItsPictureOnTheButtonInEveryFrameUntilTheArrivalTakesOver() = runEagerOnMainClock {
        val center = landClip()
        repeat(6) { frame ->
            mainClock.advanceTimeByFrame()
            val pixel = onRoot().captureToImage().toPixelMap()[center.x.toInt(), center.y.toInt()]
            assertEquals(Color.Red, pixel, "frame $frame after the landing shows the plain button")
        }
    }

    @Test
    fun theClipPictureNeverReturnsToThePostButtonAfterTheArrivalHasFaded() = runEagerOnMainClock {
        val center = landClip()
        mainClock.advanceTimeUntil(WAIT_MS) { (layerPost.ui.flow.post.arrival as? ArrivalPhase.Flying)?.stage == ArrivalStage.LEAVING }
        val trace = traceFrames((SETTLED_MS * 2 / FRAME_MS).toInt(), FRAME_MS, pixels = true)

        assertEquals(ArrivalPhase.None, layerPost.ui.flow.post.arrival, "the trace ended before the arrival did")
        trace.assertNoBlink("the clip picture on the post button", Rect(center, MARK_REACH_PX))
    }

    @Test
    fun theClipPictureDoesNotStayOnThePostButtonAfterTheUploadIsRefused() = runEagerOnMainClock {
        sample.uploadRefusal = ClientError.Limit("media_quota", null)
        val center = landClip()
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())

        assertEquals(ArrivalPhase.None, layerPost.ui.flow.post.arrival, "the refused upload is still arriving")
        val pixel = onRoot().captureToImage().toPixelMap()[center.x.toInt(), center.y.toInt()]
        assertNotEquals(Color.Red, pixel, "the clip picture is parked on the post button")
    }

    private fun ComposeUiTest.landClip(): Offset {
        val cover = ImageBitmap(8, 8).also { Canvas(it).drawRect(Rect(0f, 0f, 8f, 8f), Paint().apply { color = Color.Red }) }
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                layerPost = remember { closing(PostState(agent, Sample.friends, clock, null)) }
                val outbox = remember { closing(OutboxState(agent)) }
                val clips = remember { closing(ClipRecorderState(recorder)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides runner, LocalMinute provides rememberMinute(now), LocalTileMotion provides false) {
                    Box(Modifier.size(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)) { PostLayer(layerPost, outbox, clips, BarePlatform(), desktop = false) }
                }
            }
        }
        frames((SETTLED_MS / FRAME_MS).toInt())
        val center = onNodeWithContentDescription(FAB_LABEL).fetchSemanticsNode().boundsInRoot.center
        layerPost.resetChoice()
        actions.launch {
            layerPost.deliver(LocalFile("/tmp/landed-clip.mp4"), Kind.KIND_CLIP, cover)
        }
        return center
    }

    private val recorder = object : ClipRecorder {
        override val permitted = true

        override suspend fun requestPermissions() = true

        @Composable
        override fun rememberSession(): ClipSession = error("no recording in this test")
    }

    private val uploading = MutableStateFlow(sample.model.value.let { it.copy(media = it.media.copy(uploads = emptyList())) })
    private val uploads = object : ModelSource {
        override val model = uploading
    }

    private fun upload(status: UploadStatus) {
        val view = UploadView(UploadId("mark"), Kind.KIND_CLIP, emptySet(), status)
        uploading.value = uploading.value.copy(media = uploading.value.media.copy(uploads = listOf(view)))
    }

    private fun ComposeUiTest.postButton() {
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                layerPost = remember { closing(PostState(agent, Sample.friends, clock, null)) }
                val outbox = remember { closing(OutboxState(uploads)) }
                val clips = remember { closing(ClipRecorderState(recorder)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides runner, LocalMinute provides rememberMinute(now), LocalTileMotion provides false) {
                    Box(Modifier.size(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)) { PostLayer(layerPost, outbox, clips, BarePlatform(), desktop = false) }
                }
            }
        }
        frames((SETTLED_MS / FRAME_MS).toInt())
    }

    @Test
    fun theUploadRingAroundThePostButtonIsNeverCutWhileItFadesIn() = runEagerOnMainClock {
        postButton()
        val button = onNodeWithContentDescription(FAB_LABEL).fetchSemanticsNode().boundsInRoot
        val trace = traceFrames((SETTLED_MS / FRAME_MS).toInt(), FRAME_MS, pixels = true) { frame ->
            if (frame == 0) upload(UploadStatus.Uploading(0, 100))
        }

        val radius = (FabRingSize - FabRingStroke).value * trace.density / 2
        trace.assertWholeRing("the upload ring", button.center, radius, degrees = listOf(0, 45, 90, 135, 180))
    }

    @Test
    fun theScheduleClockNeverFlashesOnThePostButtonBetweenSendAndTheRingWhileOnline() = runEagerOnMainClock {
        postButton()
        val around = onNodeWithContentDescription(FAB_LABEL).fetchSemanticsNode().boundsInRoot.inflate(MARK_REACH_PX)
        val settled = (SETTLED_MS / FRAME_MS).toInt()
        val trace = traceFrames(settled * 2, FRAME_MS, pixels = true) { frame ->
            if (frame == 0) upload(UploadStatus.Queued)
            if (frame == settled) upload(UploadStatus.Uploading(0, 100))
        }

        val ring = trace.images.last()
        assertTrue(ring.differing(trace.images.first(), around) > 0, "the ring was never drawn")
        val other = (settled..trace.images.lastIndex).filter { trace.images[it].differing(ring, around) > 0 }
        assertTrue(other.isEmpty(), "the queued upload did not look like the empty ring in frames $other")
    }

    @Test
    fun aQueuedPostKeepsItsClockOnThePostButtonWhileOffline() = runEagerOnMainClock {
        uploading.value = uploading.value.copy(session = SessionState.Offline(clock.now()))
        postButton()
        val button = onNodeWithContentDescription(FAB_LABEL).fetchSemanticsNode().boundsInRoot
        val badge = Rect(button.center.x, button.top, button.right, button.center.y)
        val underRing = Rect(button.left - MARK_REACH_PX, button.center.y, button.center.x, button.bottom + MARK_REACH_PX)
        val trace = traceFrames((SETTLED_MS / FRAME_MS).toInt(), FRAME_MS, pixels = true) { frame ->
            if (frame == 0) upload(UploadStatus.Queued)
        }

        assertTrue(trace.images.last().differing(trace.images.first(), badge) > 0, "no clock on the button offline")
        assertEquals(0, trace.images.last().differing(trace.images.first(), underRing), "a ring turns offline")
    }

    private fun PixelMap.differing(other: PixelMap, region: Rect): Int = (region.left.toInt() until region.right.toInt()).sumOf { x ->
        (region.top.toInt() until region.bottom.toInt()).count { y -> this[x, y] != other[x, y] }
    }

    @Test
    fun aClipSentFromTheRecordOverlayShowsItsPictureOnTheButtonInsteadOfThePlainCamera() = runEagerOnMainClock {
        menuOpen()
        tapTheScrim()
        frames((SETTLED_MS / FRAME_MS).toInt())
        layerPost.resetChoice()
        actions.launch { layerPost.deliver(LocalFile("/tmp/overlay-clip.mp4"), Kind.KIND_CLIP) }
        frames(10)
        assertTrue(onAllNodesWithTag(ARRIVAL_FAB_TAG).fetchSemanticsNodes().isNotEmpty(), "the sent clip left the plain camera button")
    }

    private fun ComposeUiTest.tapTheScrim() {
        onRoot().performTouchInput { click(Offset(SCRIM_TAP_PX, SCRIM_TAP_PX)) }
        mainClock.advanceTimeByFrame()
    }

    private fun ComposeUiTest.menuShown() = onAllNodesWithTag(MEDIA_MENU_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.menu() = onNodeWithContentDescription(POSTS_LABEL, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    @Test
    fun aSecondScrimTapMidCloseLeavesTheMenuClosed() = runEagerOnMainClock {
        menuOpen()
        tapTheScrim()
        frames(4)
        assertTrue(menuShown(), "the menu was gone before the second tap")

        tapTheScrim()
        frames((SETTLED_MS / FRAME_MS).toInt())
        assertFalse(menuShown(), "a tap on the leaving scrim opened the menu again")
        assertFalse(layerPost.ui.postsOpen)
    }

    @Test
    fun aMenuTappedOpenAgainMidCloseTurnsRoundWithoutAJump() = runEagerOnMainClock {
        menuOpen()
        val full = menu().height
        val fab = onNodeWithContentDescription(FAB_LABEL).fetchSemanticsNode().boundsInRoot.center
        tapTheScrim()
        frames(4)
        val midway = menu().height
        assertTrue(midway < full - 1f, "the menu did not start closing: $midway of $full")

        onRoot().performTouchInput { click(fab) }
        mainClock.advanceTimeByFrame()
        val heights = mutableListOf(midway)
        frames((SETTLED_MS / FRAME_MS).toInt()) {
            assertTrue(menuShown(), "the menu left while it was turning round")
            heights += menu().height
        }
        val steps = heights.zipWithNext { a, b -> abs(b - a) }
        assertTrue(steps.max() < full / 4, "a frame jumped by ${steps.max()} of $full: $heights")
        assertEquals(full, heights.last(), SLACK_PX)
    }

    @Test
    fun theMenuGrowingIntoThePostsListUncoversRowsThatStayInPlace() = runEagerOnMainClock {
        menuOpen()
        val before = menu().top
        runOnIdle { layerPost.openPosts() }
        val tops = mutableListOf<Float>()
        frames((SETTLED_MS / FRAME_MS).toInt()) {
            onAllNodesWithText(ROW_TEXT, substring = true, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.let { tops += it.positionInRoot.y }
        }
        val grown = onAllNodesWithTag(MEDIA_MENU_TAG, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot.top
        assertTrue(grown < before - 1f, "the menu did not grow: top $before -> $grown")
        assertTrue(tops.size > 2, "no list row was shown while the menu grew")
        assertTrue(tops.all { abs(it - tops.last()) <= SLACK_PX }, "a list row moved while the menu grew: $tops")
    }

    private fun ComposeUiTest.surfaceTop() = onAllNodesWithTag(MEDIA_MENU_TAG, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot.top

    @Test
    fun theMenuShrinkingFromThePostsListWaitsUntilTheListHasFadedSoItNeverCutsTheList() = runEagerOnMainClock {
        menuOpen()
        val menuTop = surfaceTop()
        runOnIdle { layerPost.openPosts() }
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        val listTop = surfaceTop()
        assertTrue(listTop < menuTop - 1f, "the posts list is not taller than the menu: $listTop against $menuTop")

        runOnIdle { layerPost.closePosts() }
        val fading = (STILL_WHILE_FADING_MS / FRAME_MS).toInt()
        frames(fading) { assertEquals(listTop, surfaceTop(), SLACK_PX, "the surface moved while the list was still fading out") }
        val tops = mutableListOf<Float>()
        frames((SETTLED_MS * 2 / FRAME_MS).toInt()) { tops += surfaceTop() }
        assertTrue(tops.zipWithNext().all { (a, b) -> b >= a - SLACK_PX }, "the surface turned back while it shrank: $tops")
        assertTrue(tops.all { it <= menuTop + SLACK_PX }, "the surface shrank past the menu: $tops")
        assertEquals(menuTop, tops.last(), SLACK_PX)
    }

    @Test
    fun theRowThumbnailDoesNotSnapToAnotherCropWhenThePostsListOpens() = runEagerOnMainClock { rowThumbLandsWithoutAStep(mouseOverRow = false) }

    @Test
    fun theRowThumbnailDoesNotDarkenWhenItLandsUnderTheMouse() = runEagerOnMainClock { rowThumbLandsWithoutAStep(mouseOverRow = true) }

    private fun ComposeUiTest.rowThumbLandsWithoutAStep(mouseOverRow: Boolean) {
        withViewerPictures {
            menuOpen(screen = true, sources = CameraAndGallery)
            frames((SETTLED_MS * 2 / FRAME_MS).toInt())
            runOnIdle { layerPost.ui.posts.drop(1).forEach { layerPost.delete(it.media) } }
            frames((SETTLED_MS * 2 / FRAME_MS).toInt())
            if (mouseOverRow) {
                runOnIdle { layerPost.openPosts() }
                frames((SETTLED_MS * 2 / FRAME_MS).toInt())
                val row = onNodeWithTag(POST_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
                runOnIdle { layerPost.closePosts() }
                frames((SETTLED_MS * 2 / FRAME_MS).toInt())
                onRoot().performMouseInput { moveTo(Offset(row.right + ROW_HOVER_OFFSET_PX, row.center.y)) }
                frames((SETTLED_MS / FRAME_MS).toInt())
            }
            runOnIdle { layerPost.openPosts() }
            frames(1)
            val drawn = mutableListOf<List<Rect>>()
            val trace = traceFrames(
                (SETTLED_MS * 2 / FRAME_MS).toInt(),
                FRAME_MS,
                pixels = true,
                probes = mapOf(
                    "thumbs drawn" to {
                        drawn += onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
                        drawn.last().size.toFloat()
                    },
                ),
            )
            val rest = drawn.last().single()
            val inner = rest.deflate(THUMB_EDGE_PX)
            val covered = drawn.indexOfLast { boxes -> boxes.any { it.intersect(inner) != inner } } + 1
            assertTrue(covered in 1..drawn.size - MIN_LANDING_FRAMES, "no landing to look at, the picture covered the row from frame $covered of ${drawn.size}")
            val settled = trace.images.last()
            fun offRest(image: PixelMap, dx: Int, dy: Int): Float {
                var sum = 0f
                for (x in inner.left.toInt() until inner.right.toInt()) {
                    for (y in inner.top.toInt() until inner.bottom.toInt()) {
                        val a = image[x + dx, y + dy]
                        val b = settled[x, y]
                        sum += maxOf(abs(a.red - b.red), abs(a.green - b.green), abs(a.blue - b.blue))
                    }
                }
                return sum / (inner.width.toInt() * inner.height.toInt())
            }
            val shifts = (-1..1).flatMap { dx -> (-1..1).map { dy -> dx to dy } }
            val picture = trace.images.drop(covered).map { image -> shifts.minOf { (dx, dy) -> offRest(image, dx, dy) } }
            jumpProblem("row thumbnail", picture.zipWithNext { a, b -> abs(b - a) }, minJumpDp = THUMB_SNAP_INK)?.let { fail(it) }
        }
    }

    @Test
    fun theTilePictureFliesToTheRowThumbAtOneSizeInsteadOfSnappingItsLastPixels() = runEagerOnMainClock {
        menuOpen(screen = true, sources = CameraAndGallery)
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        runOnIdle { layerPost.ui.posts.drop(1).forEach { layerPost.delete(it.media) } }
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        runOnIdle { layerPost.openPosts() }
        val pictures = mutableListOf<List<Rect>>()
        val tilePictures = mutableListOf<Rect>()
        frames((SETTLED_MS * 2 / FRAME_MS).toInt()) {
            pictures += onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
            onAllNodesWithTag(POSTS_TILE_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.let { tilePictures += it.boundsInRoot }
        }
        val rest = pictures.last().single()
        assertTrue(tilePictures.size > 10, "no flight to look at: ${tilePictures.size} frames")
        pictures.forEachIndexed { i, drawn ->
            val sides = drawn.map { it.width }
            assertTrue(sides.max() - sides.min() <= SLACK_PX * 2, "frame $i draws the picture at two sizes: $sides")
        }
        assertEquals(rest.width, tilePictures.last().width, SLACK_PX * 2, "the picture lands at ${tilePictures.last()} but rests at $rest")
    }

    @Test
    fun theTileThumbFliesFromItsListRowToTheTileWhileTheSurfaceShrinksUnderIt() = runEagerOnMainClock {
        menuOpen()
        runOnIdle { layerPost.openPosts() }
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        runOnIdle { layerPost.closePosts() }
        val flight = mutableListOf<Rect>()
        frames((SETTLED_MS * 2 / FRAME_MS).toInt()) {
            onAllNodesWithTag(POSTS_TILE_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.let { flight += it.boundsInRoot }
        }
        val from = flight.first()
        val to = flight.last()
        assertTrue(flight.size > 10, "the thumbnail was not drawn through the swap: ${flight.size} frames")
        assertTrue(flight.all { it.height >= to.height - SLACK_PX }, "the thumbnail shrank below its resting size: ${flight.map { it.height }}")
        assertTrue(flight.all { it.top >= minOf(from.top, to.top) - SLACK_PX }, "the thumbnail rose above both its ends: ${flight.map { it.top }}")
        assertTrue(flight.zipWithNext().all { (a, b) -> b.left >= a.left - SLACK_PX }, "the thumbnail turned back sideways: ${flight.map { it.left }}")
    }

    @Test
    fun thePostPhotoFrameGrowsFromItsListThumbWithoutALeadOrAJump() = runEagerOnMainClock {
        menuOpen()
        runOnIdle { layerPost.openPosts() }
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        val media = layerPost.ui.posts.first().media
        val thumb = onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true)[0].fetchSemanticsNode().boundsInRoot
        runOnIdle { layerPost.open(media) }
        val widths = mutableListOf<Float>()
        frames((SETTLED_MS * 2 / FRAME_MS).toInt()) {
            widths += onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().maxOfOrNull { it.boundsInRoot.width } ?: 0f
        }
        val grown = widths.last()
        assertTrue(grown > thumb.width * 2f, "the post photo did not grow: ${thumb.width} -> $grown")
        assertTrue(widths.first() < grown / 2f, "the photo frame was already ${widths.first()} of $grown on its first frame: $widths")
        assertTrue(widths.zipWithNext().all { (a, b) -> b >= a - SLACK_PX }, "the photo frame turned back while it grew: $widths")
        assertTrue(widths.zipWithNext().maxOf { (a, b) -> b - a } < (grown - thumb.width) / 3f, "the photo frame jumped in one frame: $widths")
    }

    @Test
    fun backFromThePostsListShrinksTheThumbIntoTheTileWithoutAJump() = runEagerOnMainClock {
        menuOpen()
        runOnIdle { layerPost.openPosts() }
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        val row = onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true)[0].fetchSemanticsNode().boundsInRoot
        tapTheScrim()
        val widths = mutableListOf<Float>()
        frames((SETTLED_MS * 2 / FRAME_MS).toInt()) {
            widths += onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes().minOf { it.boundsInRoot.width }
        }
        val tile = widths.last()
        assertTrue(tile < row.width - 1f, "the tile thumb is not smaller than the row thumb: ${row.width} -> $tile")
        assertTrue(widths.zipWithNext().all { (a, b) -> b <= a + SLACK_PX }, "the thumb grew back while it shrank: $widths")
        val steps = (listOf(row.width) + widths).zipWithNext { a, b -> a - b }
        assertTrue(steps.max() < (row.width - tile) / 3f, "the thumb jumped in one frame: ${row.width} $widths")
    }

    @Test
    fun closingTheMenuRightAfterBackFromThePostsListTakesTheFlyingThumbAlong() = runEagerOnMainClock {
        menuOpen(sources = CameraAndGallery)
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        val rest = onNodeWithTag(POSTS_TILE_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        fun shown() = onRoot().captureToImage().toPixelMap()[rest.x.toInt(), rest.y.toInt()]
        val restPixel = shown()
        runOnIdle { layerPost.openPosts() }
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        tapTheScrim()
        frames(6)
        onNodeWithContentDescription(FAB_LABEL).performClick()
        frames(4)
        val unfaded = mutableListOf<Int>()
        repeat((SETTLED_MS / FRAME_MS).toInt()) { frame ->
            mainClock.advanceTimeBy(FRAME_MS)
            if (menuShown() && shown() == restPixel) unfaded += frame
        }
        assertTrue(unfaded.isEmpty(), "the thumb stayed at full size and opacity while the menu closed, frames $unfaded")
    }

    private fun ComposeUiTest.thumbColors(): Int {
        val pixels = onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true)[0].captureToImage().toPixelMap()
        return (0 until pixels.height).flatMap { y -> (0 until pixels.width).map { x -> pixels[x, y] } }.toSet().size
    }

    private fun withViewerPictures(test: () -> Unit) {
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context).fetcherCoroutineContext(Dispatchers.Unconfined).decoderCoroutineContext(Dispatchers.Unconfined).build()
        }
        try {
            test()
        } finally {
            SingletonImageLoader.reset()
        }
    }

    private fun ComposeUiTest.postsListWithViewer(): Rect {
        menuOpen(screen = true)
        runOnIdle { layerPost.openPosts() }
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        return onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true)[0].fetchSemanticsNode().boundsInRoot
    }

    @Test
    fun thePhotoInTheViewerLeavesNoCopyOnItsListRow() = runEagerOnMainClock {
        withViewerPictures {
            val thumb = postsListWithViewer()
            val shown = thumbColors()
            assertTrue(shown > PLAIN_COLORS, "the row thumbnail drew no picture: $shown colors")

            runOnIdle { layerPost.view(layerPost.ui.posts.first().media) }
            frames((SETTLED_MS * 2 / FRAME_MS).toInt())
            assertTrue(thumbColors() <= PLAIN_COLORS, "the row thumbnail still drew its picture while the viewer had it")

            runOnIdle { layerPost.closeViewer() }
            frames((SETTLED_MS * 2 / FRAME_MS).toInt())
            assertEquals(shown, thumbColors())
        }
    }

    @Test
    fun thePostsRowThumbnailIsDrawnInEveryFrameWhileTheViewerOpensFromIt() = assertRowSlotDrawnWhileOpening(fileArrivesAt = null)

    @Test
    fun thePostsRowThumbnailIsNotBlankForAFrameWhenTheFullPhotoArrivesMidOpening() =
        listOf(2, 3, 5).forEach { assertRowSlotDrawnWhileOpening(fileArrivesAt = it) }

    private fun assertRowSlotDrawnWhileOpening(fileArrivesAt: Int?) {
        holdsFiles = true
        runEagerOnMainClock {
            withViewerPictures {
                val thumb = postsListWithViewer()
                val slot = IntRect(thumb.left.toInt() + 2, thumb.top.toInt() + 2, thumb.right.toInt() - 2, thumb.bottom.toInt() - 2)
                fun slotColors(): Int {
                    val pixels = onRoot().captureToImage().toPixelMap()
                    return (slot.left until slot.right).flatMap { x -> (slot.top until slot.bottom).map { y -> pixels[x, y] } }.toSet().size
                }
                val shown = slotColors()
                assertTrue(shown > PLAIN_COLORS, "the row thumbnail drew no picture: $shown colors")

                val media = layerPost.ui.posts.first().media
                val file = fullPhoto(media)
                fun arrive() = layerPost.files.lend(media.bytes.hex(), file.path)
                if (fileArrivesAt == null) runOnIdle { arrive() }
                runOnIdle { layerPost.view(media) }
                val colors = List(OPENING_FRAMES) { frame ->
                    if (frame == fileArrivesAt) runOnIdle { arrive() }
                    mainClock.advanceTimeBy(FRAME_MS)
                    slotColors()
                }
                assertTrue(
                    colors.all { it > PLAIN_COLORS },
                    "the row's thumbnail slot was empty in a frame while the viewer opened from it, the file at frame $fileArrivesAt: $colors",
                )
            }
        }
    }

    private fun fullPhoto(media: MediaId): File {
        val ref = sample.model.value.media.items.values.flatten().first { it.ref.id == media }.ref
        val bytes = runBlocking { sample.openMedia(ref).source.buffer().use { it.readByteArray() } }
        return File.createTempFile("full-photo", ".jpg").apply {
            deleteOnExit()
            writeBytes(bytes)
        }
    }

    @Test
    fun tappingThePhotoInThePostDetailOpensTheViewer() = runEagerOnMainClock {
        menuOpen()
        runOnIdle { layerPost.openPosts() }
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        val media = layerPost.ui.posts.first().media
        runOnIdle { layerPost.open(media) }
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        onNodeWithContentDescription(OPEN_FULL_LABEL).performClick()
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        assertEquals(media, layerPost.ui.viewing)
    }

    @Test
    fun thePostEditorControlsKeepTheirColorUnderTheMouseOnDesktop() = runEagerOnMainClock {
        menuOpen()
        runOnIdle { layerPost.openPosts() }
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        runOnIdle { layerPost.open(layerPost.ui.posts.first().media) }
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        val before = onRoot().captureToImage().toPixelMap()
        val controls = listOf(
            "the room toggle" to onNodeWithText("Friends"),
            "Delete photo" to onNodeWithText("Delete photo"),
            "the photo" to onNodeWithContentDescription(OPEN_FULL_LABEL),
        )
        val lit = controls.mapNotNull { (name, node) ->
            node.performMouseInput { moveTo(center) }
            frames((SETTLED_MS / FRAME_MS).toInt())
            val after = onRoot().captureToImage().toPixelMap()
            val changed = (0 until before.width).sumOf { x -> (0 until before.height).count { y -> before[x, y] != after[x, y] } }
            "$name: $changed pixels".takeIf { changed > 0 }
        }
        assertTrue(lit.isEmpty(), "controls changed color with the mouse over them: $lit")
    }

    @Test
    fun theExpiryAndBellBadgesAreInPlaceWhenThePhotoLandsInsteadOfPoppingInAfterwards() = runEagerOnMainClock {
        menuOpen()
        runOnIdle { layerPost.openPosts() }
        frames((SETTLED_MS * 2 / FRAME_MS).toInt())
        runOnIdle { layerPost.open(layerPost.ui.posts.first { it.notified }.media) }
        fun photo() = onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes(false).maxOf { it.boundsInRoot.width }
        val trace = traceFrames((SETTLED_MS * 2 / FRAME_MS).toInt(), FRAME_MS, pixels = true, probes = mapOf("photo" to ::photo))
        val width = trace.series.getValue("photo")
        val landed = width.indexOfFirst { it >= width.last() - SLACK_PX * 2 }
        val final = trace.images.last()
        val badges = listOf(
            "the expiry pill" to hasContentDescription(" left", substring = true),
            "the bell badge" to hasContentDescription("Friends notified"),
        )
        val late = badges.mapNotNull { (name, matcher) ->
            val region = onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().first().boundsInRoot
            val away = trace.images.map { image ->
                var sum = 0f
                for (x in region.left.toInt() until region.right.toInt()) {
                    for (y in region.top.toInt() until region.bottom.toInt()) {
                        sum +=
                            maxOf(abs(image[x, y].red - final[x, y].red), abs(image[x, y].green - final[x, y].green), abs(image[x, y].blue - final[x, y].blue))
                    }
                }
                sum
            }
            assertTrue(away.max() > 0f, "$name never differed from its resting look, the check is blind")
            val resting = away.indexOfLast { it > 0f } + 1
            val distances = away.map { it.toInt() }
            "$name reached its resting look at frame $resting, ${resting - landed} frames after the photo landed at frame $landed; distance per frame $distances"
                .takeIf { resting > landed + BADGE_LAG_FRAMES }
        }
        assertTrue(late.isEmpty(), late.joinToString("\n"))
    }

    @Test
    fun atScaleZeroTheMenuShrinksFromThePostsListInAFrame() = runEagerOnMainClock(effectContext = NoMotion) {
        menuOpen()
        val menuTop = surfaceTop()
        runOnIdle { layerPost.openPosts() }
        frames(2)
        assertTrue(surfaceTop() < menuTop - 1f)

        runOnIdle { layerPost.closePosts() }
        frames(2)
        assertEquals(menuTop, surfaceTop(), SLACK_PX)
    }

    @Test
    fun theLayerLeavingWithThePostsPageInTheMenuResetsIt() = runEagerOnMainClock {
        menuOpen()
        runOnIdle { layerPost.openPosts() }
        frames(2)
        assertTrue(layerPost.ui.postsOpen)

        layerShown = false
        frames(2)
        assertFalse(layerPost.ui.postsOpen)
    }

    @Test
    fun atScaleZeroTheMenuClosesAndOpensAgainInAFrame() = runEagerOnMainClock(effectContext = NoMotion) {
        menuOpen()
        val full = menu().height
        tapTheScrim()
        frames(1)
        assertFalse(menuShown())

        onNodeWithContentDescription(FAB_LABEL).performClick()
        frames(2)
        assertEquals(full, menu().height, SLACK_PX)
    }
}
