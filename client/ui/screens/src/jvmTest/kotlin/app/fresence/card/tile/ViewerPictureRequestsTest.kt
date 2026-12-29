@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.card.tile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import app.fresence.card.media.MediaStageRig
import app.fresence.ui.editor.height
import app.fresence.uikit.runSkikoComposeUiTest
import coil3.EventListener
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.decode.Decoder
import coil3.request.ImageRequest
import coil3.request.Options
import coil3.size.Dimension
import coil3.size.Size
import kotlinx.coroutines.Dispatchers
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class ViewerPictureRequestsTest : MediaStageRig() {
    private data class Load(val file: String, val size: Size, val decoded: Boolean)

    private val loads = CopyOnWriteArrayList<Load>()

    @BeforeTest
    fun recordLoads() {
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context)
                .fetcherCoroutineContext(Dispatchers.Unconfined)
                .decoderCoroutineContext(Dispatchers.Unconfined)
                .eventListener(object : EventListener() {
                    override fun resolveSizeEnd(request: ImageRequest, size: Size) {
                        loads += Load(request.data.toString().substringAfterLast('/'), size, decoded = false)
                    }

                    override fun decodeStart(request: ImageRequest, decoder: Decoder, options: Options) {
                        loads += Load(request.data.toString().substringAfterLast('/'), options.size, decoded = true)
                    }
                })
                .build()
        }
    }

    @Test
    fun aViewerPageIsDecodedOnceAtScreenSizeAndNotRequestedAgainAfterItSettlesOrPages() = runSkikoComposeUiTest(PhoneWindow) {
        openSeries()
        reopen()
        mainClock.advanceTimeBy(SETTLE_MS)
        val tileSize = loads.first().size
        val onOpen = loads.filter { it.size != tileSize }
        val row = PhoneWindow.height * 0.4f
        onRoot().performTouchInput { swipe(Offset(PhoneWindow.width * 0.8f, row), Offset(PhoneWindow.width * 0.2f, row), 200) }
        repeat(SETTLE_FRAMES) { frame() }
        mainClock.advanceTimeBy(SETTLE_MS)
        val screen = Size(Dimension(PhoneWindow.width.toInt()), Dimension(PhoneWindow.height.toInt()))

        val (previews, overlay) = loads.filter { it.size != tileSize }.partition { it.size == PreviewSize }

        assertTrue(previews.isNotEmpty(), "no preview of the row is asked for at its own size: $overlay")
        assertTrue(previews.groupingBy { it.file }.eachCount().values.all { it <= LOAD_EVENTS }, "a preview is asked for again: $previews")
        assertTrue(onOpen.any { it.decoded && it.size == screen }, "the viewer decodes no page on open: $onOpen")
        assertEquals(setOf(screen), overlay.map(Load::size).toSet(), "a viewer page asks for a size other than the screen: $overlay")
        val decodes = overlay.filter { it.decoded }.groupingBy { it.file.substringBefore('-') + ".jpg" }.eachCount()
        val pages = setOf("photo_0.jpg", "photo_1.jpg", "photo_2.jpg")
        assertEquals(pages, decodes.keys, "the viewer decodes more than the current page and its neighbours: $decodes")
        assertTrue(decodes.values.all { it == 1 }, "a viewer page is decoded more than once: $decodes")
    }

    private companion object {
        val PreviewSize = Size(Dimension(68), Dimension(64))
        const val LOAD_EVENTS = 2
        const val SETTLE_MS = 1_000L
    }
}
