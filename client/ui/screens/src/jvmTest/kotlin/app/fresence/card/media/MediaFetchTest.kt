package app.fresence.card.media

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.Place
import app.fresence.card.tile.Visibility
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.WidgetTile
import app.fresence.card.tile.clipOf
import app.fresence.card.tile.cols
import app.fresence.card.tile.elements
import app.fresence.card.tile.photoOf
import app.fresence.card.tile.rows
import app.fresence.card.tile.shown
import app.fresence.card.tile.tile
import app.fresence.card.tile.views
import app.fresence.card.tile.visibility
import app.fresence.protocol.Base64Url
import app.fresence.ui.app.TileTime
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Element
import fresence.content.v1.Widget
import okio.ByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class MediaFetchTest {
    private val now = Instant.parse("2026-10-01T12:00:00Z")
    private val photo = photoOf("p", now + 1.hours)
    private val clip = clipOf("c", now + 1.hours).copy(thumbhash = ByteString.of(*Base64Url.decode("GAgKDwKPeXetiGach5dpSIaIx_VXj64C")))
    private val tile = tile(WidgetKind.PHOTOS, Place(col = 0, row = 0, cols = 2, rows = 2))

    @Suppress("ktlint:standard:max-line-length")
    private fun androidx.compose.ui.test.ComposeUiTest.showTile(widget: Widget, fetch: MediaFetch, state: Map<String, Element> = elements { photo(photo) }) =
        setContent {
            MaterialTheme {
                TileTime(now, LocalMediaFetch provides fetch) {
                    WidgetTile(shown(widget, state), photoFile = null, clipFile = null, dimmed = false, modifier = Modifier.size(160.dp))
                }
            }
        }

    @Test
    fun aFriendPhotoThatIsNotDownloadedYetStillHasItsTile() {
        assertEquals(Visibility.SHOWN, listOf(tile).views(elements { photo(photo) }).single().visibility())
    }

    @Test
    fun aMissingPhotoWaitsForTheNetworkWhenThereIsNone() = runComposeUiTest {
        showTile(tile, MediaFetch(Outage.NETWORK))
        onNodeWithContentDescription("Waits for the network").assertExists()
    }

    @Test
    fun aMissingPhotoLoadsWhenTheConnectionIsFine() = runComposeUiTest {
        showTile(tile, MediaFetch())
        onNodeWithContentDescription("Loading").assertExists()
    }

    @Test
    fun aPhotoTheServerRefusedIsMarkedAsNotLoaded() = runComposeUiTest {
        showTile(tile, MediaFetch(photoUnavailable = true))
        onNodeWithContentDescription("Could not load").assertExists()
    }

    @Test
    fun aClipThatIsNotDownloadedCarriesTheSameMark() = runComposeUiTest {
        showTile(tile, MediaFetch(Outage.SERVER), state = elements { clip(clip) })
        onNodeWithContentDescription("Waits for the network").assertExists()
    }
}
