package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.down
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_DELETE
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.LocalFile
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.FrameAction
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.FrameTrace
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.MotionLog
import app.fresence.uikit.captureToImage
import app.fresence.uikit.oklabDistance
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.traceFrames
import fresence.media.v1.Kind
import kotlinx.coroutines.runBlocking
import java.util.TreeMap
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours

private const val FRAME_MS = 16L
private const val WINDOW_WIDTH = 400
private const val WINDOW_HEIGHT = 800
private const val SETTLED_MS = 1_000L
private const val DUST_MS = 860L
private const val FAB_LABEL = "Photos and clips"

@OptIn(ExperimentalTestApi::class)
class PostStripViewerTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private lateinit var post: PostState
    private var layerShown by mutableStateOf(true)

    private fun ComposeUiTest.menuOpen() {
        setContent {
            MaterialTheme {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                post = remember { closing(PostState(agent, Sample.friends, clock, null)) }
                val outbox = remember { closing(OutboxState(agent)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(now, LocalRunner provides runner, LocalMinute provides rememberMinute(now), LocalTileMotion provides false) {
                    MediaScreenLayout(Modifier.size(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)) {
                        Box(Modifier.size(WINDOW_WIDTH.dp, WINDOW_HEIGHT.dp)) {
                            if (layerShown) PostLayer(post, outbox, null, BarePlatform(), desktop = false)
                        }
                    }
                }
            }
        }
        onNodeWithContentDescription(FAB_LABEL).performClick()
        waitForIdle()
        mainClock.autoAdvance = false
        frames(SETTLED_MS)
    }

    private fun ComposeUiTest.frames(ms: Long, each: () -> Unit = {}) = repeat((ms / FRAME_MS).toInt()) {
        mainClock.advanceTimeBy(FRAME_MS)
        each()
    }

    private fun ComposeUiTest.thumbNodes() = onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true)

    private fun ComposeUiTest.thumbIndexes() = thumbNodes().fetchSemanticsNodes().withIndex()
        .filter { it.value.boundsInRoot.width.toInt() == (THUMB_DP * density.density).toInt() }.map { it.index }

    private fun ComposeUiTest.thumbRects() = thumbNodes().fetchSemanticsNodes().let { nodes -> thumbIndexes().map { nodes[it].boundsInRoot } }

    private fun ComposeUiTest.tapThumb(at: Int) = thumbNodes()[thumbIndexes()[at]].performClick()

    private fun ComposeUiTest.closeViewer() = onNodeWithTag(VIEWER_CLOSE).performClick()

    private fun ComposeUiTest.viewerUp() = onAllNodesWithTag(VIEWER_CLOSE, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.postSecond() {
        val rooms = post.ui.posts.first().rooms.mapTo(mutableSetOf()) { it.id }
        runBlocking { agent.post(LocalFile("/tmp/second.jpg"), Kind.KIND_PHOTO, rooms, 1.hours, false) }
        frames(SETTLED_MS)
        assertTrue(post.ui.posts.size > 1, "the second post did not arrive")
    }

    private class Paging(val sign: Float) {
        var before = emptyList<Color>()
    }

    private fun ComposeUiTest.centre(): List<Color> {
        val image = onRoot().captureToImage().toPixelMap()
        return listOf(image[image.width / 2, image.height / 2], image[image.width / 2, image.height / 3])
    }

    private fun ComposeUiTest.pageStep(step: Int, paging: Paging) {
        val at = Offset(WINDOW_WIDTH / 2f, WINDOW_HEIGHT / 3f)
        when (step) {
            0 -> {
                paging.before = centre()
                onRoot().performTouchInput { down(at) }
            }
            in 1..SWIPE_STEPS -> onRoot().performTouchInput { moveTo(at + Offset(paging.sign * SWIPE_PX * step, 0f)) }
            SWIPE_STEPS + 1 -> onRoot().performTouchInput { up() }
            PAGE_CHECK_STEP -> assertTrue(
                centre().zip(paging.before).any { (a, b) -> oklabDistance(a, b) >= CHIP_HIDDEN_MIN },
                "the swipe did not page the viewer",
            )
        }
    }

    private val places = TreeMap<Long, Rect>()

    @BeforeTest
    fun logFlights() {
        places.clear()
        FrameMarks.motionLog = MotionLog { action, samples ->
            if (action == FrameAction.MEDIA_FLIGHT) {
                for (i in 0 until samples.size) samples.drawn[i]?.let { places[samples.frameNanos[i] / NANOS_PER_MS - FRAME_MS] = it }
            }
        }
    }

    @AfterTest
    fun stopLoggingFlights() {
        FrameMarks.motionLog = null
    }

    private fun ComposeUiTest.fly(frames: Int, rest: Rect, drive: (Int) -> Unit): FrameTrace {
        places.clear()
        val times = mutableListOf<Long>()
        val trace = traceFrames(frames, pixels = true) {
            times += mainClock.currentTime
            drive(it)
        }
        times += mainClock.currentTime
        assertTrue(places.isNotEmpty(), "the viewer logged no media flight, the flight rect of every frame is unknown")
        trace.bounds[FLIGHT] = times.mapTo(mutableListOf<Rect?>()) { places.floorEntry(it)?.value ?: rest }
        return trace
    }

    @Test
    fun aPostOpenedFromItsThumbIsDrawnOnceWhileItFliesToTheViewer() = runEagerOnMainClock {
        menuOpen()
        val thumb = thumbRects().first()
        val trace = fly(OPEN_FRAMES, thumb) { if (it == 0) tapThumb(0) }
        trace.assertDrawnOnce("posts open", thumb, FLIGHT, thumb)
    }

    @Test
    fun aPagedPhotoNeverShowsAtTheOldRectBeforeTheThumbOfItsPostReturns() = runEagerOnMainClock {
        menuOpen()
        postSecond()
        val thumbs = thumbRects()
        val paging = Paging(PAGE_FORWARD)
        val trace = fly(PAGED_JOURNEY_FRAMES, thumbs.first()) {
            if (it == 0) tapThumb(0)
            if (it >= OPEN_FRAMES && it < 2 * OPEN_FRAMES) pageStep(it - OPEN_FRAMES, paging)
            if (it == 2 * OPEN_FRAMES) closeViewer()
        }
        thumbs.drop(1).forEachIndexed { i, other -> trace.assertDrawnOnce("paged photo ${i + 1} at the old rect", thumbs.first(), FLIGHT, other) }
    }

    @Test
    fun aPostDeletedFromTheViewerLeavesNoCopyOfItsPhotoAtItsThumb() = runEagerOnMainClock {
        menuOpen()
        val thumb = thumbRects().first()
        val trace = fly(PAGED_JOURNEY_FRAMES, thumb) {
            when (it) {
                0 -> tapThumb(0)
                OPEN_FRAMES -> repeat(2) { onNodeWithTag(VIEWER_DELETE).performClick() }
            }
        }
        trace.assertDrawnOnce("posts delete", thumb, FLIGHT, thumb)
    }

    @Test
    fun theViewerOfADeletedOwnPostFliesBackBeforeThePostLeavesInsteadOfVanishingInOneFrame() = runEagerOnMainClock {
        menuOpen()
        runOnIdle { post.ui.posts.drop(1).forEach { post.delete(it.media) } }
        frames(SETTLED_MS)
        val deleted = post.ui.posts.first().media
        tapThumb(0)
        frames(FRAME_MS * OPEN_FRAMES)
        repeat(2) { onNodeWithTag(VIEWER_DELETE).performClick() }
        var flying = 0
        var postWhileFlying = true
        frames(FRAME_MS * VIEWER_CLOSE_FRAMES) {
            if (viewerUp()) {
                flying++
                postWhileFlying = postWhileFlying && post.ui.posts.any { it.media == deleted }
            }
        }
        assertTrue(flying >= VIEWER_CLOSE_MIN_FRAMES, "the viewer was on screen for $flying frames after the delete confirm, it left in one frame")
        assertTrue(postWhileFlying, "the post left the list while the viewer was still flying back to its thumb")
        frames(DUST_MS + SETTLED_MS)
        assertTrue(post.ui.posts.none { it.media == deleted }, "the post was not deleted after the viewer landed")
    }

    @Test
    fun aPostDeletedFromTheViewerDoesNotStayWhenTheLayerLeavesBeforeTheViewerLands() = runEagerOnMainClock {
        menuOpen()
        runOnIdle { post.ui.posts.drop(1).forEach { post.delete(it.media) } }
        frames(SETTLED_MS)
        val deleted = post.ui.posts.first().media
        tapThumb(0)
        frames(FRAME_MS * OPEN_FRAMES)
        repeat(2) { onNodeWithTag(VIEWER_DELETE).performClick() }
        frames(FRAME_MS)
        assertTrue(agent.model.value.media.items.values.flatten().any { it.ref.id == deleted }, "the delete did not wait for the viewer")

        layerShown = false
        frames(SETTLED_MS)

        assertTrue(agent.model.value.media.items.values.flatten().none { it.ref.id == deleted }, "the post stayed after the layer left mid-close")
    }

    @Test
    fun deletingThePostTheViewerWasOpenedOnKeepsTheViewerOpenOnTheRest() = runEagerOnMainClock {
        menuOpen()
        postSecond()
        val opened = post.ui.posts.first().media
        tapThumb(0)
        frames(FRAME_MS * OPEN_FRAMES)
        repeat(2) { onNodeWithTag(VIEWER_DELETE).performClick() }
        frames(DUST_MS + SETTLED_MS)

        assertTrue(post.ui.posts.none { it.media == opened }, "the opened post was not deleted")
        assertTrue(viewerUp(), "the viewer closed with the post it was opened on")
    }

    @Test
    fun deletingThePostTheViewerPagedToKeepsTheViewerOpenOnTheRest() = runEagerOnMainClock {
        menuOpen()
        postSecond()
        val opened = post.ui.posts.first().media
        val before = post.ui.posts.size
        tapThumb(0)
        frames(FRAME_MS * OPEN_FRAMES)
        val at = Offset(WINDOW_WIDTH / 2f, WINDOW_HEIGHT / 3f)
        val beforePaging = centre()
        onRoot().performTouchInput { down(at) }
        frames(FRAME_MS)
        for (step in 1..PAGE_SWIPE_STEPS) {
            onRoot().performTouchInput { moveTo(at + Offset(-PAGE_SWIPE_PX * step, 0f)) }
            frames(FRAME_MS)
        }
        onRoot().performTouchInput { up() }
        frames(SETTLED_MS)
        assertTrue(centre().zip(beforePaging).any { (a, b) -> oklabDistance(a, b) >= CHIP_HIDDEN_MIN }, "the swipe did not page the viewer")
        repeat(2) { onNodeWithTag(VIEWER_DELETE).performClick() }
        frames(DUST_MS + SETTLED_MS)

        assertEquals(before - 1, post.ui.posts.size, "the paged-to post was not deleted")
        assertTrue(post.ui.posts.any { it.media == opened }, "the post the viewer was opened on was deleted instead")
        assertTrue(viewerUp(), "the viewer closed with the deleted post it was paged to")
    }
}

private const val THUMB_DP = 72
private const val FLIGHT = "flight"
private const val OPEN_FRAMES = 70
private const val PAGED_JOURNEY_FRAMES = 3 * OPEN_FRAMES
private const val VIEWER_CLOSE_FRAMES = 40
private const val VIEWER_CLOSE_MIN_FRAMES = 8
private const val NANOS_PER_MS = 1_000_000L
private const val CHIP_HIDDEN_MIN = 0.02f
private const val SWIPE_STEPS = 4
private const val SWIPE_PX = 75f
private const val PAGE_SWIPE_STEPS = 6
private const val PAGE_SWIPE_PX = 50f
private const val PAGE_CHECK_STEP = 30
private const val PAGE_FORWARD = -1f
