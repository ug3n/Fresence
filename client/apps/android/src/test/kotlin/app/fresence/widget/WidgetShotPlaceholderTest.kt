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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.ExperimentalGlanceRemoteViewsApi
import androidx.glance.appwidget.GlanceRemoteViews
import app.fresence.thumbhash.argbToThumbHash
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.GraphicsMode
import java.io.File
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import org.robolectric.annotation.Config as RobolectricConfig

@OptIn(ExperimentalGlanceRemoteViewsApi::class)
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@RobolectricConfig(application = Application::class, sdk = [35])
class WidgetShotPlaceholderTest {
    private val context: Application = RuntimeEnvironment.getApplication()
    private val size = DpSize(120.dp, 120.dp)
    private val palette = Palette(lightColorScheme(), darkColorScheme())
    private val remoteViews = GlanceRemoteViews()

    private fun photo(): File {
        val file = File(createTempDirectory("widget-shot").toFile().also { it.deleteOnExit() }, "photo.png")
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

    private fun frame(file: String?, thumbhash: ByteString? = null): List<Bitmap> {
        val views = runBlocking {
            withTimeout(10.seconds) {
                remoteViews.compose(context, size) {
                    CompositionLocalProvider(LocalPalette provides palette) { ShotArt(file, thumbhash, size) }
                }.remoteViews
            }
        }
        return bitmaps(views.apply(context, FrameLayout(context)))
    }

    private val red = argbToThumbHash(HASH_SIDE, HASH_SIDE, IntArray(HASH_SIDE * HASH_SIDE) { Color.RED }).toByteString()

    private fun List<Bitmap>.centres(): List<Int> = map { it.getPixel(it.width / 2, it.height / 2) }

    private fun Int.isRed() = Color.red(this) > 200 && Color.green(this) < 80 && Color.blue(this) < 80

    @Test
    fun `the blur of the thumbhash shows until the file arrives`() {
        val waiting = frame(null, red).centres()
        assertTrue(waiting.any { it.isRed() }, "no blur without the file, centres: $waiting")

        val arrived = frame(photo().path, red).centres()
        assertTrue(PHOTO in arrived && arrived.none { it.isRed() }, "the file did not replace the blur, centres: $arrived")
    }

    @Test
    fun `the blur of the next photo replaces the previous photo`() {
        assertTrue(PHOTO in frame(photo().path).centres(), "the first photo is not drawn")

        val next = frame(null, red).centres()

        assertTrue(next.any { it.isRed() } && PHOTO !in next, "the next photo is not its blur, centres: $next")
    }

    @Test
    fun `placeholder does not show between two photos`() {
        val first = photo()
        assertTrue(frame(first.path).any { it.getPixel(it.width / 2, it.height / 2) == PHOTO }, "the first photo is not drawn")

        val whileNextDecrypts = frame(null)

        assertTrue(
            whileNextDecrypts.any { it.getPixel(it.width / 2, it.height / 2) == PHOTO },
            "the previous photo is gone before the next file is ready, bitmaps drawn: ${whileNextDecrypts.size}",
        )
    }

    private companion object {
        const val HASH_SIDE = 32
        val PHOTO = Color.rgb(0x3A, 0x7B, 0xD5)
    }
}
