package app.fresence.desktop.ffmpeg

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.fresence.client.media.ClipTrimmer
import app.fresence.desktop.ProcessLog
import app.fresence.desktop.scaledTo
import app.fresence.media.Lease
import app.fresence.media.Leases
import app.fresence.media.useValue
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.room.clip.CLIP_MAX_FPS
import app.fresence.ui.room.clip.ClipMinCut
import app.fresence.ui.room.clip.clipFits
import app.fresence.ui.room.clip.clipSize
import app.fresence.ui.room.clip.encodeToFit
import app.fresence.ui.room.clip.withClipFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameFilter
import org.bytedeco.javacv.FFmpegFrameGrabber
import org.bytedeco.javacv.Frame
import org.bytedeco.javacv.FrameGrabber
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.microseconds

private const val CLIP_AUDIO_BITRATE = 96_000
private const val MICROS_PER_SECOND = 1_000_000.0
private const val QUARTER_TURN = 90.0
private const val FULL_TURN = 360.0
private const val TURN_SLACK = 1.0

object FfmpegClipMaker : ClipMaker, ClipTrimmer {
    override suspend fun open(file: String): VideoFile? = withContext(Dispatchers.IO) {
        try {
            grabberOf(file, bgra = false).useValue { grabber ->
                val length = grabber.lengthInTime.microseconds
                if (grabber.imageWidth <= 0 || grabber.imageHeight <= 0 || length < ClipMinCut) return@useValue null
                val (width, height) = grabber.turn.shown(grabber.imageWidth, grabber.imageHeight)
                VideoFile(file, length, width, height)
            }
        } catch (e: FrameGrabber.Exception) {
            ProcessLog.warn("clip_video_open_failed", cause = e)
            null
        }
    }

    override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = flow {
        grabberOf(file, bgra = true).useValue { grabber ->
            upright(grabber).use { turn ->
                times.forEach { at ->
                    grabber.setVideoTimestamp(at.inWholeMicroseconds)
                    emit(grabber.grabImage()?.let { turn(it) }?.let { thumbnail(it, side) })
                }
            }
        }
    }.flowOn(Dispatchers.IO)

    override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T = withClipFile({
        File.createTempFile("fresence-clip-", ".mp4")
    }, { target ->
        withContext(Dispatchers.IO) { transcodeToFit(video.file, cut, target, progress) }
    }, use)

    override suspend fun trim(clip: File, start: Duration, end: Duration, muted: Boolean, into: File) =
        transcodeToFit(clip.path, ClipCut(start, end, muted), into, progress = {})
}

internal suspend fun transcodeToFit(file: String, cut: ClipCut, target: File, progress: (Float) -> Unit, fits: (Long) -> Boolean = ::clipFits) = encodeToFit(
    encode = { bitrate, onProgress -> transcode(file, cut, target, bitrate, onProgress) },
    sizeOf = { target.length() },
    progress = progress,
    fits = fits,
)

private suspend fun transcode(file: String, cut: ClipCut, target: File, videoBitrate: Int, progress: (Float) -> Unit) {
    grabberOf(file, bgra = false).useValue { grabber ->
        val sound = !cut.muted && grabber.audioChannels > 0
        val (width, height) = clipSize(grabber.turn.shown(grabber.imageWidth, grabber.imageHeight))
        val rate = grabber.frameRate.takeIf { it.isFinite() && it > 0 }?.coerceAtMost(CLIP_MAX_FPS.toDouble()) ?: CLIP_MAX_FPS.toDouble()
        Leases.recorder(target, width, height, if (sound) grabber.audioChannels else 0).useValue { recorder ->
            recorder.apply {
                format = "mp4"
                videoCodec = avcodec.AV_CODEC_ID_H264
                pixelFormat = avutil.AV_PIX_FMT_YUV420P
                frameRate = rate
                this.videoBitrate = videoBitrate
                setOption("movflags", "+faststart")
                if (sound) {
                    audioCodec = avcodec.AV_CODEC_ID_AAC
                    audioBitrate = CLIP_AUDIO_BITRATE
                    sampleRate = grabber.sampleRate
                }
            }
            upright(grabber, width to height).use { turn ->
                recorder.start()
                val start = cut.start.inWholeMicroseconds
                val end = cut.end.inWholeMicroseconds
                grabber.timestamp = start
                var written = -1L
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val frame = (if (sound) grabber.grab() else grabber.grabImage()) ?: break
                    val at = frame.timestamp
                    val isImage = frame.image != null
                    if (at >= end && isImage) break
                    if (at < start || at >= end) continue
                    if (isImage) {
                        val index = ((at - start) * rate / MICROS_PER_SECOND).toLong()
                        if (index <= written) continue
                        written = index
                        recorder.frameNumber = index.toInt()
                        recorder.record(turn(frame))
                        progress(((at - start).toFloat() / (end - start)).coerceIn(0f, 1f))
                    } else if (frame.samples != null) {
                        recorder.recordSamples(frame.sampleRate, frame.audioChannels, *frame.samples)
                    }
                }
                recorder.stop()
            }
        }
    }
}

private fun grabberOf(file: String, bgra: Boolean): Lease<FFmpegFrameGrabber> = Leases.grabber(file) {
    if (bgra) pixelFormat = avutil.AV_PIX_FMT_BGRA
}

private enum class Turn(val filter: String?) {
    NONE(null),
    CLOCKWISE("transpose=clock"),
    HALF("hflip,vflip"),
    COUNTERCLOCKWISE("transpose=cclock"),
    ;

    fun shown(width: Int, height: Int): Pair<Int, Int> = if (this == CLOCKWISE || this == COUNTERCLOCKWISE) height to width else width to height
}

// Phones store portrait video landscape with a display matrix; FFmpeg's own player turns it the same way.
private val FFmpegFrameGrabber.turn: Turn
    get() {
        val theta = ((-displayRotation) % FULL_TURN + FULL_TURN) % FULL_TURN
        fun near(degrees: Double) = abs(theta - degrees) < TURN_SLACK
        return when {
            near(QUARTER_TURN) -> Turn.CLOCKWISE
            near(2 * QUARTER_TURN) -> Turn.HALF
            near(3 * QUARTER_TURN) -> Turn.COUNTERCLOCKWISE
            else -> Turn.NONE
        }
    }

private class Upright(private val filter: FFmpegFrameFilter?) : AutoCloseable {
    operator fun invoke(frame: Frame): Frame {
        val filter = filter ?: return frame
        filter.push(frame)
        return filter.pull() ?: frame
    }

    override fun close() {
        filter?.close()
    }
}

private fun upright(grabber: FFmpegFrameGrabber, size: Pair<Int, Int>? = null): Upright {
    val turn = grabber.turn
    val shown = turn.shown(grabber.imageWidth, grabber.imageHeight)
    val scale = size?.takeIf { it != shown }?.let { (width, height) -> "scale=$width:$height" }
    val filters = listOfNotNull(turn.filter, scale).joinToString(",")
    if (filters.isEmpty()) return Upright(null)
    return Upright(
        FFmpegFrameFilter(filters, grabber.imageWidth, grabber.imageHeight).apply {
            pixelFormat = grabber.pixelFormat
            frameRate = grabber.frameRate
            start()
        },
    )
}

private fun thumbnail(frame: Frame, side: Int): ImageBitmap {
    val cover = side.toDouble() * max(frame.imageWidth, frame.imageHeight) / min(frame.imageWidth, frame.imageHeight)
    return FramePixels(frame.imageWidth, frame.imageHeight).apply { copy(frame) }.image().use { image ->
        image.scaledTo(cover.roundToInt()).use { it.makeImageSnapshot().toComposeImageBitmap() }
    }
}
