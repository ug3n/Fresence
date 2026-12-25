@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import app.fresence.card.media.HostedViewer
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.NOT_DOWNLOADED_TAG
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_METER
import app.fresence.card.media.VIEWER_SHARE
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.editor.height
import app.fresence.ui.platform.MediaShare
import app.fresence.ui.platform.MediaShared
import app.fresence.ui.rooms.rememberMediaShare
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runSkikoComposeUiTest
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class ViewerNotDownloadedTest {
    private val start = Instant.parse("2026-10-01T12:00:00Z")
    private val photo = photoOf("waiting_photo", start + 1.hours, start)
    private val clip = clipOf("waiting_clip", start + 1.hours, start)
    private val redPicture = File.createTempFile("red", ".jpg").apply {
        deleteOnExit()
        Surface.makeRasterN32Premul(PICTURE_SIDE, PICTURE_SIDE).use {
            it.canvas.clear(RED)
            writeBytes(it.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG)!!.bytes)
        }
    }.path
    private val items = mutableStateOf<List<SeriesItem>>(emptyList())
    private val platform = object : MediaShare {
        override suspend fun share(file: String, mime: String) = MediaShared.SENT
    }

    @Test
    fun aPostWithoutItsFileOpensWhenItArrives() = runSkikoComposeUiTest(PhoneWindow) {
        items.value = listOf(photo.toShot(file = null))
        show()
        onNodeWithTag(NOT_DOWNLOADED_TAG).assertExists()
        onNodeWithTag(VIEWER_SHARE).assertIsNotEnabled()
        assertTrue(!hasRedAtCentre(), "a photo that is not on the device is drawn")

        items.value = listOf(photo.toShot(file = redPicture))
        waitUntil(timeoutMillis = ARRIVAL_MS) { hasRedAtCentre() }
        waitUntil(timeoutMillis = ARRIVAL_MS) { !present(NOT_DOWNLOADED_TAG) }
        onNodeWithTag(VIEWER_SHARE).assertIsEnabled()
    }

    @Test
    fun aPostTheServerNoLongerHasSaysItCouldNotLoadInsteadOfOpeningBlack() = runSkikoComposeUiTest(PhoneWindow) {
        items.value = listOf(photo.toShot(file = null, unavailable = true))
        show()
        onNodeWithTag(NOT_DOWNLOADED_TAG).assertExists()
        onNodeWithText("Could not load").assertExists()
        onNodeWithText("Not downloaded yet").assertDoesNotExist()
        onNodeWithTag(VIEWER_SHARE).assertIsNotEnabled()
    }

    @Test
    fun aClipWithoutItsFileShowsNoScrubberUntilItArrives() = runSkikoComposeUiTest(PhoneWindow) {
        items.value = listOf(clip.toReel(file = null))
        show()
        onNodeWithTag(NOT_DOWNLOADED_TAG).assertExists()
        onNodeWithTag(VIEWER_METER).assertDoesNotExist()

        items.value = listOf(clip.toReel(file = "/files/waiting_clip.mp4"))
        waitUntil(timeoutMillis = ARRIVAL_MS) { !present(NOT_DOWNLOADED_TAG) }
        onNodeWithTag(VIEWER_METER).assertExists()
    }

    private fun ComposeUiTest.present(tag: String) = onAllNodesWithTag(tag).fetchSemanticsNodes().isNotEmpty()

    private fun ComposeUiTest.hasRedAtCentre(): Boolean {
        val pixels = onRoot().captureToImage().toPixelMap()
        val around = -CENTRE_PX until CENTRE_PX
        return around.any { y ->
            around.any { x ->
                pixels[pixels.width / 2 + x, pixels.height / 2 + y].let {
                    it.red > RED_MIN && it.green < RED_MAX_OTHER &&
                        it.blue < RED_MAX_OTHER
                }
            }
        }
    }

    private fun ComposeUiTest.show() {
        setContent {
            WithRunner {
                val onShare = rememberMediaShare(platform)
                TileTime(start, *LocalCardAmbient providesWithMedia CardAmbient()) {
                    MaterialTheme {
                        Box(Modifier.fillMaxSize()) {
                            MediaScreenLayout {
                                HostedViewer(TileSeries(items.value, emptySet(), onShare = onShare), 0, Rect(40f, 40f, 120f, 120f), {
                                }, {})
                            }
                        }
                    }
                }
            }
        }
        waitUntil(timeoutMillis = ARRIVAL_MS) { present(VIEWER_CLOSE) }
    }

    private companion object {
        const val PICTURE_SIDE = 64
        const val RED = 0xFFFF0000.toInt()
        const val RED_MIN = 0.8f
        const val RED_MAX_OTHER = 0.3f
        const val CENTRE_PX = 20
        const val ARRIVAL_MS = 10_000L
    }
}
