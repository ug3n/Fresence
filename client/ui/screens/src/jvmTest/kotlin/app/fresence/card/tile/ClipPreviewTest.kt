package app.fresence.card.tile

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.protocol.Base64Url
import app.fresence.thumbhash.argbToThumbHash
import app.fresence.uikit.runComposeUiTest
import okio.ByteString
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val SIDE = 8
private const val GRAY_ARGB = 0xFF808080.toInt()

@OptIn(ExperimentalTestApi::class)
class ClipPreviewTest {
    private val start = Instant.parse("2026-10-10T12:00:00Z")
    private val thumbhash = Base64Url.encode(argbToThumbHash(SIDE, SIDE, IntArray(SIDE * SIDE) { GRAY_ARGB }))

    private fun clip(id: String) = ClipPost(id, clipOf(id, start + 1.hours).copy(thumbhash = ByteString.of(*Base64Url.decode(thumbhash))))

    @Test
    fun everyTileOfAClipSharesOneDecodedPreview() {
        assertSame(clipPreview(ByteString.of(*Base64Url.decode(thumbhash))), clipPreview(ByteString.of(*Base64Url.decode(thumbhash))))
    }

    @Test
    fun aClipWaitingForItsFileShowsThePreview() = runComposeUiTest {
        var shown: ImageBitmap? = null
        setContent { shown = rememberClipStill(clip("waiting"), file = null, side = 0) }
        waitForIdle()
        assertNotNull(shown)
    }

    @Test
    fun aClipThatHasItsFileFromTheStartShowsNoPreviewBeforeItsFrame() = runComposeUiTest {
        var shown: ImageBitmap? = null
        setContent { shown = rememberClipStill(clip("downloaded"), file = "downloaded.mp4", side = 0) }
        waitForIdle()
        assertNull(shown)
    }
}
