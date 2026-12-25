package app.fresence.desktop

import androidx.compose.ui.graphics.toComposeImageBitmap
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Image
import kotlin.test.Test
import kotlin.test.assertEquals

class FeedbackScreenshotTest {
    @Test
    fun aLargeScreenshotIsSentAsAJpegOfAtMost1600Px() {
        val bitmap = Bitmap().apply {
            allocN32Pixels(3200, 1800)
            erase(org.jetbrains.skia.Color.RED)
        }

        val jpeg = screenshotJpeg(Image.makeFromBitmap(bitmap).toComposeImageBitmap())

        assertEquals(listOf(0xFF, 0xD8, 0xFF), jpeg.take(3).map { it.toInt() and 0xFF })
        val sent = Image.makeFromEncoded(jpeg)
        assertEquals(1600 to 900, sent.width to sent.height)
    }

    @Test
    fun aSmallScreenshotKeepsItsSize() {
        val bitmap = Bitmap().apply { allocN32Pixels(800, 600) }

        val sent = Image.makeFromEncoded(screenshotJpeg(Image.makeFromBitmap(bitmap).toComposeImageBitmap()))

        assertEquals(800 to 600, sent.width to sent.height)
    }
}
