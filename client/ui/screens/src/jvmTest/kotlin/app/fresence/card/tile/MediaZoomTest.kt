@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.doubleClick
import androidx.compose.ui.test.down
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.fresence.card.media.CLIP_GLYPH_TAG
import app.fresence.card.media.HostedViewer
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.ScreenBackdrop
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_SHARE
import app.fresence.media.MEDIA_ZOOM_TAG
import app.fresence.media.MediaZoomPose
import app.fresence.media.ViewerPhase
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.ui.room.NoMotion
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runSkikoComposeUiTest
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import org.jetbrains.skia.Paint
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.math.abs
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class MediaZoomTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private lateinit var screen: MediaScreen
    private lateinit var dir: File
    private lateinit var mediaFrame: Rect
    private var up by mutableStateOf(true)
    private var windowWidth by mutableFloatStateOf(1f)
    private val viewer get() = screen.opened.first()
    private val zoom get() = viewer.zoom
    private val lifecycleOwner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    @BeforeTest
    fun setUp() {
        val root = generateSequence(File(System.getProperty("user.dir"))) { it.parentFile }.first { File(it, "tools/build/gradle").isFile }
        dir = File(root, "unsynced/viewer-zoom").apply { mkdirs() }
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context).fetcherCoroutineContext(Dispatchers.Unconfined).decoderCoroutineContext(Dispatchers.Unconfined).build()
        }
    }

    @AfterTest
    fun tearDown() = SingletonImageLoader.reset()

    private fun ComposeUiTest.open(clip: Boolean = false, landed: Boolean = true, clipFirst: Boolean = false) {
        val file = File(dir, "grid.png")
        Surface.makeRasterN32Premul(400, 300).use { surface ->
            surface.canvas.clear(0xFF43A047.toInt())
            val paint = Paint()
            repeat(4) { x ->
                repeat(3) { y ->
                    paint.color = if ((x + y) % 2 == 0) 0xFF1E88E5.toInt() else 0xFFFDD835.toInt()
                    surface.canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(x * 100f + 4f, y * 100f + 4f, 92f, 92f), paint)
                }
            }
            file.writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
            paint.close()
        }
        val items = if (clipFirst) {
            listOf(clipOf("a", start + 1.hours).toReel("a.mp4"), photoOf("b", start + 1.hours).toShot(file.path))
        } else if (clip) {
            listOf(clipOf("a", start + 1.hours).toReel("a.mp4"), clipOf("b", start + 1.hours).toReel("b.mp4"))
        } else {
            listOf(photoOf("a", start + 1.hours).toShot(file.path), photoOf("b", start + 1.hours).toShot(file.path))
        }
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides lifecycleOwner) {
                TileTime(start, *LocalCardAmbient providesWithMedia CardAmbient(FakeClipDecoder(playhead = 5.seconds, length = 20.seconds))) {
                    MaterialTheme {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(windowWidth).background(Color.Black)) {
                            MediaScreenLayout {
                                screen = checkNotNull(LocalMediaScreen.current)
                                if (up) {
                                    HostedViewer(
                                        TileSeries(items, emptySet(), onShare = {
                                        }),
                                        0,
                                        Rect(40f, 40f, 120f, 100f),
                                        {},
                                        { up = false },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        if (!landed) {
            repeat(4) { mainClock.advanceTimeByFrame() }
            return
        }
        settle()
        assertTrue(viewer.phase is ViewerPhase.Open)
        mediaFrame = onNodeWithTag(MEDIA_ZOOM_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
    }

    private fun ComposeUiTest.settle() {
        mainClock.advanceTimeBy(1000)
        waitForIdle()
    }

    private fun frame(): Rect = mediaFrame

    private fun ComposeUiTest.pinch(factor: Float, at: Offset = frame().center, release: Boolean = true) {
        onRoot().performTouchInput {
            down(0, at - Offset(40f, 0f))
            down(1, at + Offset(40f, 0f))
        }
        mainClock.advanceTimeByFrame()
        repeat(10) { i ->
            val distance = 40f * (1f + (factor - 1f) * (i + 1) / 10)
            onRoot().performTouchInput {
                moveTo(0, at - Offset(distance, 0f), delayMillis = 16)
                moveTo(1, at + Offset(distance, 0f), delayMillis = 0)
            }
            mainClock.advanceTimeByFrame()
        }
        if (release) {
            onRoot().performTouchInput {
                up(0)
                up(1)
            }
            settle()
        }
    }

    private fun ComposeUiTest.step(by: Int) {
        onNode(
            SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions),
            useUnmergedTree = true,
        ).fetchSemanticsNode().config[SemanticsActions.CustomActions][
            if (by >
                0
            ) {
                0
            } else {
                1
            },
        ].action()
    }

    private fun ComposeUiTest.doubleTap(at: Offset = frame().center) {
        onRoot().performTouchInput { doubleClick(at) }
        settle()
    }

    private fun ComposeUiTest.shot(name: String) {
        val bitmap = onRoot().captureToImage().asSkiaBitmap()
        Image.makeFromBitmap(bitmap).use { File(dir, "$name.png").writeBytes(it.encodeToData(EncodedImageFormat.PNG)!!.bytes) }
    }

    @Test
    fun aPinchZoomsThePhotoAroundTheFingers() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        shot("rest")
        val at = frame().center + Offset(35f, 15f)
        val before = onRoot().captureToImage().toPixelMap()[at.x.toInt(), at.y.toInt()]
        pinch(2f, at)
        assertEquals(2f, zoom.pose.scale, 0.02f)
        assertEquals(-35f, zoom.pose.offset.x, 1f)
        val after = onRoot().captureToImage().toPixelMap()[at.x.toInt(), at.y.toInt()]
        assertEquals(before, after, "the photo point under the fingers stays there")
        shot("pinch")
    }

    @Test
    fun aZoomedPhotoPansInsteadOfPagingOrDismissing() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        pinch(3.4f)
        onRoot().performTouchInput { swipe(frame().center, frame().center + Offset(70f, 80f), 300) }
        settle()
        assertEquals(0, viewer.screenPager!!.settledPage)
        assertEquals(0f, viewer.screenPager!!.currentPageOffsetFraction)
        assertTrue(viewer.phase is ViewerPhase.Open)
        assertTrue(zoom.pose.offset.x > 40f && zoom.pose.offset.y > 50f, "one finger pans: ${zoom.pose}")
    }

    @Test
    fun aSwipeOnASlightlyZoomedPhotoStillPages() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        pinch(1.15f)
        onRoot().performTouchInput { swipe(Offset(frame().right - 20f, frame().center.y), Offset(20f, frame().center.y), 300) }
        settle()
        assertEquals(1, viewer.screenPager!!.settledPage)
        assertEquals(1f, zoom.pose.scale, "the next photo opens at rest")
    }

    @Test
    fun aDragPastTheEdgeOfAZoomedPhotoCarriesItAlongUnchanged() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        pinch(1.15f)
        val finger = Offset(frame().right - 20f, frame().center.y)
        onRoot().performTouchInput { down(finger) }
        repeat(10) { i ->
            onRoot().performTouchInput { moveTo(finger - Offset(20f * (i + 1), 0f), delayMillis = 50) }
            mainClock.advanceTimeByFrame()
        }
        shot("zoomed-paging")
        assertTrue(viewer.screenPager!!.currentPageOffsetFraction > 0f, "the page follows the finger past the photo's edge")
        assertEquals(1.15f, zoom.pose.scale, 0.02f, "the photo loses its zoom under the finger")
        onRoot().performTouchInput {
            moveTo(finger - Offset(60f, 0f), delayMillis = 400)
            up()
        }
        settle()
        assertEquals(0, viewer.screenPager!!.settledPage)
        assertEquals(1.15f, zoom.pose.scale, 0.02f, "a drag taken back keeps the zoom")
    }

    @Test
    fun aZoomedPhotoKeepsItsSizeWhileItSlidesOffAfterTheRelease() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        pinch(1.6f)
        fun photoHeight() = onRoot().captureToImage().toPixelMap().let { map -> (0 until map.height).count { map[2, it] != ScreenBackdrop } }
        val zoomed = photoHeight()
        onRoot().performTouchInput { swipe(Offset(frame().right - 20f, frame().center.y), Offset(20f, frame().center.y), 150) }
        val pager = viewer.screenPager!!
        val corner = with(density) { 21.dp.toPx() }
        val cuts = mutableListOf<Int>()
        val sliding = List(40) {
            mainClock.advanceTimeByFrame()
            if (pager.currentPage + pager.currentPageOffsetFraction >= 0.85f) return@List null
            val map = onRoot().captureToImage().toPixelMap()
            val top = (0 until map.height).first { map[2, it] != ScreenBackdrop }
            val edge = (2 until map.width).takeWhile { map[it, map.height / 2] != ScreenBackdrop }.last()
            cuts += edge - (2..edge).last { map[it, top] != ScreenBackdrop }
            photoHeight()
        }.filterNotNull()
        assertTrue(sliding.isNotEmpty(), "the photo was never caught on its way off")
        assertTrue(sliding.all { it >= zoomed - 2 }, "the leaving photo shrinks in mid-slide from $zoomed: $sliding")
        assertTrue(cuts.all { it < corner }, "the leaving photo's corner grows with its zoom: $cuts")
    }

    @Test
    fun aZoomedPhotoCaughtOnItsWayOffAndTakenBackKeepsItsZoom() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        pinch(1.6f)
        val finger = Offset(frame().right - 20f, frame().center.y)
        onRoot().performTouchInput { swipe(finger, Offset(20f, finger.y), 150) }
        repeat(3) { mainClock.advanceTimeByFrame() }
        onRoot().performTouchInput { swipe(Offset(20f, finger.y), finger, 150) }
        settle()
        assertEquals(0, viewer.screenPager!!.settledPage)
        assertEquals(1.6f, zoom.pose.scale, 0.02f, "the photo comes back unzoomed")
    }

    @Test
    fun aDragBackFromTheNextPageReturnsToPanningThePhoto() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        pinch(1.6f)
        val finger = Offset(frame().right - 20f, frame().center.y)
        fun drag(by: Float) {
            onRoot().performTouchInput { moveTo(finger + Offset(by, 0f), delayMillis = 50) }
            mainClock.advanceTimeByFrame()
        }
        onRoot().performTouchInput { down(finger) }
        drag(-25f)
        drag(-50f)
        val onTheWayOut = zoom.pose.offset.x
        (3..10).forEach { drag(-25f * it) }
        val atEdge = zoom.pose.offset.x
        (9 downTo 2).forEach { drag(-25f * it) }
        assertEquals(0f, viewer.screenPager!!.currentPageOffsetFraction, "the page is back in place")
        assertTrue(zoom.pose.offset.x > atEdge + 20f, "the photo pans back under the finger: $atEdge then ${zoom.pose}")
        assertEquals(onTheWayOut, zoom.pose.offset.x, 1f, "the same finger position shows another part of the photo")
        onRoot().performTouchInput { up() }
    }

    @Test
    fun aFingerLeftFromAPinchStillRubberBandsAtTheEdge() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        pinch(1.6f)
        val at = frame().center
        onRoot().performTouchInput { down(0, at) }
        onRoot().performTouchInput { moveTo(0, at - Offset(30f, 0f), delayMillis = 50) }
        onRoot().performTouchInput { down(1, at + Offset(60f, 0f)) }
        mainClock.advanceTimeByFrame()
        onRoot().performTouchInput { up(1) }
        repeat(10) { i ->
            onRoot().performTouchInput { moveTo(0, at - Offset(30f + 25f * (i + 1), 0f), delayMillis = 50) }
            mainClock.advanceTimeByFrame()
        }
        val edge = frame().width * (zoom.pose.scale - 1f) / 2f
        assertTrue(zoom.pose.offset.x < -edge - 5f, "the photo stops dead at its edge: ${zoom.pose}, edge $edge")
        assertEquals(0f, viewer.screenPager!!.currentPageOffsetFraction)
        onRoot().performTouchInput { up(0) }
    }

    @Test
    fun aDoubleTapZoomsAPhotoAndASecondTapZoomsBack() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        doubleTap(frame().center + Offset(30f, 0f))
        assertEquals(2.5f, zoom.pose.scale)
        assertEquals(-45f, zoom.pose.offset.x, 1f)
        shot("double-tap")
        doubleTap()
        assertEquals(MediaZoomPose(), zoom.pose)
    }

    @Test
    fun aZoomedPhotoTakesTheWholeWindowAndTheControlsLeaveIt() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        val rest = onRoot().captureToImage().toPixelMap()
        val under = Offset(frame().center.x, frame().bottom + 60f)
        val header = Offset(frame().center.x, 4f)
        val buttons = Offset(4f, PhoneWindow.height - 60f)
        doubleTap(frame().topLeft + Offset(4f, frame().height / 2))
        shot("zoomed-past-frame")
        val zoomed = onRoot().captureToImage().toPixelMap()
        fun changed(at: Offset) = zoomed[at.x.toInt(), at.y.toInt()] != rest[at.x.toInt(), at.y.toInt()]
        assertEquals(0f, frame().left, "the photo at rest leaves a margin at its left")
        assertEquals(PhoneWindow.width, frame().right, "the photo at rest leaves a margin at its right")
        assertTrue(changed(under), "the space under the frame stays empty")
        assertTrue(changed(header), "the space of the header stays empty")
        assertTrue(changed(buttons), "the space of the buttons stays empty")
        onNodeWithTag(VIEWER_CLOSE).assertIsNotDisplayed()
        doubleTap()
        onNodeWithTag(VIEWER_CLOSE).assertIsDisplayed()
    }

    @Test
    fun aPhotoPinchedSmallerThanItsFrameLeavesNoSecondCopyUnderIt() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        pinch(0.5f, release = false)
        assertTrue(zoom.pose.scale < 0.9f, "${zoom.pose}")
        shot("pinched-small")
        val at = Offset(frame().left + 8f, frame().center.y)
        val drawn = onRoot().captureToImage().toPixelMap()[at.x.toInt(), at.y.toInt()]
        assertEquals(ScreenBackdrop, drawn, "a still of the photo shows around the shrunk one")
    }

    @Test
    fun aZoomedPhotoReachesDownToItsButtonsWithoutAClipMeter() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        val buttons = onNodeWithTag(VIEWER_SHARE, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val at = Offset(frame().center.x, buttons.top - with(density) { 32.dp.toPx() })
        val rest = onRoot().captureToImage().toPixelMap()
        doubleTap()
        shot("zoomed-to-buttons")
        val zoomed = onRoot().captureToImage().toPixelMap()
        assertTrue(zoomed[at.x.toInt(), at.y.toInt()] != rest[at.x.toInt(), at.y.toInt()], "the photo is cut well above the buttons")
    }

    @Test
    fun aPhotoPagedToFromAClipPansDownToItsButtons() = runSkikoComposeUiTest(PhoneWindow) {
        open(clipFirst = true)
        step(1)
        settle()
        mediaFrame = onAllNodesWithTag(MEDIA_ZOOM_TAG, useUnmergedTree = true).fetchSemanticsNodes().single().boundsInRoot
        pinch(4f)
        onRoot().performTouchInput { swipe(frame().center, frame().center - Offset(0f, 900f), 300) }
        settle()
        val buttons = onNodeWithTag(VIEWER_SHARE, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val at = Offset(frame().center.x, buttons.top - with(density) { 32.dp.toPx() })
        assertTrue(onRoot().captureToImage().toPixelMap()[at.x.toInt(), at.y.toInt()] != ScreenBackdrop, "a gap under the panned photo")
    }

    @Test
    fun aTapOnAClipStillPausesAtOnceAndDoesNotDoubleTapZoom() = runSkikoComposeUiTest(PhoneWindow) {
        open(clip = true)
        val stage = onNode(SemanticsMatcher.keyIsDefined(SemanticsActions.CustomActions), useUnmergedTree = true)
        fun paused() = stage.fetchSemanticsNode().config[SemanticsActions.OnClick].label == "Play"
        assertFalse(paused())
        onRoot().performTouchInput { click(frame().center) }
        mainClock.advanceTimeByFrame()
        assertTrue(paused(), "a single frame after the tap, before the double tap timeout")
        onRoot().performTouchInput { click(frame().center) }
        mainClock.advanceTimeByFrame()
        assertFalse(paused())
        assertEquals(MediaZoomPose(), zoom.pose)
        pinch(2f)
        assertEquals(2f, zoom.pose.scale, 0.02f)
    }

    @Test
    fun aPausedClipsGlyphStaysUnscaledWhileTheClipZooms() = runSkikoComposeUiTest(PhoneWindow) {
        open(clip = true)
        onRoot().performTouchInput { click(frame().center) }
        settle()
        val before = onNodeWithTag(CLIP_GLYPH_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        pinch(2f)
        val after = onNodeWithTag(CLIP_GLYPH_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        assertEquals(before, after, "the play glyph keeps its size and center while the clip zooms")
    }

    @Test
    fun aPinchInAtRestStillClosesTheViewer() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        val zoom = zoom
        pinch(0.7f)
        assertFalse(up)
        assertEquals(MediaZoomPose(), zoom.pose)
    }

    @Test
    fun pinchingBackFromZoomOnlyZoomsOut() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        pinch(2f)
        pinch(0.3f)
        assertTrue(up && viewer.phase is ViewerPhase.Open)
        assertEquals(MediaZoomPose(), zoom.pose)
    }

    @Test
    fun steppingAwayResetsTheZoomBeforeThePageMoves() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        doubleTap()
        step(1)
        assertEquals(MediaZoomPose(), zoom.pose)
        settle()
        assertEquals(1, viewer.screenPager!!.settledPage)
        step(-1)
        settle()
        assertEquals(MediaZoomPose(), zoom.pose)
    }

    @Test
    fun closingAZoomedPhotoZoomsOutSmoothlyBeforeTheCloseFlight() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        doubleTap()
        val zoom = zoom
        val viewer = viewer
        onRoot().performTouchInput { click(Offset(width / 2f, height - 100f)) }
        settle()
        assertEquals(2.5f, zoom.pose.scale, "a tap brings the controls back and leaves the zoom")
        onNodeWithTag(VIEWER_CLOSE).assertIsDisplayed()
        onNodeWithTag(VIEWER_CLOSE).performClick()
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertTrue(zoom.pose.scale in 1.01f..2.49f, "the zoom eases out instead of snapping to 1x: ${zoom.pose}")
        assertTrue(viewer.phase is ViewerPhase.Closing, "the zoom out is the first segment of the close")
        settle()
        settle()
        assertEquals(MediaZoomPose(), zoom.pose)
        assertFalse(up)
    }

    @Test
    fun aPinchDuringTheOpenFlightDoesNotZoomInsideTheFlightsClip() = runSkikoComposeUiTest(PhoneWindow) {
        open(landed = false)
        val at = Offset(PhoneWindow.width / 2f, PhoneWindow.height / 2f)
        onRoot().performTouchInput {
            down(0, at - Offset(40f, 0f))
            down(1, at + Offset(40f, 0f))
        }
        mainClock.advanceTimeByFrame()
        repeat(3) { i ->
            onRoot().performTouchInput {
                moveTo(0, at - Offset(60f + 20f * i, 0f), delayMillis = 16)
                moveTo(1, at + Offset(60f + 20f * i, 0f), delayMillis = 0)
            }
            mainClock.advanceTimeByFrame()
        }
        assertTrue(screen.flying, "the open flight is still in the air")
        assertEquals(1f, zoom.pose.scale, "the flight clips the media to its frame, so a zoom there snaps wider when it lands")
    }

    @Test
    fun overzoomAndPanPastTheEdgeRubberBandThenSettleWithinBounds() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        pinch(7f, release = false)
        assertTrue(zoom.pose.scale > 4f && zoom.pose.scale < 7f)
        onRoot().performTouchInput {
            up(0)
            up(1)
        }
        settle()
        assertEquals(4f, zoom.pose.scale)
        onRoot().performTouchInput {
            down(frame().center)
            moveTo(frame().center + Offset(1500f, 1500f), delayMillis = 200)
        }
        mainClock.advanceTimeByFrame()
        val pulled = zoom.pose.offset
        assertTrue(pulled.x > 540f && pulled.x < 1500f)
        onRoot().performTouchInput { up() }
        settle()
        assertTrue(abs(zoom.pose.offset.x) <= 540.01f && abs(zoom.pose.offset.y) <= 369.01f)
    }

    @Test
    fun aTapInterruptingTheOverzoomReturnStillSettlesToFourTimes() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        pinch(7f, release = false)
        onRoot().performTouchInput {
            up(0)
            up(1)
        }
        mainClock.advanceTimeByFrame()
        assertTrue(zoom.pose.scale > 4f)
        onRoot().performTouchInput { click(frame().center) }
        settle()
        assertEquals(4f, zoom.pose.scale)
        assertFalse(zoom.running)
    }

    @Test
    fun aPinchTakingOverADismissKeepsTheMediaUnderTheFingers() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        val first = frame().center - Offset(40f, 0f)
        onRoot().performTouchInput {
            down(0, first)
            moveTo(0, first + Offset(0f, 20f), delayMillis = 16)
        }
        mainClock.advanceTimeByFrame()
        onRoot().performTouchInput { moveTo(0, first + Offset(0f, 100f), delayMillis = 16) }
        mainClock.advanceTimeByFrame()
        val drawn = onNodeWithTag(MEDIA_ZOOM_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        val left = first + Offset(0f, 100f)
        val right = drawn * 2f - left
        onRoot().performTouchInput { down(1, right) }
        mainClock.advanceTimeByFrame()
        repeat(10) { i ->
            val factor = 1f + (i + 1) / 10f
            onRoot().performTouchInput {
                moveTo(0, drawn + (left - drawn) * factor, delayMillis = 16)
                moveTo(1, drawn + (right - drawn) * factor, delayMillis = 0)
            }
            mainClock.advanceTimeByFrame()
        }
        assertEquals(2f, zoom.pose.scale, 0.02f)
        assertTrue(zoom.pose.offset.getDistance() < 1f, "a centered pinch on the dismissed media keeps its center: ${zoom.pose}")
        onRoot().performTouchInput {
            up(0)
            up(1)
        }
        settle()
        assertEquals(0f, viewer.screenPager!!.currentPageOffsetFraction)
    }

    @Test
    fun doubleTapZoomFinishesWithAnimationsDisabled() = runSkikoComposeUiTest(PhoneWindow, effectContext = NoMotion) {
        open()
        doubleTap()
        assertEquals(2.5f, zoom.pose.scale)
        assertFalse(zoom.running)
    }

    @Test
    fun aPinchHeldThroughAPageStepDoesNotBringTheOldZoomBack() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        val at = frame().center
        pinch(2f, at, release = false)
        assertTrue(zoom.pose.scale > 1.5f)
        step(1)
        repeat(3) { i ->
            onRoot().performTouchInput {
                moveTo(0, at - Offset(80f, 0f) + Offset(0f, 4f * (i + 1)), delayMillis = 16)
                moveTo(1, at + Offset(80f, 0f) + Offset(0f, 4f * (i + 1)), delayMillis = 0)
            }
            mainClock.advanceTimeByFrame()
        }
        assertEquals(1f, zoom.pose.scale, 0.01f)
        onRoot().performTouchInput {
            up(0)
            up(1)
        }
        settle()
        assertEquals(1f, zoom.pose.scale, 0.01f)
    }

    @Test
    fun aShrinkingWindowKeepsTheZoomedPhotoWithinItsEdges() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        val wide = frame().width
        doubleTap(frame().topLeft + Offset(20f, frame().height / 2))
        assertTrue(zoom.pose.offset.x > wide * 0.6f)
        windowWidth = 0.5f
        settle()
        val narrow = onNodeWithTag(MEDIA_ZOOM_TAG, useUnmergedTree = true).fetchSemanticsNode().layoutInfo.width.toFloat()
        assertTrue(narrow < wide * 0.75f, "frame $narrow did not shrink from $wide")
        assertTrue(abs(zoom.pose.offset.x) <= narrow * (zoom.pose.scale - 1f) / 2f + 1f, "offset ${zoom.pose.offset.x} past the edge of a $narrow wide frame")
    }

    @Test
    fun aLoneTapDuringTheZoomInSettleDoesNotFreezeItInBetween() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        onRoot().performTouchInput { doubleClick(frame().center) }
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertTrue(zoom.running && zoom.pose.scale in 1.01f..2.49f, "the settle is mid-way: ${zoom.pose}")
        onRoot().performTouchInput { click(frame().center) }
        settle()
        assertEquals(2.5f, zoom.pose.scale)
        assertFalse(zoom.running)
    }

    @Test
    fun aDoubleTapDuringTheZoomOutSettleZoomsBackInInsteadOfStoppingInBetween() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        doubleTap()
        onRoot().performTouchInput { doubleClick(frame().center) }
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertTrue(zoom.running && zoom.pose.scale in 1.01f..2.49f, "the settle is mid-way: ${zoom.pose}")
        onRoot().performTouchInput { doubleClick(frame().center) }
        settle()
        assertEquals(2.5f, zoom.pose.scale)
    }

    @Test
    fun aSlowFirstTapStillCountsForADoubleTap() = runSkikoComposeUiTest(PhoneWindow) {
        open()
        val at = frame().center
        onRoot().performTouchInput {
            down(at)
            advanceEventTime(240)
            up()
            advanceEventTime(120)
            down(at)
            up()
        }
        settle()
        assertEquals(2.5f, zoom.pose.scale)
    }
}
