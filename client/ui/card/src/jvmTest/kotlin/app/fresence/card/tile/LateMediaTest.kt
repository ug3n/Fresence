package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaScreen
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.media.Registers
import app.fresence.card.media.ThumbPicture
import app.fresence.card.media.rememberMediaViewing
import app.fresence.media.SlotShape
import app.fresence.media.mediaSlot
import app.fresence.model.toWire
import app.fresence.uikit.LocalNow
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Photo
import fresence.content.v1.PhotoMime
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNotSame
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class LateMediaTest {
    private val now = Instant.parse("2026-10-01T12:00:00Z")
    private val photo = Photo(
        media_id = "late".encodeUtf8(),
        key = "key".encodeUtf8(),
        mime = PhotoMime.PHOTO_MIME_JPEG,
        width = 4,
        height = 3,
        expires_at = (now + 1.hours).toWire(),
        posted_at = now.toWire(),
    )

    @Test
    fun aViewerOpenedBeforeItsPhotoArrivedRebuildsTheScreenMediaWhenTheFileArrives() = runComposeUiTest {
        var file by mutableStateOf<String?>(null)
        var screen: MediaScreen? = null
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalNow provides mutableStateOf(now)) {
                MediaScreenLayout {
                    screen = LocalMediaScreen.current
                    val series = TileSeries(listOf(SeriesItem.Shot(photo.media_id.utf8(), photo, file)), emptySet())
                    ThumbHostedViewer(series)
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        val before = assertNotNull(screen?.shown?.media, "the viewer registers its media before the file arrives")
        file = "late.jpg"
        mainClock.advanceTimeBy(SETTLE_MS)
        val after = assertNotNull(screen?.shown?.media, "the viewer keeps media after the file arrives")
        assertNotSame(before, after, "the media built without a file is still the one the screen hosts, so the host keeps drawing no photo")
    }

    @Composable
    private fun ThumbHostedViewer(series: TileSeries) {
        val viewing = rememberMediaViewing(series, 0, DpSize(40.dp, 40.dp), {}) ?: return
        viewing.Registers()
        Box(Modifier.offset(40.dp, 40.dp).size(40.dp).mediaSlot(viewing.slot, SlotShape.Circle)) { viewing.ThumbPicture() }
    }

    private companion object {
        const val SETTLE_MS = 1_500L
    }
}
