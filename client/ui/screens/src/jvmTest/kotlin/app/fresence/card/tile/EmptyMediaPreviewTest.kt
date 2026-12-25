package app.fresence.card.tile

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.Place
import app.fresence.protocol.Base64Url
import app.fresence.ui.app.TileTime
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Background
import fresence.content.v1.Widget
import okio.ByteString
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import kotlin.test.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val PICTURE_SIDE = 64

@OptIn(ExperimentalTestApi::class)
class EmptyMediaPreviewTest {
    private val now = Instant.parse("2026-10-01T12:00:00Z")
    private val live = elements {
        photo(photoOf("p", now + 1.hours))
        clip(clipOf("c", now + 1.hours).copy(thumbhash = ByteString.of(*Base64Url.decode("GAgKDwKPeXetiGach5dpSIaIx_VXj64C"))))
    }
    private val place = Place(col = 0, row = 0, cols = 2, rows = 2)
    private val tile = tile(WidgetKind.PHOTOS, place)
    private val linkedPicture = File.createTempFile("linked", ".jpg").apply {
        deleteOnExit()
        Surface.makeRasterN32Premul(PICTURE_SIDE, PICTURE_SIDE).use { writeBytes(it.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG)!!.bytes) }
    }.path

    private fun ComposeUiTest.showTile(widget: Widget, emptyMedia: Boolean) = setContent {
        MaterialTheme {
            TileTime(now) {
                WidgetTile(
                    shown(widget, live),
                    photoFile = null,
                    clipFile = null,
                    dimmed = false,
                    modifier = Modifier.size(160.dp),
                    emptyMedia = emptyMedia,
                )
            }
        }
    }

    @Test
    fun aColorBackgroundSeriesTileShowsTheEmptyPlaceholderWhileEditingEvenWithLiveMedia() = runComposeUiTest {
        showTile(tile, emptyMedia = true)
        onNodeWithText("No photo").assertExists()
    }

    @Test
    fun aLiveSeriesTileKeepsShowingItsMediaOutsideOfEditing() = runComposeUiTest {
        showTile(tile, emptyMedia = false)
        onNodeWithText("No photo").assertDoesNotExist()
    }

    @Test
    fun aLinkBackgroundSeriesTileShowsTheLinkPictureWithANoPhotoBadge() = runComposeUiTest {
        showTile(tile.copy(background = Background(url = linkedPicture)), emptyMedia = true)
        onNodeWithText("No photo").assertExists()
    }

    @Test
    fun aLinkBackgroundIsNotShownOverALiveClipOutsideOfEditing() = runComposeUiTest {
        showTile(tile.copy(background = Background(url = linkedPicture)), emptyMedia = false)
        onNodeWithText("No photo").assertDoesNotExist()
    }
}
