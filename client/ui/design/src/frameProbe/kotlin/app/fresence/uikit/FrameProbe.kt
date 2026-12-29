package app.fresence.uikit

import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.unit.Density
import coil3.ImageLoader
import coil3.SingletonImageLoader
import kotlinx.coroutines.Dispatchers
import org.jetbrains.skia.Surface
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import androidx.compose.ui.test.captureToImage as captureFromSurface
import androidx.compose.ui.test.v2.runComposeUiTest as libraryComposeUiTest
import androidx.compose.ui.test.v2.runDesktopComposeUiTest as libraryDesktopComposeUiTest
import androidx.compose.ui.test.v2.runSkikoComposeUiTest as librarySkikoComposeUiTest

internal const val PROBE_STEP_MS = 4L

@OptIn(ExperimentalTestApi::class)
internal fun ComposeUiTest.framesRequested(windowMs: Long): Int {
    val recomposer = SkikoComposeUiTest::class.java.getDeclaredField("frameRecomposer").apply { isAccessible = true }.get(this)
    val clock = recomposer.javaClass.getDeclaredField("frameClock").apply { isAccessible = true }.get(recomposer) as BroadcastFrameClock
    var requested = 0
    repeat((windowMs / PROBE_STEP_MS).toInt()) {
        mainClock.advanceTimeBy(PROBE_STEP_MS, ignoreFrameDuration = true)
        if (clock.hasAwaiters) requested++
    }
    return requested
}

@OptIn(ExperimentalTestApi::class)
private val pixelSurface = runCatching {
    SkikoComposeUiTest::class.java.getDeclaredField("surface").apply { isAccessible = true }
}.getOrNull()
private val skipPixels = System.getProperty("twitchy.pixels") != "all"

@OptIn(ExperimentalTestApi::class)
private class BareScene(val test: SkikoComposeUiTest, val real: Any, val outer: BareScene?)

private var bare: BareScene? = null

/**
 * Runs [block] with the scene drawing its frames into a 1 px surface: layout, semantics, draw calls, timers and animations run as always,
 * but a frame's software raster, the most of a UI test's time, is skipped. [captureToImage] puts the real surface back for its own redraw,
 * so a check that reads pixels sees the same as before. `-Dtwitchy.pixels=all` draws every frame.
 */
@OptIn(ExperimentalTestApi::class)
suspend fun ComposeUiTest.withoutPixels(block: suspend ComposeUiTest.() -> Unit) {
    val restore = blankPixels()
    try {
        block()
    } finally {
        restore()
    }
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.blankPixels(): () -> Unit {
    val field = pixelSurface
    if (!skipPixels || field == null || this !is SkikoComposeUiTest || bare?.test === this) return {}
    val outer = bare
    val real = field.get(this)
    field.set(this, blankSurface)
    bare = BareScene(this, real, outer)
    return {
        field.set(this, real)
        bare = outer
    }
}

private val imageLoaderSlot by lazy {
    @Suppress("UNCHECKED_CAST")
    SingletonImageLoader::class.java.getDeclaredField("reference").apply { isAccessible = true }.get(null) as AtomicReference<Any?>
}
private val coilDefaultCheck by lazy {
    Class.forName("coil3.SingletonImageLoaderKt").getDeclaredMethod("isDefault", ImageLoader::class.java).apply { isAccessible = true }
}

/**
 * Runs [test] with a coil loader that fetches and decodes on the calling thread, so a pixel check never races coil's own threads.
 * A loader the test has set stays; coil's default one, left behind by an earlier class of the JVM, is replaced.
 */
private fun <T> loadingPicturesInPlace(test: () -> T): T {
    val found = imageLoaderSlot.get()
    if (found != null && !(found is ImageLoader && coilDefaultCheck.invoke(null, found) == true)) return test()
    var made: ImageLoader? = null
    val factory = SingletonImageLoader.Factory { context ->
        ImageLoader.Builder(context)
            .fetcherCoroutineContext(Dispatchers.Unconfined)
            .decoderCoroutineContext(Dispatchers.Unconfined)
            .build()
            .also { made = it }
    }
    imageLoaderSlot.set(factory)
    try {
        return test()
    } finally {
        if (!imageLoaderSlot.compareAndSet(factory, null)) made?.let { imageLoaderSlot.compareAndSet(it, null) }
    }
}

/** The library's runner with every frame drawn [withoutPixels] and [loadingPicturesInPlace]. */
@OptIn(ExperimentalTestApi::class)
fun runComposeUiTest(
    effectContext: CoroutineContext = EmptyCoroutineContext,
    runTestContext: CoroutineContext = EmptyCoroutineContext,
    testTimeout: Duration = 60.seconds,
    block: suspend ComposeUiTest.() -> Unit,
) = loadingPicturesInPlace { libraryComposeUiTest(effectContext, runTestContext, testTimeout) { withoutPixels(block) } }

/** The library's runner with every frame drawn [withoutPixels] and [loadingPicturesInPlace]. */
@OptIn(ExperimentalTestApi::class)
fun runSkikoComposeUiTest(
    size: Size = Size(DEFAULT_TEST_WIDTH, DEFAULT_TEST_HEIGHT),
    density: Density = Density(1f),
    effectContext: CoroutineContext = EmptyCoroutineContext,
    runTestContext: CoroutineContext = EmptyCoroutineContext,
    testTimeout: Duration = 60.seconds,
    block: suspend ComposeUiTest.() -> Unit,
) = loadingPicturesInPlace {
    librarySkikoComposeUiTest(size, density, effectContext, runTestContext, testTimeout) { withoutPixels(block) }
}

/** The library's runner with every frame drawn [withoutPixels] and [loadingPicturesInPlace]. */
@OptIn(ExperimentalTestApi::class)
fun runDesktopComposeUiTest(
    width: Int = DEFAULT_TEST_WIDTH.toInt(),
    height: Int = DEFAULT_TEST_HEIGHT.toInt(),
    effectContext: CoroutineContext = EmptyCoroutineContext,
    runTestContext: CoroutineContext = EmptyCoroutineContext,
    testTimeout: Duration = 60.seconds,
    block: suspend ComposeUiTest.() -> Unit,
) = loadingPicturesInPlace {
    libraryDesktopComposeUiTest(width, height, effectContext, runTestContext, testTimeout) { withoutPixels(block) }
}

private const val DEFAULT_TEST_WIDTH = 1024f
private const val DEFAULT_TEST_HEIGHT = 768f

/** The library's capture, which redraws the scene before the snapshot, made on the real surface while [withoutPixels] holds the blank one. */
@OptIn(ExperimentalTestApi::class)
fun SemanticsNodeInteraction.captureToImage(): ImageBitmap {
    val scene = bare ?: return captureFromSurface()
    val field = checkNotNull(pixelSurface)
    field.set(scene.test, scene.real)
    try {
        return captureFromSurface()
    } finally {
        field.set(scene.test, blankSurface)
    }
}

@OptIn(ExperimentalTestApi::class)
private val redrawScene by lazy { SkikoComposeUiTest::class.java.getDeclaredMethod("redraw").apply { isAccessible = true } }

/** The whole window, the member `captureToImage` of a test made while [withoutPixels] holds the blank surface. */
@OptIn(ExperimentalTestApi::class)
fun SkikoComposeUiTest.captureWindow(): ImageBitmap {
    val scene = generateSequence(bare) { it.outer }.firstOrNull { it.test === this } ?: return captureToImage()
    val field = checkNotNull(pixelSurface)
    waitForIdle()
    field.set(scene.test, scene.real)
    try {
        redrawScene.invoke(this)
        return captureToImage()
    } finally {
        field.set(scene.test, blankSurface)
    }
}

private val blankSurface by lazy { Surface.makeRasterN32Premul(1, 1) }
