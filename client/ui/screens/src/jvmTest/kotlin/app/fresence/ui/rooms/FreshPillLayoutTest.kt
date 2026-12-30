package app.fresence.ui.rooms

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.ClipPost
import app.fresence.card.tile.SeriesItem
import app.fresence.thumbhash.argbToThumbHash
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runOnMainClock
import app.fresence.uikit.assertTextsLaidOut
import app.fresence.uikit.captureToImage
import coil3.ImageLoader
import coil3.SingletonImageLoader
import fresence.content.v1.Clip
import fresence.content.v1.Photo
import kotlinx.coroutines.Dispatchers
import okio.ByteString.Companion.toByteString
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val PHONE_WIDTH = 360
private const val SETTLE_MS = 600L
private const val LARGEST_FONT = 2f
private const val HASH_SIDE = 32
private const val RED_ARGB = 0xFFFF0000.toInt()
private const val BLUE_ARGB = 0xFF0000FF.toInt()

// The pill stacks its faces by zIndex, so the order of their semantics nodes is not the order on screen.
@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.pillThumbs(): List<SemanticsNodeInteraction> {
    val all = onAllNodesWithTag(FRESH_THUMB_TAG, useUnmergedTree = true)
    val nodes = all.fetchSemanticsNodes()
    return nodes.indices.sortedBy { nodes[it].boundsInRoot.left }.map { all[it] }
}

@OptIn(ExperimentalTestApi::class)
class FreshPillLayoutTest : MainClockTest() {
    private val items = listOf(SeriesItem.Shot("a", Photo(), null), SeriesItem.Reel(ClipPost("b", Clip()), null))

    private fun ComposeUiTest.pill(fresh: Boolean, fontScale: Float) {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                MaterialTheme {
                    val seen = if (fresh) emptySet() else items.mapTo(HashSet()) { it.id }
                    Box(Modifier.width(PHONE_WIDTH.dp)) { FreshPill(pillStack(items, seen), expands = true, onOpen = {}) }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    private val red = argbToThumbHash(HASH_SIDE, HASH_SIDE, IntArray(HASH_SIDE * HASH_SIDE) { RED_ARGB }).toByteString()
    private var shot by mutableStateOf(SeriesItem.Shot("s", Photo(), null))

    private fun ComposeUiTest.lonePill() {
        mainClock.autoAdvance = false
        setContent { MaterialTheme { FreshPill(pillStack(listOf(shot), seen = setOf("s")), expands = false, onOpen = {}) } }
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    private fun ComposeUiTest.thumb() = pillThumbs().last()

    private fun ComposeUiTest.thumbPixels(): List<Color> {
        val pixels = thumb().captureToImage().toPixelMap()
        return List(pixels.width * pixels.height) { pixels[it % pixels.width, it / pixels.width] }
    }

    private fun ComposeUiTest.thumbCentre(): Color = thumb().captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }

    private fun ComposeUiTest.show(photo: Photo, file: String? = null) {
        shot = SeriesItem.Shot("s", photo, file)
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    @Test
    fun anUndownloadedPhotoShowsTheColoursOfItsThumbhashInThePill() = runOnMainClock {
        lonePill()
        show(Photo(thumbhash = red))

        val centre = thumbCentre()
        assertTrue(centre.red > 0.8f && centre.green < 0.3f && centre.blue < 0.3f, "not the blur: $centre")
    }

    @Test
    fun aGarbageThumbhashLeavesTheEmptyThumbOfThePill() = runOnMainClock {
        lonePill()
        val empty = thumbPixels()
        show(Photo(thumbhash = byteArrayOf(1, 2).toByteString()))

        assertEquals(empty, thumbPixels())
    }

    @Test
    fun theFileReplacesTheBlurInThePillWithoutResizingTheThumb() = runOnMainClock {
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context).fetcherCoroutineContext(Dispatchers.Unconfined).decoderCoroutineContext(Dispatchers.Unconfined).build()
        }
        try {
            lonePill()
            show(Photo(thumbhash = red))
            val waiting = thumb().getUnclippedBoundsInRoot()

            show(Photo(thumbhash = red), file = "missing.jpg")
            assertTrue(thumbCentre().red > 0.8f, "the blur left before the picture was drawn: ${thumbCentre()}")

            show(Photo(thumbhash = red), file = bluePicture())
            waitUntil {
                mainClock.advanceTimeByFrame()
                thumbCentre().blue > 0.8f
            }
            assertEquals(waiting, thumb().getUnclippedBoundsInRoot())
        } finally {
            SingletonImageLoader.reset()
        }
    }

    private fun bluePicture(): String = File.createTempFile("blue", ".jpg").apply {
        deleteOnExit()
        Surface.makeRasterN32Premul(HASH_SIDE, HASH_SIDE).use {
            it.canvas.clear(BLUE_ARGB)
            writeBytes(checkNotNull(it.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG)).bytes)
        }
    }.path

    @Test
    fun anUnseenPostOlderThanTheThumbsKeepsThePillNew() {
        val posts = List(4) { SeriesItem.Shot("p$it", Photo(), null) }
        val stack = pillStack(posts, seen = posts.drop(1).mapTo(HashSet()) { it.id })
        assertTrue(stack.fresh)
    }

    @Test
    fun thePhotoAndClipPillLabelIsNotCutAtTheLargestFontScale() = runOnMainClock {
        pill(fresh = false, fontScale = LARGEST_FONT)
        assertTextsLaidOut()
    }

    @Test
    fun theNewPhotoAndClipPillLabelIsNotCutAtTheLargestFontScale() = runOnMainClock {
        pill(fresh = true, fontScale = LARGEST_FONT)
        assertTextsLaidOut()
    }
}
