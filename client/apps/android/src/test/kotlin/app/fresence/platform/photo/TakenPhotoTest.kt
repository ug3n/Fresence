package app.fresence.platform.photo

import android.app.Application
import android.graphics.Bitmap
import android.net.Uri
import app.fresence.client.runtime.Logger
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.flyout_drop_not_photo
import kotlinx.coroutines.test.runTest
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertIs
import org.robolectric.annotation.Config as RobolectricConfig

@RunWith(RobolectricTestRunner::class)
@RobolectricConfig(application = Application::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TakenPhotoTest {
    private val context = RuntimeEnvironment.getApplication()
    private val warned = mutableListOf<String>()
    private val log = object : Logger {
        override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
        override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
        override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
            warned += event
        }
        override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
    }

    private fun picked(name: String, bytes: ByteArray): Uri = Uri.fromFile(File(context.cacheDir, name).apply { writeBytes(bytes) })

    @Test
    fun aJunkJpgIsRefusedBeforeItCanOpenTheSendStep() = runTest {
        val media = takenPhoto(context, picked("junk.jpg", Random(7).nextBytes(4096)), log)

        assertEquals(TakenMedia.Rejected(Res.string.flyout_drop_not_photo), media)
        assertEquals(listOf("media_pick_not_a_photo"), warned)
        assertEquals(listOf("junk.jpg"), context.cacheDir.walk().filter { it.isFile }.map { it.name }.toList(), "the refused copy is left behind")
    }

    @Test
    fun aRealPictureIsTakenByteForByte() = runTest {
        val picture = File(context.cacheDir, "real.png")
        picture.outputStream().use { Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.PNG, 100, it) }

        val media = takenPhoto(context, Uri.fromFile(picture), log)

        assertContentEquals(picture.readBytes(), File(assertIs<TakenMedia.Photo>(media).path).readBytes())
    }
}
