package app.fresence.card.tile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.IntSize
import coil3.ImageLoader
import coil3.decode.DecodeResult
import coil3.decode.Decoder
import coil3.decode.ImageSource
import coil3.decode.SkiaImageDecoder
import coil3.fetch.SourceFetchResult
import coil3.request.Options
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import okio.Buffer
import okio.BufferedSource
import okio.ByteString.Companion.encodeUtf8
import org.jetbrains.skia.AnimationDisposalMode
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.Canvas
import org.jetbrains.skia.Codec
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.Data
import org.jetbrains.skia.FilterMipmap
import org.jetbrains.skia.FilterMode
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.MipmapMode
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import org.jetbrains.skia.Image as SkiaImage

class AnimatedDecoder(private val source: ImageSource, private val options: Options) : Decoder {
    override suspend fun decode(): DecodeResult {
        val bytes = source.source().use { it.readByteArray() }
        val codec = Codec.makeFromData(Data.makeFromBytes(bytes))
        if (codec.frameCount > 1) {
            requireAnimatedPixelBudget(codec.width, codec.height)
            val frameSize = animatedFrameSize(codec.width, codec.height, options)
            return DecodeResult(AnimatedImage(codec, frameSize), isSampled = frameSize != codec.wholeSize)
        }
        val copy = ImageSource(Buffer().write(bytes), options.fileSystem)
        return SkiaImageDecoder(copy, options).decode()
    }

    class Factory : Decoder.Factory {
        override fun create(result: SourceFetchResult, options: Options, imageLoader: ImageLoader): Decoder? =
            if (mayAnimate(result.source.source())) AnimatedDecoder(result.source, options) else null
    }
}

private val GIF = "GIF8".encodeUtf8()
private val RIFF = "RIFF".encodeUtf8()
private val WEBP = "WEBP".encodeUtf8()

private fun mayAnimate(source: BufferedSource): Boolean = source.rangeEquals(0, GIF) || source.rangeEquals(0, RIFF) && source.rangeEquals(8, WEBP)

private val frameScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

// Browsers stretch GIF delays of 10 ms and less to 100 ms; files made for the web count on it.
private const val BROWSER_CLAMPED_FRAME_MS = 10
private const val STRETCHED_FRAME_MS = 100L
private const val INFINITE_REPETITIONS = -1
private val FrameSampling = FilterMipmap(FilterMode.LINEAR, MipmapMode.LINEAR)

private val Codec.wholeSize: IntSize get() = IntSize(width, height)

private fun ImageInfo.premultiplied(): ImageInfo = if (colorAlphaType == ColorAlphaType.UNPREMUL) withColorAlphaType(ColorAlphaType.PREMUL) else this

class HeldImages(val count: Int, val bytes: Long)

// Pixels live in native memory that only the GC frees with the wrapper, so unreachable but uncollected images count too.
private val held: MutableSet<AnimatedImage> = Collections.synchronizedSet(Collections.newSetFromMap(WeakHashMap()))

fun heldAnimatedImages(): HeldImages = synchronized(held) { HeldImages(held.size, held.sumOf { it.size }) }

class AnimatedImage(private val codec: Codec, private val frameSize: IntSize = codec.wholeSize, private val scope: CoroutineScope = frameScope) : coil3.Image {
    private val frames = codec.framesInfo
    private val pixels = Bitmap().apply { allocPixels(codec.imageInfo.premultiplied()) }
    private val frameInfo = pixels.imageInfo.withWidthHeight(frameSize.width, frameSize.height)
    private var index = 0
    private var loops = 0
    private val advancing = AtomicBoolean(false)

    // Each frame is a native copy that the GC frees only with its tiny JVM wrapper, so a replaced
    // frame is closed by hand at the next draw: draws run on the UI thread one at a time, and the
    // shown frame and the replaced one change together, so a draw never closes what it draws.
    // A recorded picture holds its own reference.
    private class Frames(val shown: SkiaImage, val replaced: SkiaImage? = null)

    private val current = AtomicReference(Frames(frame(0)))
    private var advanced by mutableIntStateOf(0)

    internal val shown: SkiaImage get() = current.get().shown

    init {
        held.add(this)
    }

    override val size: Long get() = pixels.computeByteSize().toLong() + frameInfo.computeMinByteSize()
    override val width: Int get() = frameSize.width
    override val height: Int get() = frameSize.height
    override val shareable: Boolean get() = true

    override fun draw(canvas: Canvas) {
        redrawOnNextFrame()
        val drawn = current.getAndUpdate { if (it.replaced == null) it else Frames(it.shown) }
        drawn.replaced?.close()
        canvas.drawImage(drawn.shown, 0f, 0f)
        if (!stopped() && advancing.compareAndSet(false, true)) scope.launch { advance() }
    }

    private fun stopped(): Boolean = codec.repetitionCount != INFINITE_REPETITIONS && loops >= codec.repetitionCount && index == frames.lastIndex

    private suspend fun advance() {
        delay(duration(frames[index].duration))
        val next = (index + 1) % frames.size
        if (next == 0) loops++
        val image = frame(next)
        current.getAndUpdate { Frames(image, replaced = it.shown) }.replaced?.close()
        advanced++
        advancing.set(false)
    }

    private fun redrawOnNextFrame() {
        advanced
    }

    private fun frame(next: Int): SkiaImage {
        val prior = index
        val continues = next > 0 && prior == next - 1 && frames[prior].disposalMethod != AnimationDisposalMode.RESTORE_PREVIOUS
        if (continues) codec.readPixels(pixels, next, prior) else codec.readPixels(pixels, next)
        index = next
        return if (frameSize == codec.wholeSize) SkiaImage.makeFromBitmap(pixels) else sampledFrame()
    }

    private fun sampledFrame(): SkiaImage = Bitmap().use { sampled ->
        sampled.allocPixels(frameInfo)
        checkNotNull(pixels.peekPixels()).use { from ->
            checkNotNull(sampled.peekPixels()).use { to -> from.scalePixels(to, FrameSampling) }
        }
        SkiaImage.makeFromBitmap(sampled.setImmutable())
    }

    private fun duration(ms: Int): Long = if (ms <= BROWSER_CLAMPED_FRAME_MS) STRETCHED_FRAME_MS else ms.toLong()
}
