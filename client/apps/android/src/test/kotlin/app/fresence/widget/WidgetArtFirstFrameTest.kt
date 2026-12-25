package app.fresence.widget

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.drawable.BitmapDrawable
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import org.robolectric.annotation.Config as RobolectricConfig

@OptIn(ExperimentalGlanceRemoteViewsApi::class)
@RunWith(RobolectricTestRunner::class)
@RobolectricConfig(application = Application::class, sdk = [35])
class WidgetArtFirstFrameTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val size = DpSize(120.dp, 120.dp)

    private fun photo(): File {
        val file = File(createTempDirectory("widget-art").toFile().also { it.deleteOnExit() }, "photo.png")
        val bitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888).also { it.eraseColor(PHOTO) }
        file.outputStream().use { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }
        file.deleteOnExit()
        return file
    }

    private fun bitmaps(root: View): List<Bitmap> = when (root) {
        is ImageView -> listOfNotNull((root.drawable as? BitmapDrawable)?.bitmap)
        is ViewGroup -> (0 until root.childCount).flatMap { bitmaps(root.getChildAt(it)) }
        else -> emptyList()
    }

    @Test
    fun anExistingPhotoIsDrawnOnTheFirstFrameWithoutThePlaceholder() {
        val file = photo()
        val palette = Palette(lightColorScheme(), darkColorScheme())

        val views = runBlocking {
            withTimeout(10.seconds) { GlanceRemoteViews().compose(context, size) { Art(file, "photo_camera", palette.onPicture, size) }.remoteViews }
        }

        val drawn = bitmaps(views.apply(context, FrameLayout(context)))
        assertTrue(drawn.any { it.getPixel(it.width / 2, it.height / 2) == PHOTO }, "the first frame has no picture, bitmaps drawn: ${drawn.size}")
    }

    private companion object {
        val PHOTO = Color.rgb(0x3A, 0x7B, 0xD5)
    }
}
