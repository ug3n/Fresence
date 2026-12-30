package app.fresence.platform.still

import android.app.Application
import android.graphics.Bitmap
import android.media.ExifInterface
import app.fresence.ui.room.sticker.uprightImage
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import org.robolectric.annotation.Config as RobolectricConfig

@RunWith(RobolectricTestRunner::class)
@RobolectricConfig(application = Application::class, sdk = [35])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShotOrientationTest {
    @Test
    fun aShotTakenWithThePhoneUprightIsNotShownLyingDown() {
        val file = File(RuntimeEnvironment.getApplication().cacheDir, "still.jpg")
        file.outputStream().use { Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.JPEG, 90, it) }
        ExifInterface(file.path).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }

        val shown = uprightImage(file.readBytes())

        assertEquals(20 to 40, shown.width to shown.height)
    }
}
