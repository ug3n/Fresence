package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.CropRect
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.platform.PhotoSource
import app.fresence.ui.platform.PhotoSources
import app.fresence.uikit.captureToImage
import kotlinx.coroutines.runBlocking
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import java.awt.Color as AwtColor

private const val FRAME_MS = 16L
private const val SETTLED_MS = 1_000L
private const val WATCH_FRAMES = 45
private const val PHOTO_SIDE = 64
private const val MIDWAY_LOW = 0.2f
private const val MIDWAY_HIGH = 0.8f
private const val CHOOSE_FILE = "Choose a file"
private const val REMOVE = "Remove photo"
private const val DOUBLE_CLICK_MS = 120L
private val Orange = AwtColor(255, 140, 0)
private val Teal = AwtColor(0, 150, 160)

private object FileSources : PhotoSources {
    override val sources = listOf(PhotoSource.FILE)

    override suspend fun pick(source: PhotoSource): String? = null
}

private class FilePlatform : BarePlatform() {
    override val photoSources: PhotoSources? = FileSources
}

internal fun solidPhoto(color: AwtColor): ByteArray {
    val image = BufferedImage(PHOTO_SIDE, PHOTO_SIDE, BufferedImage.TYPE_INT_RGB)
    val canvas = image.createGraphics()
    canvas.color = color
    canvas.fillRect(0, 0, PHOTO_SIDE, PHOTO_SIDE)
    canvas.dispose()
    return ByteArrayOutputStream().also { ImageIO.write(image, "png", it) }.toByteArray()
}

private fun Color.distance(other: Color) = abs(red - other.red) + abs(green - other.green) + abs(blue - other.blue)

private fun ImageBitmap.circleProbe(photo: Color): Pair<Int, Int> {
    val pixels = toPixelMap()
    val hits = (0 until height).flatMap { y -> (0 until width).filter { x -> pixels[x, y].distance(photo) < 0.05f }.map { x -> x to y } }
    val left = hits.minOf { it.first }
    val right = hits.maxOf { it.first }
    val side = right - left
    return (left + right) / 2 + (side * 0.3f).toInt() to hits.map { it.second }.average().toInt()
}

@OptIn(ExperimentalTestApi::class)
class AvatarEditMotionTest : MainClockTest() {
    private var avatar by mutableStateOf<ByteString?>(null)
    private var removable by mutableStateOf(false)

    private fun ComposeUiTest.open() {
        mainClock.autoAdvance = false
        val state = closing(AvatarEditState(SampleAgent(DemoClock())))
        setContent {
            MaterialTheme {
                WithRunner { AvatarEdit(state, FilePlatform(), "Alice", avatar, removable) }
            }
        }
        runOnIdle { state.start() }
        mainClock.advanceTimeBy(SETTLED_MS)
    }

    private fun ComposeUiTest.frame() = mainClock.advanceTimeBy(FRAME_MS)

    private fun ComposeUiTest.picture() = onRoot().captureToImage()

    private fun ComposeUiTest.photoCircleProbe(color: AwtColor): Pair<Int, Int> {
        val change = avatar
        avatar = solidPhoto(color).toByteString()
        mainClock.advanceTimeBy(SETTLED_MS)
        val probe = picture().circleProbe(Color(color.rgb or 0xFF000000.toInt()))
        avatar = change
        mainClock.advanceTimeBy(SETTLED_MS)
        return probe
    }

    private fun ComposeUiTest.pixelAt(probe: Pair<Int, Int>) = picture().toPixelMap()[probe.first, probe.second]

    private fun ComposeUiTest.assertPhotoIsPartlyFaded(from: Color, to: Color, frames: List<Color>) {
        val total = from.distance(to)
        assertTrue(total > 0.3f, "the two pictures are too alike to tell a fade: $from $to")
        val midway = frames.count { it.distance(from) > total * MIDWAY_LOW && it.distance(to) > total * MIDWAY_LOW }
        assertTrue(midway >= 2, "the picture jumped from $from to $to without a partly faded frame: ${frames.distinct()}")
        assertTrue(frames.last().distance(to) < total * 0.02f, "the fade did not end on $to: ${frames.last()}")
    }

    @Test
    fun theChosenPhotoFadesOverTheInitialCircleInsteadOfReplacingItInOneFrame() = runOnMainClock {
        open()
        val probe = photoCircleProbe(Orange)
        val from = pixelAt(probe)
        avatar = solidPhoto(Orange).toByteString()
        val frames = List(WATCH_FRAMES) {
            frame()
            pixelAt(probe)
        }
        assertPhotoIsPartlyFaded(from, Color(Orange.rgb or 0xFF000000.toInt()), frames)
    }

    @Test
    fun aReplacedPhotoFadesIntoTheNewOneInsteadOfSwappingInOneFrame() = runOnMainClock {
        open()
        avatar = solidPhoto(Orange).toByteString()
        mainClock.advanceTimeBy(SETTLED_MS)
        val probe = picture().circleProbe(Color(Orange.rgb or 0xFF000000.toInt()))
        val from = pixelAt(probe)
        avatar = solidPhoto(Teal).toByteString()
        val frames = List(WATCH_FRAMES) {
            frame()
            pixelAt(probe)
        }
        assertPhotoIsPartlyFaded(from, Color(Teal.rgb or 0xFF000000.toInt()), frames)
    }

    @Test
    fun theRemoveButtonGrowsInsteadOfAppearingFullSize() = runOnMainClock {
        open()
        val top = { onNodeWithText(CHOOSE_FILE).fetchSemanticsNode().boundsInRoot.top }
        val before = top()
        removable = true
        val tops = List(WATCH_FRAMES) {
            frame()
            top()
        }
        assertGrowsInSteps("Remove in", before, tops)
    }

    @Test
    fun theRemoveButtonShrinksInsteadOfLeavingInOneFrame() = runOnMainClock {
        open()
        removable = true
        mainClock.advanceTimeBy(SETTLED_MS)
        val top = { onNodeWithText(CHOOSE_FILE).fetchSemanticsNode().boundsInRoot.top }
        val before = top()
        removable = false
        val tops = List(WATCH_FRAMES) {
            frame()
            top()
        }
        assertGrowsInSteps("Remove out", before, tops)
    }

    @Test
    fun aDoubleClickOnRemoveDoesNotUndoItself() = runOnMainClock {
        mainClock.autoAdvance = false
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setAvatar(null, agent.avatar("sample", CropRect(0, 0, PHOTO_SIDE)).toByteString()) }
        val state = closing(AvatarEditState(agent))
        setContent {
            MaterialTheme { WithRunner { AvatarEdit(state, FilePlatform(), "Alice", solidPhoto(Orange).toByteString(), removable = true) } }
        }
        runOnIdle { state.start() }
        mainClock.advanceTimeBy(SETTLED_MS)

        val button = onNodeWithText(REMOVE).fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { click(button) }
        mainClock.advanceTimeBy(DOUBLE_CLICK_MS)
        onRoot().performTouchInput { click(button) }
        mainClock.advanceTimeBy(SETTLED_MS)
        assertNotNull(state.ui.removed, "the second click of a double click must not bring the photo back")

        onRoot().performTouchInput { click(button) }
        mainClock.advanceTimeBy(SETTLED_MS)
        assertNull(state.ui.removed, "a click on the settled Undo brings the photo back")
    }

    private fun assertGrowsInSteps(name: String, before: Float, tops: List<Float>) {
        val moved = abs(tops.last() - before)
        assertTrue(moved > 20f, "$name: the button row did not move: $before $tops")
        val midway = tops.count { abs(it - before) in moved * MIDWAY_LOW..moved * MIDWAY_HIGH }
        assertTrue(midway >= 2, "$name: the row went from $before to ${tops.last()} without a partly grown frame: ${tops.distinct()}")
    }
}
