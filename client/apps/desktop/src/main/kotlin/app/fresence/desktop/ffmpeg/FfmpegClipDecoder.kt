package app.fresence.desktop.ffmpeg

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.unit.IntSize
import app.fresence.client.media.ClipThumbnails
import app.fresence.desktop.ProcessLog
import app.fresence.desktop.next
import app.fresence.desktop.scaledTo
import app.fresence.media.ClipDecoder
import app.fresence.media.Lease
import app.fresence.media.Leases
import app.fresence.media.SeekRequest
import app.fresence.media.useValue
import app.fresence.model.LocalFile
import app.fresence.thumbhash.THUMBHASH_MAX_SIDE
import app.fresence.thumbhash.argbToThumbHash
import app.fresence.ui.room.clip.CLIP_LONG_SIDE
import app.fresence.ui.room.clip.clipSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameGrabber
import org.bytedeco.javacv.FFmpegLogCallback
import org.bytedeco.javacv.Frame
import org.bytedeco.javacv.FrameGrabber
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.Image
import org.jetbrains.skia.ImageInfo
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.Mixer
import javax.sound.sampled.SourceDataLine
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds
import kotlin.time.TimeSource

private const val BYTES_PER_PIXEL = 4
private const val QUARTERS = 4
private const val QUARTER_DEGREES = 90.0
private const val SAMPLE_BITS = 16
private const val NANOS_PER_MICRO = 1_000L
private const val NANOS_PER_MILLI = 1_000_000L
private const val ONE_THREAD = 1

internal val quietFfmpeg by lazy {
    avutil.av_log_set_level(avutil.AV_LOG_ERROR)
    FFmpegLogCallback.set()
}

object FfmpegClipDecoder : ClipDecoder {
    private val players = AtomicInteger()
    val playing: Int get() = players.get()

    override fun firstFrame(file: String): ImageBitmap? = decoding(file) {
        openGrabber(file, sound = false, threads = ONE_THREAD).useValue { it.grabImage()?.toImageBitmap(it.quarters) }
    }

    override fun hasSound(file: String): Boolean = decoding(file) {
        openGrabber(file, sound = false, threads = ONE_THREAD).useValue { it.audioChannels > 0 }
    }

    override suspend fun play(
        file: String,
        sound: Boolean,
        limit: Duration?,
        pausedAt: StateFlow<Duration?>,
        show: (frame: ImageBitmap, position: Duration, length: Duration) -> Unit,
    ) = play(file, sound, limit, pausedAt, MutableStateFlow(null), MutableStateFlow(false), MutableStateFlow(IntSize.Zero), show)

    override suspend fun play(
        file: String,
        sound: Boolean,
        limit: Duration?,
        pausedAt: StateFlow<Duration?>,
        lastSeek: StateFlow<SeekRequest?>,
        muted: StateFlow<Boolean>,
        box: StateFlow<IntSize>,
        show: (frame: ImageBitmap, position: Duration, length: Duration) -> Unit,
    ): Unit = decoding(file) {
        players.incrementAndGet()
        try {
            playback(file, sound, limit, Steering(pausedAt, lastSeek), muted, box, show)
        } finally {
            players.decrementAndGet()
        }
    }

    private suspend fun playback(
        file: String,
        sound: Boolean,
        limit: Duration?,
        steering: Steering,
        muted: StateFlow<Boolean>,
        box: StateFlow<IntSize>,
        show: (frame: ImageBitmap, position: Duration, length: Duration) -> Unit,
    ) {
        openPlayback(file, sound).useValue { grabber ->
            val line = if (sound && grabber.audioChannels > 0) openLineOrSilent(grabber) else null
            var pixels: FramePixels? = null
            val stopAfter = limit?.let { TimeSource.Monotonic.markNow() + it }
            val length = grabber.lengthInTime.microseconds
            val quarters = grabber.quarters
            val source = IntSize(grabber.imageWidth, grabber.imageHeight)
            val buffersFor = { frame: Frame ->
                (pixels?.takeIf { it.fits(frame) } ?: FramePixels(frame.imageWidth, frame.imageHeight, quarters).also { pixels = it }).apply { copy(frame) }
            }
            var shownAt: Duration? = null
            try {
                do {
                    var startedAt = System.nanoTime()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        grabber.cover(box.value, source, quarters)
                        if (steering.holds) {
                            line?.stop()
                            val sought = grabber.holdPaused(steering, from = shownAt) { frame, at ->
                                val buffers = buffersFor(frame)
                                shownAt = at
                                withContext(Dispatchers.Main) { show(buffers.publish(), at, length) }
                            }
                            if (sought) line?.flush()
                            startedAt = System.nanoTime() - grabber.timestamp * NANOS_PER_MICRO
                            line?.start()
                        }
                        val frame = (if (line != null) grabber.grab() else grabber.grabImage()) ?: break
                        frame.samples?.let { line?.write(it, silent = muted.value) }
                        if (frame.image != null) {
                            val buffers = buffersFor(frame)
                            val wait = (startedAt + frame.timestamp * NANOS_PER_MICRO - System.nanoTime()) / NANOS_PER_MILLI
                            if (wait > 0) delay(wait)
                            shownAt = frame.timestamp.microseconds
                            withContext(Dispatchers.Main) { show(buffers.publish(), frame.timestamp.microseconds, length) }
                        }
                    }
                    if (!sound) grabber.timestamp = 0L
                } while (!sound && stopAfter?.hasPassedNow() != true)
                line?.drain()
            } finally {
                line?.close()
            }
        }
    }
}

internal class ThumbFrame(val width: Int, val height: Int, val argb: IntArray)

object FfmpegClipFrameExtractor : ClipThumbnails {
    override fun thumbhash(file: LocalFile): ByteString? = firstFrame(file.path)?.let { argbToThumbHash(it.width, it.height, it.argb).toByteString() }

    internal fun firstFrame(path: String): ThumbFrame? = try {
        openGrabber(path, sound = false, threads = ONE_THREAD).useValue { it.grabImage()?.toImage(it.quarters) }?.use { it.toThumbFrame(THUMBHASH_MAX_SIDE) }
    } catch (_: FrameGrabber.Exception) {
        null
    }
}

private fun Frame.toImage(quarters: Int): Image = FramePixels(imageWidth, imageHeight, quarters).apply { copy(this@toImage) }.image()

internal fun Image.toThumbFrame(maxSide: Int): ThumbFrame = scaledTo(maxSide).use { surface ->
    surface.makeImageSnapshot().use { scaled ->
        val argb = IntArray(scaled.width * scaled.height)
        val pixels = Bitmap.makeFromImage(scaled).use { it.readPixels() } ?: error("scaled frame has no pixels")
        ByteBuffer.wrap(pixels).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer().get(argb)
        ThumbFrame(scaled.width, scaled.height, argb)
    }
}

internal val FFmpegFrameGrabber.quarters: Int
    get() = displayRotation.takeUnless { it.isNaN() }?.let { Math.floorMod((-it / QUARTER_DEGREES).roundToInt(), QUARTERS) } ?: 0

private fun FFmpegFrameGrabber.cover(box: IntSize, source: IntSize, quarters: Int) {
    if (box.width <= 0 || box.height <= 0) return
    val sideways = quarters % 2 == 1
    val upright = if (sideways) IntSize(source.height, source.width) else source
    val scale = max(box.width.toDouble() / upright.width, box.height.toDouble() / upright.height)
    val width = max(box.width, (upright.width * scale).roundToInt())
    val height = max(box.height, (upright.height * scale).roundToInt())
    imageWidth = if (sideways) height else width
    imageHeight = if (sideways) width else height
}

// A seek can be released while the decoder is still on an earlier target; it stays owed until its position is reached.
private class Steering(val pausedAt: StateFlow<Duration?>, private val lastSeek: StateFlow<SeekRequest?>) {
    private var answered: SeekRequest? = null

    // Compared by instance: one scrub moves its target under one id, and A, B, A must be owed again.
    val owed: Duration? get() = lastSeek.value?.takeIf { it !== answered }?.at

    val holds: Boolean get() = pausedAt.value != null || owed != null

    fun reached(at: Duration) {
        lastSeek.value?.takeIf { it.at == at }?.let { answered = it }
    }
}

private suspend fun FFmpegFrameGrabber.holdPaused(steering: Steering, from: Duration?, present: suspend (Frame, Duration) -> Unit): Boolean {
    var shown = from
    var sought = false
    while (true) {
        val held = steering.pausedAt.value
        val at = held ?: steering.owed ?: return sought
        if (at != shown) {
            setVideoTimestamp(at.inWholeMicroseconds)
            grabImage()?.let { present(it, at) }
            shown = at
            sought = true
        }
        steering.reached(at)
        if (held != null) steering.pausedAt.first { it != held }
    }
}

// JavaCPP reports its native allocation limits as OutOfMemoryError; a clip it cannot decode stops its tile, not the app.
private inline fun <T> decoding(file: String, decode: () -> T): T = try {
    decode()
} catch (e: OutOfMemoryError) {
    ProcessLog.warn("desktop_clip_decode_out_of_memory", "file" to File(file).name, cause = e)
    throw FrameGrabber.Exception("clip $file: ${e.message}", e)
}

// FFmpeg gives every decoder a thread per core with its own frame buffers; a clip is small enough for one.
// A larger source is the editor's original video: it is shown at the size of the clip it becomes,
// since full-size frames are copied and uploaded on the UI thread.
private fun openPlayback(file: String, sound: Boolean): Lease<FFmpegFrameGrabber> {
    val clip = openGrabber(file, sound, threads = ONE_THREAD)
    val source = clip.value.imageWidth to clip.value.imageHeight
    if (max(source.first, source.second) <= CLIP_LONG_SIDE) return clip
    clip.close()
    return openGrabber(file, sound, threads = null, size = clipSize(source))
}

private fun openGrabber(file: String, sound: Boolean, threads: Int?, size: Pair<Int, Int>? = null): Lease<FFmpegFrameGrabber> = Leases.grabber(file) {
    threads?.let { setVideoOption("threads", "$it") }
    size?.let { (width, height) ->
        imageWidth = width
        imageHeight = height
    }
    pixelFormat = avutil.AV_PIX_FMT_BGRA
    if (sound) sampleFormat = avutil.AV_SAMPLE_FMT_S16
}

private val audioLineWarned = AtomicBoolean()

private fun openLineOrSilent(grabber: FFmpegFrameGrabber): SourceDataLine? = try {
    FfmpegClipAudio.open(grabber)
} catch (e: LineUnavailableException) {
    warnSilent(e)
} catch (e: IllegalArgumentException) {
    warnSilent(e)
}

private fun warnSilent(e: Exception): SourceDataLine? {
    if (audioLineWarned.compareAndSet(false, true)) ProcessLog.warn("desktop_clip_audio_line_unavailable", cause = e)
    return null
}

internal object FfmpegClipAudio {
    var open: (FFmpegFrameGrabber) -> SourceDataLine = ::openLine
}

private fun openLine(grabber: FFmpegFrameGrabber): SourceDataLine {
    val format = AudioFormat(grabber.sampleRate.toFloat(), SAMPLE_BITS, grabber.audioChannels, true, false)
    val output = systemOutput(AudioSystem.getMixerInfo())
    val line = output?.let { AudioSystem.getSourceDataLine(format, it) } ?: AudioSystem.getSourceDataLine(format)
    return line.apply {
        open(format)
        start()
    }
}

// Java's own pick on Linux can be a hardware card that bypasses the sound server; it marks ALSA's default device by this suffix.
internal fun systemOutput(mixers: Array<Mixer.Info>): Mixer.Info? = mixers.firstOrNull { it.name.endsWith("[default]") }

// A muted clip still writes silence: the audio line paces the playback.
private fun SourceDataLine.write(planes: Array<java.nio.Buffer>, silent: Boolean) {
    val channels = planes.map { (it as ShortBuffer).duplicate() }
    val perPlane = channels.first().remaining()
    val interleaved = channels.size == 1
    val count = if (interleaved) perPlane else perPlane * channels.size
    val bytes = ByteBuffer.allocate(count * Short.SIZE_BYTES).order(ByteOrder.LITTLE_ENDIAN)
    if (silent) {
        write(bytes.array(), 0, bytes.capacity())
        return
    }
    if (interleaved) {
        bytes.asShortBuffer().put(channels.first())
    } else {
        for (i in 0 until perPlane) for (c in channels) bytes.putShort(c.get(c.position() + i))
    }
    write(bytes.array(), 0, bytes.capacity())
}

private fun Frame.toImageBitmap(quarters: Int): ImageBitmap = FramePixels(imageWidth, imageHeight, quarters).apply { copy(this@toImageBitmap) }.publish()

// Alternates between two Skia bitmaps instead of allocating one per decoded frame: native
// pixels are freed only when the GC collects their tiny JVM wrapper, so a fresh allocation per
// frame piles up gigabytes between collections.
internal class FramePixels(private val codedWidth: Int, private val codedHeight: Int, private val quarters: Int = 0) {
    private val sideways = quarters % 2 == 1
    private val width = if (sideways) codedHeight else codedWidth
    private val height = if (sideways) codedWidth else codedHeight
    private val info = ImageInfo(width, height, ColorType.BGRA_8888, ColorAlphaType.OPAQUE)
    private val rowBytes = width * BYTES_PER_PIXEL
    private val rows = ByteArray(rowBytes * height)
    private val bitmaps = arrayOf(Bitmap(), Bitmap())
    private var next = 0

    fun fits(frame: Frame) = frame.imageWidth == codedWidth && frame.imageHeight == codedHeight

    fun copy(frame: Frame) {
        val source = (frame.image[0] as ByteBuffer).duplicate()
        if (quarters != 0) return turn(frame, source)
        if (frame.imageStride == rowBytes) {
            source.get(rows, 0, rows.size)
        } else {
            for (y in 0 until info.height) {
                source.position(y * frame.imageStride)
                source.get(rows, y * rowBytes, rowBytes)
            }
        }
    }

    private fun turn(frame: Frame, source: ByteBuffer) {
        val from = source.order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        val to = ByteBuffer.wrap(rows).order(ByteOrder.LITTLE_ENDIAN).asIntBuffer()
        val stride = frame.imageStride / BYTES_PER_PIXEL
        for (y in 0 until frame.imageHeight) {
            for (x in 0 until frame.imageWidth) {
                val target = when (quarters) {
                    1 -> x * width + (width - 1 - y)
                    2 -> (height - 1 - y) * width + (width - 1 - x)
                    else -> (height - 1 - x) * width + y
                }
                to.put(target, from.get(y * stride + x))
            }
        }
    }

    fun image(): Image = Image.makeRaster(info, rows, rowBytes)

    // installPixels frees the pixels it replaces, so once a bitmap has been shown it may be
    // refilled only on the UI thread, where Compose draws it; elsewhere it races a draw in progress.
    fun publish(): ImageBitmap {
        val bitmap = bitmaps[next]
        next = 1 - next
        bitmap.installPixels(info, rows, rowBytes)
        return bitmap.asComposeImageBitmap()
    }
}
