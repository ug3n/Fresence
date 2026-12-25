package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalLivePaused
import app.fresence.card.motion.RunCounter
import app.fresence.card.motion.RunGated
import app.fresence.uikit.FrameCount
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.runComposeUiTest
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.intercept.Interceptor
import coil3.request.ImageResult
import coil3.request.SuccessResult
import org.jetbrains.skia.Canvas
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

private class GatedGif :
    coil3.Image,
    RunGated {
    val changes = CopyOnWriteArrayList<Boolean>()
    override val runners = RunCounter { changes += it }
    override val size = 1L
    override val width = 10
    override val height = 10
    override val shareable = true

    override fun draw(canvas: Canvas) = Unit
}

private class GatedGifs(private val gif: GatedGif) : Interceptor {
    val requests = AtomicInteger()

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        if (chain.request.memoryCacheKey != null) return chain.proceed()
        requests.incrementAndGet()
        return SuccessResult(gif, chain.request, coil3.decode.DataSource.NETWORK)
    }
}

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class PictureRunTest {
    private val gif = GatedGif()
    private val gifs = GatedGifs(gif)
    private val animatedTiles = CopyOnWriteArrayList<String?>()

    @BeforeTest
    fun setUp() {
        SingletonImageLoader.setUnsafe { context -> ImageLoader.Builder(context).components { add(gifs) }.build() }
    }

    @AfterTest
    fun tearDown() = SingletonImageLoader.reset()

    @Test
    fun playsWhileVisibleAndStopsOffScreen() = runComposeUiTest {
        var offScreen by mutableStateOf(false)
        setContent {
            Box(Modifier.size(40.dp).offset(y = if (offScreen) 10_000.dp else 0.dp)) { Picture("gif", onError = {}, Modifier.size(40.dp)) }
        }
        waitUntil(timeoutMillis = 10_000) { gif.changes.toList() == listOf(true) }
        offScreen = true
        waitUntil(timeoutMillis = 10_000) { gif.changes.toList() == listOf(true, false) }
        offScreen = false
        waitUntil(timeoutMillis = 10_000) { gif.changes.toList() == listOf(true, false, true) }
        assertEquals(1, gifs.requests.get())
    }

    @Test
    fun holdsTheFrameWhileScrollingAndResumesWithoutANewRequest() = runComposeUiTest {
        var scrolling by mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalLivePaused provides { scrolling }) {
                Picture("gif", onError = {}, Modifier.size(40.dp))
            }
        }
        waitUntil(timeoutMillis = 10_000) { gif.changes.toList() == listOf(true) }
        scrolling = true
        waitUntil(timeoutMillis = 10_000) { gif.changes.toList() == listOf(true, false) }
        scrolling = false
        waitUntil(timeoutMillis = 10_000) { gif.changes.toList() == listOf(true, false, true) }
        assertEquals(1, gifs.requests.get())
    }

    @Test
    fun sharedGifRunsUntilTheLastVisiblePictureLeaves() = runComposeUiTest {
        var firstOffScreen by mutableStateOf(false)
        var secondOffScreen by mutableStateOf(false)
        setContent {
            Box(Modifier.size(40.dp).offset(y = if (firstOffScreen) 10_000.dp else 0.dp)) { Picture("gif", onError = {}, Modifier.size(40.dp)) }
            Box(Modifier.size(40.dp).offset(y = if (secondOffScreen) 10_000.dp else 60.dp)) { Picture("gif", onError = {}, Modifier.size(40.dp)) }
        }
        waitUntil(timeoutMillis = 10_000) { gif.changes.toList() == listOf(true) }
        firstOffScreen = true
        waitForIdle()
        assertEquals(listOf(true), gif.changes.toList())
        secondOffScreen = true
        waitUntil(timeoutMillis = 10_000) { gif.changes.toList() == listOf(true, false) }
    }

    @Test
    fun countsAnimatedTileOnlyWhileItRuns() = runComposeUiTest {
        var scrolling by mutableStateOf(false)
        val marks = FrameMarks { key, value -> if (key == FrameCount.ANIMATED_TILES.key) animatedTiles += value }
        setContent {
            CompositionLocalProvider(LocalFrameMarks provides marks, LocalLivePaused provides { scrolling }) {
                Picture("gif", onError = {}, Modifier.size(40.dp))
            }
        }
        waitUntil(timeoutMillis = 10_000) { animatedTiles.lastOrNull() == "1" }
        scrolling = true
        waitUntil(timeoutMillis = 10_000) { animatedTiles.lastOrNull() == "0" }
        scrolling = false
        waitUntil(timeoutMillis = 10_000) { animatedTiles.lastOrNull() == "1" }
    }
}
