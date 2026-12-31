package app.fresence.ui.media.capture

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.demo.DEMO_START
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runOnMainClock
import app.fresence.uikit.LocalNow
import app.fresence.uikit.captureToImage
import fresence.media.v1.Kind
import okio.ByteString.Companion.encodeUtf8
import kotlin.math.abs
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SETTLED_MS = 1500L
private const val FLIGHT_FRAMES = 60

// No cut: the whole travel of the crop takes many frames.
private const val LARGEST_STEP = 0.2f
private const val PLAYER_TAG = "whole-player-"

private val TallSize = Size(40f, 120f)

private fun tallPicture() = ImageBitmap(TallSize.width.toInt(), TallSize.height.toInt()).also {
    Canvas(it).drawRect(Rect(Offset.Zero, TallSize), Paint().apply { color = Color.Magenta })
}

// What the last draw of a flying picture left to see.
private data class Seen(val part: Float, val size: Size)

@OptIn(ExperimentalTestApi::class)
class CaptureWholeTest : MainClockTest() {
    private val geometry = CaptureGeometry(DpSize(390.dp, 844.dp), 24.dp, zoom = 1f..2f, lenses = 2)
    private val opened = PageGeometry(geometry, rooms = 0)
    private val rest = CaptureState(RoomId("friends".encodeUtf8()), CaptureStage.Rest)
    private val looking = rest.copy(stage = CaptureStage.Looking)
    private var state by mutableStateOf(rest)
    private var page by mutableStateOf(CapturePage())
    private val decoded = mutableStateMapOf<Any, ImageBitmap>()
    private val seen = mutableMapOf<Any, Seen>()
    private val bitmap = tallPicture()
    private val posts = (1L..4L).map { shot(it) }

    private fun shot(key: Long): StripItem = StripItem.Shot(
        CaptureShot(ShotKey(key), Kind.KIND_PHOTO, null, setOf(rest.room), DEMO_START, ShotPhase.Posted(MediaId("m$key".encodeUtf8()))),
    )

    private val player: ShotPlayer = { item, _, modifier -> Box(modifier.testTag("$PLAYER_TAG${item.id}")) }

    private fun recording(id: Any, scale: ContentScale) = object : ContentScale {
        override fun computeScaleFactor(srcSize: Size, dstSize: Size) = scale.computeScaleFactor(srcSize, dstSize).also {
            val wide = srcSize.width * it.scaleX
            val tall = srcSize.height * it.scaleY
            val visible = Size(min(dstSize.width, wide), min(dstSize.height, tall))
            seen[id] = Seen(visible.width / wide * (visible.height / tall), visible)
        }
    }

    private fun ComposeUiTest.show(vararg cached: Long = longArrayOf(1, 2, 3, 4)) {
        mainClock.autoAdvance = false
        cached.forEach { decoded[ShotKey(it)] = bitmap }
        page = CapturePage(player = player)
        setContent {
            MaterialTheme {
                CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
                    Box(Modifier.size(390.dp, 844.dp)) {
                        CaptureTiles(
                            state,
                            CaptureShotsUi(posts, posts.size),
                            geometry,
                            CaptureMeter(),
                            listOf(1f, 2f),
                            "Friends",
                            CaptureActions(),
                            picture = { item, modifier -> TestPicture(this, item.id, modifier) },
                            preview = { Box(it.background(Color.Green)) },
                            page = page,
                        )
                    }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLED_MS)
    }

    @Composable
    private fun TestPicture(whole: WholeShot?, id: Any, modifier: Modifier = Modifier) {
        val flying = whole != null
        Box(modifier.background(Color.Gray)) {
            val picture = decoded[id] ?: return@Box
            if (flying) DisposableEffect(id) { onDispose { seen.remove(id) } }
            WholePicture(whole, TallSize, Modifier.fillMaxSize()) { placed, scale ->
                val drawn = if (flying && scale != ContentScale.Crop) recording(id, scale) else scale
                Image(picture, null, placed, contentScale = drawn)
            }
        }
    }

    private fun ComposeUiTest.frames(count: Int, key: Long = 1, each: (Int) -> Unit = {}): List<Seen> = buildList {
        repeat(count) { frame ->
            each(frame)
            mainClock.advanceTimeByFrame()
            onRoot().captureToImage()
            seen[ShotKey(key)]?.let(::add)
        }
    }

    private fun ComposeUiTest.open() {
        state = looking
        mainClock.advanceTimeBy(SETTLED_MS)
        onRoot().captureToImage()
    }

    private fun ComposeUiTest.choose(key: Long) {
        page = CapturePage(chosen = ShotKey(key), player = player)
    }

    private fun List<Seen>.assertNoCut() {
        val steps = zipWithNext { from, to -> abs(to.part - from.part) }
        assertTrue(steps.isNotEmpty() && steps.max() <= LARGEST_STEP, "the crop cuts: ${map { it.part }}")
    }

    private fun Seen.assertWhole() = assertEquals(1f, part, 0.01f, "the picture is not whole: $this")

    private fun ComposeUiTest.playerBounds(key: Long) = onNodeWithTag("$PLAYER_TAG${ShotKey(key)}", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.pixels(box: DpRect) = with(density) { Rect(box.left.toPx(), box.top.toPx(), box.right.toPx(), box.bottom.toPx()) }

    private fun ComposeUiTest.assertPlayerOnPicture(key: Long, picture: Seen) {
        val bounds = playerBounds(key)
        val off = maxOf(abs(bounds.width - picture.size.width), abs(bounds.height - picture.size.height))
        assertTrue(off <= 1.5f, "the player $bounds is not the picture ${picture.size}")
    }

    @Test
    fun theThumbnailOpensIntoTheWholePictureAndBackWithoutACut() = runOnMainClock {
        show()
        val thumbnail = frames(1).single()
        assertEquals(1f / 3f, thumbnail.part, 0.01f, "the thumbnail is not a cropped square")
        val opening = frames(FLIGHT_FRAMES) { if (it == 0) state = looking }
        (listOf(thumbnail) + opening).assertNoCut()
        opening.last().assertWhole()
        val closing = frames(FLIGHT_FRAMES) { if (it == 0) state = rest }
        (listOf(opening.last()) + closing).assertNoCut()
        assertEquals(1f / 3f, closing.last().part, 0.01f, "the thumbnail stays whole")
    }

    @Test
    fun aPageClosedOrReopenedMidFlightDoesNotCutTheCrop() = runOnMainClock {
        show()
        val trace = frames(FLIGHT_FRAMES * 2) {
            if (it == 0 || it == 12) state = looking
            if (it == 6 || it == 18) state = rest
        }
        trace.assertNoCut()
        assertEquals(1f / 3f, trace.last().part, 0.01f)
    }

    @Test
    fun aChosenPostFadesInWholeWithoutZoomingOut() = runOnMainClock {
        show()
        open()
        listOf(3L, 2L, 4L, 1L).forEach { key ->
            val trace = frames(FLIGHT_FRAMES, key) { if (it == 0) choose(key) }
            assertTrue(trace.all { abs(it.part - 1f) < 0.01f }, "post $key zooms out: ${trace.map { it.part }}")
        }
    }

    @Test
    fun postsChosenInQuickSuccessionEndWhole() = runOnMainClock {
        show()
        open()
        val trace = frames(FLIGHT_FRAMES, key = 4) {
            if (it == 0) choose(3)
            if (it == 2) choose(4)
        }
        assertTrue(trace.all { abs(it.part - 1f) < 0.01f }, "the last chosen post zooms: ${trace.map { it.part }}")
        frames(FLIGHT_FRAMES) {
            if (it == 0) choose(2)
            if (it == 2) choose(1)
        }.last().assertWhole()
    }

    @Test
    fun aPictureDecodedOnTheOpenPageEasesOutOfTheCrop() = runOnMainClock {
        show(2)
        open()
        assertEquals(null, seen[ShotKey(1)])
        val trace = frames(FLIGHT_FRAMES) { if (it == 0) decoded[ShotKey(1)] = bitmap }
        assertTrue(trace.first().part < 0.6f, "the placeholder's crop cuts to whole: ${trace.map { it.part }}")
        trace.assertNoCut()
        trace.last().assertWhole()
    }

    @Test
    fun aPostComingBackBeforeItsPictureIsDecodedDoesNotCutFromCropToWhole() = runOnMainClock {
        show()
        open()
        choose(2)
        mainClock.advanceTimeBy(SETTLED_MS)
        decoded.remove(ShotKey(1))
        choose(1)
        mainClock.advanceTimeBy(SETTLED_MS)
        onRoot().captureToImage()
        val trace = frames(FLIGHT_FRAMES) { if (it == 0) decoded[ShotKey(1)] = bitmap }
        assertTrue(trace.first().part < 0.6f, "the placeholder's crop cuts to whole: ${trace.map { it.part }}")
        trace.assertNoCut()
        trace.last().assertWhole()
    }

    @Test
    fun aClipPlaysExactlyOverTheVisiblePicture() = runOnMainClock {
        show()
        repeat(FLIGHT_FRAMES) {
            val picture = frames(1) { _ -> if (it == 0) state = looking }.single()
            if (onAllNodes(hasTestTag("$PLAYER_TAG${ShotKey(1)}"), true).fetchSemanticsNodes().isNotEmpty()) {
                assertPlayerOnPicture(1, picture)
            }
        }
        val frame = pixels(PageGeometry(geometry, rooms = 0) { geometry.riseFor(TallSize.height / TallSize.width) }.frame)
        val bounds = playerBounds(1)
        assertEquals(frame.height / 3f, bounds.width, 1.5f, "the player is cut at the sides of $bounds")
        assertEquals(frame.center.x, bounds.center.x, 1.5f)
        assertEquals(frame.height, bounds.height, 1.5f)
    }

    @Test
    fun aClipAlreadyPlayingShrinksWithItsLatePicture() = runOnMainClock {
        show(2)
        open()
        val bare = playerBounds(1)
        assertEquals(pixels(opened.frame).width, bare.width, 1.5f)
        repeat(FLIGHT_FRAMES) {
            val picture = frames(1) { _ -> if (it == 0) decoded[ShotKey(1)] = bitmap }.singleOrNull() ?: return@repeat
            assertPlayerOnPicture(1, picture)
        }
    }
}
