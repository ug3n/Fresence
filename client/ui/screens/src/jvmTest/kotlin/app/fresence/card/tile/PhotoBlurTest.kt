package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.grid.CardGrid
import app.fresence.card.media.HostedViewer
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_FIGURE
import app.fresence.thumbhash.argbToThumbHash
import app.fresence.ui.app.TileTime
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runSkikoComposeUiTest
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class PhotoBlurTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private val redHash = argbToThumbHash(HASH_SIDE, HASH_SIDE, IntArray(HASH_SIDE * HASH_SIDE) { RED }).toByteString()
    private val bluePicture = File.createTempFile("blue", ".png").apply {
        deleteOnExit()
        Surface.makeRasterN32Premul(PICTURE_SIDE, PICTURE_SIDE).use {
            it.canvas.clear(BLUE)
            writeBytes(it.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
    }.path
    private val items = mutableStateOf<List<SeriesItem>>(emptyList())

    private fun photo(hash: ByteString, id: String = "blurred_photo") = photoOf(id, start + 1.hours, start).copy(thumbhash = hash)

    private fun shot(hash: ByteString, file: String? = null, id: String = "blurred_photo") = photo(hash, id).toShot(file)

    @Test
    fun aPhotoTileShowsItsBlurUntilTheFileCoversIt() = runSkikoComposeUiTest(PhoneWindow) {
        val file = mutableStateOf<String?>(null)
        val views = listOf(tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 2)))
            .views(elements { photo(photo(redHash)) })
        setContent { TileTime(start) { MaterialTheme { CardGrid(views, GridKind.DETAIL, file.value, null, Modifier.width(336.dp)) } } }
        waitForIdle()
        assertTrue(corner().isRed(), "no blur in the tile: ${corner()}")

        mainClock.autoAdvance = false
        file.value = bluePicture
        arrives({ corner() }) { assertTrue(it.green < WEAK, "the plate between the blur and the photo: $it") }
    }

    @Test
    fun aPreviewOfAPhotoNotDownloadedYetShowsItsBlurUntilTheFileCoversIt() = runSkikoComposeUiTest(PhoneWindow) {
        fun row(file: String?) = listOf(shot(redHash, file, "first_photo"), shot(redHash, file, "second_photo"))
        items.value = row(null)
        show()
        waitForIdle()
        assertTrue(preview().isRed(), "no blur in the preview: ${preview()}")

        mainClock.autoAdvance = false
        items.value = row(bluePicture)
        arrives({ preview() }) { assertTrue(it.red + it.blue > LIT, "an empty frame between the blur and the preview: $it") }
    }

    @Test
    fun aPhotoNotDownloadedYetShowsItsBlurInTheViewerUntilTheFileCoversIt() = runSkikoComposeUiTest(PhoneWindow) {
        items.value = listOf(shot(redHash))
        show()
        waitForIdle()
        assertTrue(centre().isRed(), "no blur where the photo goes: ${centre()}")

        mainClock.autoAdvance = false
        items.value = listOf(shot(redHash, bluePicture))
        arrives({ centre() }) { assertTrue(it.red + it.blue > LIT, "an empty frame between the blur and the photo: $it") }
    }

    @Test
    fun aPhotoWithABrokenHashKeepsTheEmptySlot() = runSkikoComposeUiTest(PhoneWindow) {
        items.value = listOf(shot(ByteString.of(1, 2)))
        show()
        waitForIdle()
        val shown = centre()
        assertTrue(shown.red < DARK && shown.blue < DARK, "a broken hash drew something: $shown")
    }

    private fun ComposeUiTest.arrives(shown: () -> Color, everyFrame: (Color) -> Unit) {
        val frames = List(ARRIVAL_FRAMES) {
            mainClock.advanceTimeByFrame()
            shown().also(everyFrame)
        }
        assertTrue(frames.last().isBlue(), "the photo never covered its blur: ${frames.map { "%.2f/%.2f".format(it.red, it.blue) }}")
    }

    private fun ComposeUiTest.centre(): Color {
        val pixels = onRoot().captureToImage().toPixelMap()
        return pixels[pixels.width / 2, pixels.height / 2 - ABOVE_THE_PILL_PX]
    }

    private fun ComposeUiTest.corner(): Color {
        val inside = with(density) { INSIDE_THE_TILE.roundToPx() }
        return onRoot().captureToImage().toPixelMap()[inside, inside]
    }

    private fun ComposeUiTest.preview(): Color {
        val shown = onNodeWithTag(VIEWER_FIGURE).fetchSemanticsNode().boundsInRoot.center
        return onRoot().captureToImage().toPixelMap()[shown.x.toInt(), shown.y.toInt()]
    }

    private fun Color.isRed() = red > RED_UNDER_THE_SHADE && blue < WEAK

    private fun Color.isBlue() = blue > STRONG && red < WEAK

    private fun ComposeUiTest.show() {
        setContent {
            TileTime(start, *LocalCardAmbient providesWithMedia CardAmbient()) {
                MaterialTheme {
                    Box(Modifier.fillMaxSize()) {
                        MediaScreenLayout {
                            HostedViewer(TileSeries(items.value, emptySet()), 0, Rect(40f, 40f, 120f, 120f), {}, {})
                        }
                    }
                }
            }
        }
        waitForIdle()
        onNodeWithTag(VIEWER_CLOSE).assertExists()
    }

    private companion object {
        const val HASH_SIDE = 8
        const val PICTURE_SIDE = 64
        const val ABOVE_THE_PILL_PX = 80
        const val RED = 0xFFFF0000.toInt()
        const val BLUE = 0xFF0000FF.toInt()
        const val STRONG = 0.6f
        const val WEAK = 0.3f
        const val RED_UNDER_THE_SHADE = 0.25f
        const val LIT = 0.3f
        const val DARK = 0.2f
        const val ARRIVAL_FRAMES = 45
        val INSIDE_THE_TILE = 40.dp
    }
}
