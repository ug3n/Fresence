package app.fresence.card.tile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import org.jetbrains.skia.Data
import org.jetbrains.skia.Image as SkiaImage

class AnimatedDecoder(private val source: ImageSource, private val options: Options) : Decoder {
    override suspend fun decode(): DecodeResult {
        val bytes = source.source().let { s ->
            try {
                s.readByteArray()
            } finally {
                s.close()
            }
        }
        val codec = Codec.makeFromData(Data.makeFromBytes(bytes))
        if (codec.frameCount > 1) {
            requireAnimatedPixelBudget(codec.width, codec.height)
            return DecodeResult(AnimatedImage(codec), isSampled = false)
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

private val frameScope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

// Browsers stretch GIF delays of 10 ms and less to 100 ms; files made for the web count on it.
private const val BROWSER_CLAMPED_FRAME_MS = 10
private const val STRETCHED_FRAME_MS = 100L
private const val INFINITE_REPETITIONS = -1

class AnimatedImage(private val codec: Codec) : coil3.Image {
    private val frames = codec.framesInfo
    private val pixels = Bitmap().apply { allocPixels(codec.imageInfo) }
    private var index = 0
    private var loops = 0
    private var advancing = false
    internal var shown by mutableStateOf(frame(0))
        private set

    private var replaced: SkiaImage? = null

    override val size: Long get() = 2L * pixels.rowBytes * height
    override val width: Int get() = codec.width
    override val height: Int get() = codec.height
    override val shareable: Boolean get() = true

    override fun draw(canvas: Canvas) {
        replaced?.close()
        replaced = null
        canvas.drawImage(shown, 0f, 0f)
        if (!stopped() && !advancing) {
            advancing = true
            frameScope.launch { advance() }
        }
    }

    private fun stopped(): Boolean = codec.repetitionCount != INFINITE_REPETITIONS && loops >= codec.repetitionCount && index == frames.lastIndex

    private suspend fun advance() {
        delay(duration(frames[index].duration))
        val next = (index + 1) % frames.size
        if (next == 0) loops++
        val image = frame(next)
        replaced?.close()
        replaced = shown
        shown = image
        advancing = false
    }

    private fun frame(next: Int): SkiaImage {
        val prior = index
        val continues = next > 0 && prior == next - 1 && frames[prior].disposalMethod != AnimationDisposalMode.RESTORE_PREVIOUS
        if (continues) codec.readPixels(pixels, next, prior) else codec.readPixels(pixels, next)
        index = next
        return SkiaImage.makeFromBitmap(pixels)
    }

    private fun duration(ms: Int): Long = if (ms <= BROWSER_CLAMPED_FRAME_MS) STRETCHED_FRAME_MS else ms.toLong()
}
