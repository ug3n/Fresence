package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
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
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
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
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.ui.room.NoMotion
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
import app.fresence.uikit.theme.Motion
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
private const val DELETE_PHOTO = "Delete photo"
private const val DELETE_CONFIRM = "Delete"
private const val CANCEL = "Cancel"
private const val CAMERA = "Camera"
private const val TILE_COLOR_TOLERANCE = 1f
private const val TILE_SHOWN_MIN = 0.02f
private const val TILE_FULL_MIN = 0.3f

@OptIn(ExperimentalTestApi::class)
class PostDustTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private lateinit var post: PostState
    private var layerShown by mutableStateOf(true)

    private fun ComposeUiTest.listOpen(sources: PhotoSources? = null) {
        setContent {
            MaterialTheme {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                post = remember { closing(PostState(agent, Sample.friends, clock, sources)) }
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
        runOnIdle { post.openPosts() }
        frames(SETTLED_MS)
    }

    private fun ComposeUiTest.detailOpen(onlyPost: Boolean = false, sources: PhotoSources? = null) {
        listOpen(sources)
        if (onlyPost) {
            runOnIdle { post.ui.posts.drop(1).forEach { post.delete(it.media) } }
            frames(SETTLED_MS)
            runOnIdle { post.openPosts() }
            frames(SETTLED_MS)
        }
        runOnIdle { post.open(post.ui.posts.first().media) }
        frames(SETTLED_MS)
        assertTrue(heroShown(), "the post detail did not show its photo")
    }

    private fun ComposeUiTest.frames(ms: Long, each: () -> Unit = {}) = repeat((ms / FRAME_MS).toInt()) {
        mainClock.advanceTimeBy(FRAME_MS)
        each()
    }

    private fun ComposeUiTest.dustShown() = onAllNodesWithTag(POST_DUST_TAG, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.heroShown() = onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true).fetchSemanticsNodes()
        .any { it.boundsInRoot.width > WINDOW_WIDTH * density.density / 2f }

    @Test
    fun aDeletedPostPhotoTurnsToDustAndTheDetailLeavesWithinTheExit() = runEagerOnMainClock {
        detailOpen()
        runOnIdle { post.delete(post.ui.posts.first().media) }
        var dusted = 0
        frames(DUST_MS) { if (dustShown()) dusted++ }
        frames(SETTLED_MS / 2)

        assertTrue(dusted > (DUST_MS / FRAME_MS) / 2, "the photo turned to dust on only $dusted frames of the exit")
        assertEquals(false, dustShown(), "the dust is still drawn after the exit")
        assertEquals(false, heroShown(), "the deleted post photo is still on screen after the exit")
    }

    @Test
    fun deletedPageKeepsConfirmRowWhileFading() = runEagerOnMainClock {
        detailOpen(onlyPost = true)
        onNodeWithText(DELETE_PHOTO).performClick()
        frames(SETTLED_MS)
        onNodeWithText(DELETE_CONFIRM).performClick()
        var confirmFrames = 0
        var quietFrames = 0
        frames(DUST_MS + FRAME_MS * 4) {
            if (textShown(CANCEL)) confirmFrames++
            if (textShown(DELETE_PHOTO)) quietFrames++
        }

        assertEquals(0, quietFrames, "the quiet Delete photo row showed on $quietFrames frames while the deleted page faded")
        assertTrue(confirmFrames >= (DUST_MS / FRAME_MS) * 9 / 10, "the Cancel | Delete row stayed on only $confirmFrames frames of the exit")
        assertEquals(false, textShown(CANCEL), "the Cancel | Delete row is still shown after the exit")
    }

    @Test
    fun theMenuContentOfAnEmptiedPostsPageStaysHiddenUntilTheDeletedPageRestHasFaded() = runEagerOnMainClock {
        detailOpen(onlyPost = true, sources = TwoSources)
        onNodeWithText(DELETE_PHOTO).performClick()
        frames(SETTLED_MS)
        onNodeWithText(DELETE_CONFIRM).performClick()
        val coverage = mutableListOf<Float>()
        frames(DUST_MS + SETTLED_MS / 2) { coverage += tileCoverage() }

        val restFadedFrame = (DUST_MS / Motion.DeletedRestFadeSpeed / FRAME_MS).toInt()
        val early = coverage.take(restFadedFrame - 1)
        assertTrue(early.all { it < TILE_SHOWN_MIN }, "the menu tile showed while the deleted page rest was still fading: $early")
        assertTrue(coverage.last() > TILE_FULL_MIN, "the menu tile never came in: ${coverage.takeLast(8)}")
    }

    private fun ComposeUiTest.textShown(text: String) = onAllNodesWithText(text, useUnmergedTree = true).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.tileCoverage(): Float {
        val tile = lightColorScheme().secondaryContainer
        val image = onNodeWithText(CAMERA).captureToImage().toPixelMap()
        var hits = 0
        for (x in 0 until image.width) for (y in 0 until image.height) if (oklabDistance(image[x, y], tile) < TILE_COLOR_TOLERANCE) hits++
        return hits / (image.width * image.height).toFloat()
    }

    private object TwoSources : PhotoSources {
        override val sources = listOf(PhotoSource.CAMERA, PhotoSource.GALLERY)

        override suspend fun pick(source: PhotoSource): String? = null
    }

    @Test
    fun atScaleZeroADeletedPostLeavesInAFrameWithoutDust() = runEagerOnMainClock(effectContext = NoMotion) {
        detailOpen()
        runOnIdle { post.delete(post.ui.posts.first().media) }
        var dusted = false
        frames(FRAME_MS * 3) { dusted = dusted || dustShown() }

        assertEquals(false, dusted, "dust was drawn at animation scale 0")
        assertEquals(false, heroShown(), "the deleted post photo is still on screen at animation scale 0")
    }

    private fun ComposeUiTest.thumbNodes() = onAllNodesWithTag(POST_THUMB_TAG, useUnmergedTree = true)

    private fun ComposeUiTest.rowIndexes() = thumbNodes().fetchSemanticsNodes().withIndex()
        .filter { it.value.boundsInRoot.width.toInt() == (ROW_THUMB_DP * density.density).toInt() }.map { it.index }

    private fun ComposeUiTest.rowRects() = thumbNodes().fetchSemanticsNodes().let { nodes -> rowIndexes().map { nodes[it].boundsInRoot } }

    private fun ComposeUiTest.tapRow(row: Int) = thumbNodes()[rowIndexes()[row]].performClick()

    private fun ComposeUiTest.heroIndex() = thumbNodes().fetchSemanticsNodes().indexOfFirst { it.boundsInRoot.width > ROW_THUMB_DP * density.density * 2 }

    private fun ComposeUiTest.heroRect() = thumbNodes().fetchSemanticsNodes().maxBy { it.boundsInRoot.width }.boundsInRoot

    private fun ComposeUiTest.tapHero() = thumbNodes()[heroIndex()].performClick()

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
    fun aPostOpenedFromItsRowIsDrawnOnceWhileItFliesToTheViewer() = runEagerOnMainClock {
        listOpen()
        val row = rowRects().first()
        val trace = fly(OPEN_FRAMES, row) { if (it == 0) tapRow(0) }
        trace.assertDrawnOnce("posts open", row, FLIGHT, row)
    }

    @Test
    fun aPagedPhotoNeverShowsAtTheOldRectBeforeTheThumbOfItsPostReturns() = runEagerOnMainClock {
        listOpen()
        postSecond()
        val rows = rowRects()
        val paging = Paging(PAGE_BACK)
        val trace = fly(PAGED_JOURNEY_FRAMES, rows.first()) {
            if (it == 0) tapRow(0)
            if (it >= OPEN_FRAMES && it < 2 * OPEN_FRAMES) pageStep(it - OPEN_FRAMES, paging)
            if (it == 2 * OPEN_FRAMES) closeViewer()
        }
        rows.drop(1).forEachIndexed { i, other -> trace.assertDrawnOnce("paged photo ${i + 1} at the old rect", rows.first(), FLIGHT, other) }
    }

    @Test
    fun aPostDeletedFromTheViewerLeavesNoCopyOfItsPhotoAtItsRow() = runEagerOnMainClock {
        listOpen()
        val row = rowRects().first()
        val trace = fly(PAGED_JOURNEY_FRAMES, row) {
            when (it) {
                0 -> tapRow(0)
                OPEN_FRAMES -> onNodeWithContentDescription(DELETE_PHOTO).performClick()
                OPEN_FRAMES + CONFIRM_GAP_FRAMES -> onNodeWithTag(VIEWER_DELETE).performClick()
            }
        }
        trace.assertDrawnOnce("posts delete", row, FLIGHT, row)
    }

    @Test
    fun theViewerOfADeletedOwnPostFliesBackBeforeThePostLeavesInsteadOfVanishingInOneFrame() = runEagerOnMainClock {
        listOpen()
        runOnIdle { post.ui.posts.drop(1).forEach { post.delete(it.media) } }
        frames(SETTLED_MS)
        val deleted = post.ui.posts.first().media
        tapRow(0)
        frames(FRAME_MS * OPEN_FRAMES)
        onNodeWithContentDescription(DELETE_PHOTO).performClick()
        frames(FRAME_MS * CONFIRM_GAP_FRAMES)
        onNodeWithTag(VIEWER_DELETE).performClick()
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
        listOpen()
        runOnIdle { post.ui.posts.drop(1).forEach { post.delete(it.media) } }
        frames(SETTLED_MS)
        val deleted = post.ui.posts.first().media
        tapRow(0)
        frames(FRAME_MS * OPEN_FRAMES)
        onNodeWithContentDescription(DELETE_PHOTO).performClick()
        frames(FRAME_MS * CONFIRM_GAP_FRAMES)
        onNodeWithTag(VIEWER_DELETE).performClick()
        frames(FRAME_MS)
        assertTrue(agent.model.value.media.items.values.flatten().any { it.ref.id == deleted }, "the delete did not wait for the viewer")

        layerShown = false
        frames(SETTLED_MS)

        assertTrue(agent.model.value.media.items.values.flatten().none { it.ref.id == deleted }, "the post stayed after the layer left mid-close")
    }

    @Test
    fun aPostOpenedFromTheDetailHeroRightAfterTheRowTransitionLandsBackOnTheHeroWhereItRests() = runEagerOnMainClock {
        listOpen()
        val row = rowRects().first()
        var tapped = false
        var lastHero: Rect? = null
        val trace = fly(PAGED_JOURNEY_FRAMES, row) {
            if (it == 0) post.open(post.ui.posts.first().media)
            if (!tapped && it > 0 && heroIndex() >= 0) {
                val now = heroRect()
                if (now == lastHero) {
                    tapped = true
                    tapHero()
                }
                lastHero = now
            }
            if (it == OPEN_FRAMES * 2) closeViewer()
        }
        assertTrue(tapped, "the detail hero never appeared")
        val hero = heroRect()
        val landed = trace.bounds.getValue(FLIGHT).last()!!
        assertTrue(
            kotlin.math.abs(landed.left - hero.left) <= LAND_SLACK_PX && kotlin.math.abs(landed.top - hero.top) <= LAND_SLACK_PX &&
                kotlin.math.abs(landed.right - hero.right) <= LAND_SLACK_PX && kotlin.math.abs(landed.bottom - hero.bottom) <= LAND_SLACK_PX,
            "the viewer opened mid transition landed at $landed, the hero rests at $hero",
        )
        trace.assertDrawnOnce("detail hero open", hero, FLIGHT, hero, trace.images.lastIndex)
    }

    @Test
    fun theHeroRegionNeverSwapsOnePhotoForAnotherInOneFrameWhenAPagedViewerClosesOverTheDetail() = runEagerOnMainClock {
        detailOpen()
        postSecond()
        val hero = heroRect()
        val paging = Paging(PAGE_FORWARD)
        val trace = fly(PAGED_JOURNEY_FRAMES, hero) {
            if (it == 0) tapHero()
            if (it >= OPEN_FRAMES && it < 2 * OPEN_FRAMES) pageStep(it - OPEN_FRAMES, paging)
            if (it == 2 * OPEN_FRAMES) closeViewer()
        }
        trace.assertNoPop("hero region on close", hero, window = 2 * OPEN_FRAMES..trace.images.lastIndex)
    }

    @Test
    fun theExpiryChipOfAPostHeroStaysHiddenUnderTheViewerAndFadesInAfterItLetsGo() = runEagerOnMainClock {
        detailOpen()
        val chip = onNode(hasContentDescription("left", substring = true), useUnmergedTree = true)
        val spot = chip.fetchSemanticsNode().boundsInRoot.let { Offset(it.left + CHIP_EDGE_PX, it.center.y) }
        val rest = onRoot().captureToImage().toPixelMap()
        fun ink(): Float {
            val now = onRoot().captureToImage().toPixelMap()
            return oklabDistance(now[spot.x.toInt(), spot.y.toInt()], rest[spot.x.toInt(), spot.y.toInt()])
        }
        tapHero()
        frames(SETTLED_MS)
        assertTrue(viewerUp(), "the viewer did not open from the hero")
        closeViewer()
        var released = false
        val landed = mutableListOf<Float>()
        frames(SETTLED_MS) {
            released = released || !viewerUp()
            if (released) landed += ink()
        }
        assertTrue(landed.isNotEmpty(), "the viewer never let go of the photo")
        assertTrue(landed.first() > CHIP_HIDDEN_MIN, "the expiry chip was already full on the frame the viewer let go of the photo: ${landed.take(4)}")
        assertTrue(landed.last() < CHIP_HIDDEN_MIN, "the expiry chip never reached its rest look: ${landed.takeLast(4)}")
    }

    @Test
    fun theBellOfANotifiedPostStaysHiddenWhileTheViewerHoldsItsPhotoAndFadesInAfterClose() = runEagerOnMainClock {
        detailOpen()
        runOnIdle { post.notify(post.ui.posts.first().media) }
        frames(SETTLED_MS)
        val bell = onNode(hasContentDescription(NOTIFIED, substring = true), useUnmergedTree = true)
        val spot = bell.fetchSemanticsNode().boundsInRoot.let { Offset(it.center.x, it.center.y) }
        val rest = onRoot().captureToImage().toPixelMap()
        fun ink(): Float {
            val now = onRoot().captureToImage().toPixelMap()
            return oklabDistance(now[spot.x.toInt(), spot.y.toInt()], rest[spot.x.toInt(), spot.y.toInt()])
        }
        tapHero()
        frames(SETTLED_MS)
        closeViewer()
        var released = false
        val landed = mutableListOf<Float>()
        frames(SETTLED_MS) {
            released = released || !viewerUp()
            if (released) landed += ink()
        }
        assertTrue(landed.isNotEmpty(), "the viewer never let go of the photo")
        assertTrue(landed.first() > CHIP_HIDDEN_MIN, "the bell was already full on the frame the viewer let go of the photo: ${landed.take(4)}")
        assertTrue(landed.last() < CHIP_HIDDEN_MIN, "the bell never reached its rest look: ${landed.takeLast(4)}")
    }

    @Test
    fun deletingThePostTheViewerPagedToKeepsTheViewerOpenOnTheRest() = runEagerOnMainClock {
        listOpen()
        postSecond()
        val opened = post.ui.posts.first().media
        val before = post.ui.posts.size
        tapRow(0)
        frames(FRAME_MS * OPEN_FRAMES)
        val at = Offset(WINDOW_WIDTH / 2f, WINDOW_HEIGHT / 3f)
        val beforePaging = centre()
        onRoot().performTouchInput { down(at) }
        frames(FRAME_MS)
        for (step in 1..PAGE_SWIPE_STEPS) {
            onRoot().performTouchInput { moveTo(at + Offset(PAGE_SWIPE_PX * step, 0f)) }
            frames(FRAME_MS)
        }
        onRoot().performTouchInput { up() }
        frames(SETTLED_MS)
        assertTrue(centre().zip(beforePaging).any { (a, b) -> oklabDistance(a, b) >= CHIP_HIDDEN_MIN }, "the swipe did not page the viewer")
        onNodeWithContentDescription(DELETE_PHOTO).performClick()
        frames(FRAME_MS * CONFIRM_GAP_FRAMES)
        onNodeWithTag(VIEWER_DELETE).performClick()
        frames(DUST_MS + SETTLED_MS)

        assertEquals(before - 1, post.ui.posts.size, "the paged-to post was not deleted")
        assertTrue(post.ui.posts.any { it.media == opened }, "the post the viewer was opened on was deleted instead")
        assertTrue(viewerUp(), "the viewer closed with the deleted post it was paged to")
    }

    @Test
    fun aPostDeletedFromTheViewerOverTheDetailTurnsToDustAndLeaves() = runEagerOnMainClock {
        detailOpen()
        tapHero()
        frames(SETTLED_MS)
        onNodeWithContentDescription(DELETE_PHOTO).performClick()
        frames(FRAME_MS * CONFIRM_GAP_FRAMES)
        onNodeWithTag(VIEWER_DELETE).performClick()
        var dusted = 0
        frames(DUST_MS + SETTLED_MS) { if (dustShown()) dusted++ }
        frames(SETTLED_MS / 2)

        assertTrue(dusted > (DUST_MS / FRAME_MS) / 2, "the photo deleted from the viewer turned to dust on only $dusted frames")
        assertEquals(false, dustShown(), "the dust is still drawn after the exit")
        assertEquals(false, heroShown(), "the post photo deleted from the viewer is still on screen after the exit")
    }
}

private const val ROW_THUMB_DP = 64
private const val FLIGHT = "flight"
private const val OPEN_FRAMES = 70
private const val PAGED_JOURNEY_FRAMES = 3 * OPEN_FRAMES
private const val CONFIRM_GAP_FRAMES = 20
private const val LAND_SLACK_PX = 3f
private const val VIEWER_CLOSE_FRAMES = 40
private const val VIEWER_CLOSE_MIN_FRAMES = 8
private const val NANOS_PER_MS = 1_000_000L
private const val CHIP_EDGE_PX = 6f
private const val CHIP_HIDDEN_MIN = 0.02f
private const val SWIPE_STEPS = 4
private const val SWIPE_PX = 75f
private const val PAGE_SWIPE_STEPS = 6
private const val PAGE_SWIPE_PX = 50f
private const val PAGE_CHECK_STEP = 30
private const val NOTIFIED = "Friends notified"
private const val PAGE_FORWARD = -1f
private const val PAGE_BACK = 1f
