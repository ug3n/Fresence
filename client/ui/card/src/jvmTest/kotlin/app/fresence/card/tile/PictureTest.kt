@file:Suppress("ktlint:compose:mutable-state-autoboxing")

package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.motion.LocalTilesShown
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.uikit.FrameCount
import app.fresence.uikit.FrameMarks
import app.fresence.uikit.LocalFrameMarks
import app.fresence.uikit.LocalNow
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.Motion
import coil3.EventListener
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import coil3.annotation.DelicateCoilApi
import coil3.asImage
import coil3.decode.Decoder
import coil3.intercept.Interceptor
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import coil3.request.ImageRequest
import coil3.request.ImageResult
import coil3.request.Options
import coil3.request.SuccessResult
import fresence.content.v1.Background
import fresence.content.v1.ElementRef
import fresence.content.v1.MeasureTile
import fresence.content.v1.Widget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Surface
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val PHOTO_WIDTH = 1280
private const val PHOTO_HEIGHT = 522
private const val HOLD_FRAMES = (Motion.ChangeHoldMs / 16).toInt()

private fun Color.isAGifFrame() = alpha == 1f && (red > 0.5f || blue > 0.5f)

private fun Color.isWhollyRed() = red > 0f && green == 0f && blue == 0f

private class HoldAfterFirstLoad : Interceptor {
    private val loads = AtomicInteger()

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        if (loads.getAndIncrement() > 0) awaitCancellation()
        return chain.proceed()
    }
}

private class HoldUntil(private val release: CompletableDeferred<Unit>) : Interceptor {
    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        release.await()
        return chain.proceed()
    }
}

private class AndroidLikeAnimations : Interceptor {
    private val loads = AtomicInteger()

    override suspend fun intercept(chain: Interceptor.Chain): ImageResult {
        if (chain.request.memoryCacheKey != null) return chain.proceed()
        if (loads.getAndIncrement() > 0) awaitCancellation()
        return chain.withRequest(chain.request.newBuilder().memoryCachePolicy(CachePolicy.DISABLED).build()).proceed()
    }
}

@OptIn(ExperimentalTestApi::class, DelicateCoilApi::class)
class PictureTest {
    private val loadedWidths = CopyOnWriteArrayList<Int>()
    private val decodes = AtomicInteger()
    private lateinit var photo: String

    @BeforeTest
    fun setUp() {
        val file = File.createTempFile("picture", ".jpg").apply { deleteOnExit() }
        Surface.makeRasterN32Premul(PHOTO_WIDTH, PHOTO_HEIGHT).use { surface ->
            file.writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.JPEG)!!.bytes)
        }
        photo = file.path
        SingletonImageLoader.setUnsafe { context ->
            ImageLoader.Builder(context).components { add(CoalescedLoads()) }.eventListener(object : EventListener() {
                override fun decodeStart(request: ImageRequest, decoder: Decoder, options: Options) {
                    decodes.incrementAndGet()
                }

                override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                    loadedWidths += result.image.width
                }
            }).build()
        }
    }

    @AfterTest
    fun tearDown() = SingletonImageLoader.reset()

    @Test
    fun reloadsSharperAfterGrowing() = runComposeUiTest {
        var big by mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(3f)) {
                Box(Modifier.size(if (big) 300.dp else 40.dp)) { Picture(photo, onError = {}, Modifier.fillMaxSize()) }
            }
        }
        waitUntil(timeoutMillis = 10_000) { loadedWidths.isNotEmpty() }
        assertTrue(loadedWidths.single() < PHOTO_WIDTH / 2)
        big = true
        mainClock.advanceTimeBy(1_000)
        waitUntil(timeoutMillis = 10_000) { loadedWidths.last() == PHOTO_WIDTH }
    }

    @Test
    fun aPictureWithADecodeSizeIsLoadedOnceAtThatSizeWhileItsSlotGrows() = runComposeUiTest {
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(PlatformContext.INSTANCE)
                .fetcherCoroutineContext(Dispatchers.Unconfined)
                .decoderCoroutineContext(Dispatchers.Unconfined)
                .eventListener(object : EventListener() {
                    override fun onSuccess(request: ImageRequest, result: SuccessResult) {
                        loadedWidths += result.image.width
                    }
                }).build(),
        )
        var big by mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(3f)) {
                Box(Modifier.size(if (big) 300.dp else 40.dp)) {
                    Picture(photo, onError = {}, Modifier.fillMaxSize(), decodeSize = IntSize(PHOTO_WIDTH, PHOTO_HEIGHT))
                }
            }
        }
        mainClock.advanceTimeBy(100)
        big = true
        mainClock.advanceTimeBy(1_000)
        assertEquals(listOf(PHOTO_WIDTH), loadedWidths.toList())
    }

    @Test
    fun largerPictureSkipsSmallerCachedCopy() = runComposeUiTest {
        var large by mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(3f)) {
                key(large) {
                    Box(Modifier.size(if (large) 300.dp else 40.dp)) { Picture(photo, onError = {}, Modifier.fillMaxSize()) }
                }
            }
        }
        waitUntil(timeoutMillis = 10_000) { loadedWidths.isNotEmpty() }
        large = true
        mainClock.advanceTimeBy(1_000)
        waitUntil(timeoutMillis = 10_000) { loadedWidths.last() == PHOTO_WIDTH }
    }

    @Test
    fun aGrownPictureKeepsItsSharpImageWhileReloadingAfterATinyThumbReplacedItInTheCache() = runComposeUiTest {
        val striped = File.createTempFile("striped", ".png").apply { deleteOnExit() }
        Surface.makeRasterN32Premul(400, 400).use { surface ->
            surface.canvas.clear(Color.Black.toArgb())
            val white = org.jetbrains.skia.Paint().apply { color = Color.White.toArgb() }
            for (x in 0 until 400 step 32) surface.canvas.drawRect(org.jetbrains.skia.Rect.makeXYWH(x.toFloat(), 0f, 16f, 400f), white)
            striped.writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
        }
        var holding = false
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).components {
            add(Interceptor { chain -> if (holding) awaitCancellation() else chain.proceed() })
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        var big by mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(1f)) {
                Box(Modifier.size(if (big) 360.dp else 200.dp).testTag("picture")) { Picture(striped.path, onError = {}, Modifier.fillMaxSize()) }
            }
        }
        waitUntil(timeoutMillis = 10_000) { loader.memoryCache!!.size > 0 }
        mainClock.autoAdvance = false
        val thumb = org.jetbrains.skia.Bitmap().apply {
            allocN32Pixels(4, 4)
            erase(Color.Red.toArgb())
        }
        loader.memoryCache!![MemoryCache.Key(striped.path)] = MemoryCache.Value(thumb.asImage())
        holding = true
        big = true
        mainClock.advanceTimeBy(1_000)
        repeat(3) { mainClock.advanceTimeByFrame() }
        val pixels = onNodeWithTag("picture").captureToImage().toPixelMap()
        val row = (0 until pixels.width step 4).map { pixels[it, pixels.height / 2] }
        assertTrue(row.none { it.red > 0.9f && it.green < 0.1f }, "the picture fell back to the red thumb while reloading")
        assertTrue(row.any { it.red > 0.9f && it.green > 0.9f } && row.any { it.red < 0.1f }, "the stripes stay on screen while reloading")
    }

    @Test
    fun gifShowsAtOnceInANewPictureWhileItDecodes() = runComposeUiTest {
        val gif = File.createTempFile("picture", ".gif").apply { deleteOnExit() }
        gif.writeBytes(javaClass.getResource("/animated.gif")!!.readBytes())
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).components {
            add(AndroidLikeAnimations())
            add(AnimatedDecoder.Factory())
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        var screen by mutableStateOf(0)
        setContent {
            key(screen) {
                Box(Modifier.size(40.dp).testTag("picture")) { Picture(gif.path, onError = {}, Modifier.fillMaxSize()) }
            }
        }
        waitUntil(timeoutMillis = 10_000) { loader.memoryCache!!.size > 0 }
        mainClock.autoAdvance = false
        screen = 1
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        val pixels = onNodeWithTag("picture").captureToImage().toPixelMap()
        val center = pixels[pixels.width / 2, pixels.height / 2]
        assertTrue(center.isAGifFrame(), "center=$center")
    }

    @Test
    fun aPictureReadFromDiskAfterARestartShowsWithoutFadingIn() = runComposeUiTest {
        val gif = File.createTempFile("picture", ".gif").apply { deleteOnExit() }
        gif.writeBytes(javaClass.getResource("/animated.gif")!!.readBytes())
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).components { add(AnimatedDecoder.Factory()) }.build()
        SingletonImageLoader.setUnsafe(loader)
        mainClock.autoAdvance = false
        setContent {
            Box(Modifier.size(40.dp).testTag("picture")) { Picture(gif.path, onError = {}, Modifier.fillMaxSize()) }
        }
        mainClock.advanceTimeByFrame()
        waitUntil(timeoutMillis = 10_000) { loader.memoryCache!!.size > 0 }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        val pixels = onNodeWithTag("picture").captureToImage().toPixelMap()
        val center = pixels[pixels.width / 2, pixels.height / 2]
        assertTrue(center.isAGifFrame(), "center=$center")
    }

    @Test
    fun aJustPostedPictureDecodedAfterABlankFrameFadesIn() = runComposeUiTest {
        val gif = File.createTempFile("picture", ".gif").apply { deleteOnExit() }
        gif.writeBytes(javaClass.getResource("/animated.gif")!!.readBytes())
        val gate = CompletableDeferred<Unit>()
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).components {
            add(
                Interceptor { chain ->
                    gate.await()
                    chain.proceed()
                },
            )
            add(AnimatedDecoder.Factory())
        }.build()
        SingletonImageLoader.setUnsafe(loader)
        mainClock.autoAdvance = false
        setContent {
            Box(Modifier.size(40.dp).testTag("picture")) { Picture(gif.path, onError = {}, Modifier.fillMaxSize(), fadeAfterBlank = true) }
        }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        gate.complete(Unit)
        waitUntil(timeoutMillis = 10_000) { loader.memoryCache!!.size > 0 }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        fun center() = onNodeWithTag("picture").captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2] }
        assertTrue(center().alpha < 1f, "center=${center()}")
        mainClock.advanceTimeBy(1_000)
        assertTrue(center().isAGifFrame(), "center=${center()}")
    }

    @Test
    fun aWarmedNeighbourPhotoDoesNotDecodeWhenItsRoomBecomesVisible() = runComposeUiTest {
        val shown = mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalTilesShown provides shown) {
                Box(Modifier.size(120.dp)) { Picture(photo, onError = {}, Modifier.fillMaxSize()) }
            }
        }
        waitUntil(timeoutMillis = 10_000) { loadedWidths.isNotEmpty() }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(1, decodes.get(), "the neighbour photo decodes while its room is hidden")
        shown.value = true
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(1, decodes.get(), "crossing into a warm room must reuse its photo")
        shown.value = false
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(1, decodes.get(), "leaving the room must keep the same photo")
    }

    @Test
    fun aWarmedNeighbourGifKeepsItsAnimationLimitUntilItsRoomBecomesVisible() = runComposeUiTest {
        val gif = File.createTempFile("picture", ".gif").apply { deleteOnExit() }
        gif.writeBytes(javaClass.getResource("/animated.gif")!!.readBytes())
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).components { add(AnimatedDecoder.Factory()) }.build()
        SingletonImageLoader.setUnsafe(loader)
        val shown = mutableStateOf(false)
        val animatedTiles = CopyOnWriteArrayList<String?>()
        val marks = FrameMarks { key, value -> if (key == FrameCount.ANIMATED_TILES.key) animatedTiles += value }
        setContent {
            CompositionLocalProvider(LocalTilesShown provides shown, LocalAnimationLimit provides 1.seconds, LocalFrameMarks provides marks) {
                Picture(gif.path, onError = {}, Modifier.size(40.dp))
            }
        }
        waitUntil(timeoutMillis = 10_000) { loader.memoryCache!![MemoryCache.Key("${gif.path}#still")] != null }
        mainClock.advanceTimeBy(2_000)
        waitForIdle()
        assertTrue("1" !in animatedTiles, "warming a hidden GIF must not start playback")
        shown.value = true
        waitUntil(timeoutMillis = 10_000) { animatedTiles.lastOrNull() == "1" }
        mainClock.advanceTimeBy(2_000)
        waitUntil(timeoutMillis = 10_000) { animatedTiles.lastOrNull() == "0" }
    }

    @Test
    fun loadsOnceWhenSizeHolds() = runComposeUiTest {
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(3f)) {
                Box(Modifier.size(300.dp)) { Picture(photo, onError = {}, Modifier.fillMaxSize()) }
            }
        }
        waitUntil(timeoutMillis = 10_000) { loadedWidths.isNotEmpty() }
        mainClock.advanceTimeBy(1_000)
        waitForIdle()
        assertEquals(listOf(PHOTO_WIDTH), loadedWidths.toList())
    }

    @Test
    fun theLaunchRevealWaitsForAPictureStillLoading() = runComposeUiTest {
        val release = CompletableDeferred<Unit>()
        SingletonImageLoader.setUnsafe(
            ImageLoader.Builder(PlatformContext.INSTANCE).components {
                add(CoalescedLoads())
                add(HoldUntil(release))
            }.build(),
        )
        var settled = false
        setContent {
            Box(Modifier.size(60.dp)) { Picture(photo, onError = {}, Modifier.fillMaxSize()) }
            LaunchedEffect(Unit) {
                SingletonImageLoader.get(PlatformContext.INSTANCE).awaitPicturesSettled(10.seconds)
                settled = true
            }
        }
        mainClock.advanceTimeBy(1_000)
        assertFalse(settled, "a load still running must hold the reveal")
        release.complete(Unit)
        waitUntil(timeoutMillis = 10_000) {
            mainClock.advanceTimeByFrame()
            settled
        }
    }

    @Test
    fun equalTilesOfOneUrlDecodeOnce() = runComposeUiTest {
        setContent {
            Row { repeat(4) { Box(Modifier.size(60.dp)) { Picture(photo, onError = {}, Modifier.fillMaxSize()) } } }
        }
        waitUntil(timeoutMillis = 10_000) { loadedWidths.size == 4 }
        assertEquals(1, decodes.get())
    }

    @Test
    fun largerPictureShowsSmallerCachedCopyWhileItDecodes() = runComposeUiTest {
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).components { add(HoldAfterFirstLoad()) }.build()
        SingletonImageLoader.setUnsafe(loader)
        var large by mutableStateOf(false)
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(3f)) {
                key(large) {
                    Box(Modifier.size(if (large) 300.dp else 40.dp).testTag("picture")) { Picture(photo, onError = {}, Modifier.fillMaxSize()) }
                }
            }
        }
        waitUntil(timeoutMillis = 10_000) { loader.memoryCache!!.size > 0 }
        mainClock.autoAdvance = false
        large = true
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        val pixels = onNodeWithTag("picture").captureToImage().toPixelMap()
        assertEquals(1f, pixels[pixels.width / 2, pixels.height / 2].alpha)
    }

    private inner class BackgroundRig(private val test: ComposeUiTest, first: String?) {
        val gates = mutableMapOf<String, CompletableDeferred<Unit>>()
        val loader = ImageLoader.Builder(PlatformContext.INSTANCE).components {
            add(
                Interceptor { chain ->
                    gates[chain.request.data]?.await()
                    chain.proceed()
                },
            )
        }.build()
        var background by mutableStateOf(first)

        init {
            SingletonImageLoader.setUnsafe(loader)
            test.mainClock.autoAdvance = false
            test.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalNow provides mutableStateOf(Instant.parse("2026-10-01T12:00:00Z"))) {
                        val widget = Widget(
                            measure = MeasureTile(ref = ElementRef(element = "none")),
                            background = background?.let { Background(url = it) },
                        )
                        val view = WidgetView(widget, WidgetState.Shown(emptyMap(), null, offline = false), null)
                        WidgetTile(view, null, null, false, Modifier.size(100.dp).testTag("tile"))
                    }
                }
            }
        }

        fun coloured(color: Color) = File.createTempFile("background", ".png").apply {
            deleteOnExit()
            Surface.makeRasterN32Premul(PHOTO_HEIGHT, PHOTO_HEIGHT).use { surface ->
                surface.canvas.clear(color.toArgb())
                writeBytes(surface.makeImageSnapshot().encodeToData(EncodedImageFormat.PNG)!!.bytes)
            }
        }.path

        fun look() = test.onNodeWithTag("tile").captureToImage().toPixelMap()[25, 25]

        fun frames(count: Int = 2) = repeat(count) { test.mainClock.advanceTimeByFrame() }

        fun settle() {
            test.mainClock.advanceTimeBy(1_000)
        }

        fun framesUntil(shows: (Color) -> Boolean): Color {
            test.waitUntil(timeoutMillis = 10_000) {
                test.mainClock.advanceTimeByFrame()
                shows(look())
            }
            return look()
        }

        fun load(path: String) {
            gates.getValue(path).complete(Unit)
            test.waitUntil(timeoutMillis = 10_000) { loader.memoryCache!!.keys.any { path in it.key } }
        }

        fun hold(path: String) = path.also { gates[it] = CompletableDeferred() }
    }

    @Test
    fun aTileWhoseBackgroundChangesKeepsTheOldPictureUntilTheNewOneHasDrawn() = runComposeUiTest {
        val rig = BackgroundRig(this, null)
        val first = rig.coloured(Color.Red)
        val second = rig.hold(rig.coloured(Color.Blue))
        rig.background = first
        val old = rig.framesUntil { it.isWhollyRed() }
        rig.background = second
        rig.frames(5)
        assertEquals(old, rig.look(), "the old picture must stay while the new one loads")
        rig.load(second)
        val mixed = rig.framesUntil { it != old }
        assertTrue(mixed.red > 0f && mixed.blue > 0f, "the new picture starts fading in over the old one, first=$mixed")
        rig.settle()
        val new = rig.look()
        assertTrue(new != old && new.alpha == 1f, "old=$old new=$new")
    }

    @Test
    fun aTileWhoseBackgroundChangesFromPlainFillKeepsItsFillUntilThePictureHasDrawn() = runComposeUiTest {
        val rig = BackgroundRig(this, null)
        val picture = rig.hold(rig.coloured(Color.Blue))
        rig.settle()
        val fill = rig.look()
        rig.background = picture
        rig.frames(5)
        assertEquals(fill, rig.look(), "the fill must stay while the picture loads")
        rig.load(picture)
        val partway = rig.framesUntil { it != fill }
        rig.settle()
        val whole = rig.look()
        assertTrue(partway != whole, "the picture starts fading in over the fill, first=$partway")
        assertTrue(whole != fill && whole.alpha == 1f, "fill=$fill now=$whole")
    }

    @Test
    fun aTileWhoseBackgroundChangesToPlainFillShowsTheFillAtOnce() = runComposeUiTest {
        val rig = BackgroundRig(this, null)
        val picture = rig.hold(rig.coloured(Color.Blue))
        rig.settle()
        val fill = rig.look()
        rig.background = picture
        rig.frames()
        rig.load(picture)
        rig.framesUntil { it != fill }
        rig.settle()
        rig.background = null
        rig.frames()
        assertEquals(fill, rig.look(), "the fill must replace the picture without a fade")
    }
}
