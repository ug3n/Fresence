package app.fresence.platform.photo

import android.app.Application
import android.graphics.Bitmap
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.PhotoEncoding
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import org.robolectric.annotation.Config as RobolectricConfig

@RunWith(RobolectricTestRunner::class)
@RobolectricConfig(application = Application::class, sdk = [35])
class BitmapPhotoEncoderEvenSidesTest {
    private val log = object : Logger {
        override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

        override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
        override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
        override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
    }

    private fun sidesGivenToTheAvifWriter(width: Int, height: Int): Pair<Int, Int> {
        var given = 0 to 0
        val encoder = BitmapPhotoEncoder(createTempDirectory("avif").toFile(), log, av1 = "stub") {
            given = it.width to it.height
            byteArrayOf(1)
        }
        val picture = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val png = ByteArrayOutputStream().also { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        encoder.encode(png, maxSide = 4096, quality = 80, format = PhotoEncoding.AVIF)
        return given
    }

    @Test
    fun anAvifOfAnOddSidedPhotoIsWrittenWithEvenSidesSoStrictLibavifAcceptsTheGrid() {
        assertEquals(1364 to 2048, sidesGivenToTheAvifWriter(1365, 2048))
        assertEquals(2048 to 1364, sidesGivenToTheAvifWriter(2048, 1365))
    }

    @Test
    fun anEvenSidedPhotoReachesTheAvifWriterUntouched() {
        assertEquals(1366 to 2048, sidesGivenToTheAvifWriter(1366, 2048))
    }
}
