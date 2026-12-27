package app.fresence.desktop

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toPixelMap
import app.fresence.card.tile.clipFirstFrame
import app.fresence.card.tile.toImageBitmap
import app.fresence.desktop.ffmpeg.FfmpegClipDecoder
import app.fresence.desktop.ffmpeg.FfmpegClipFrameExtractor
import app.fresence.desktop.ffmpeg.image
import app.fresence.thumbhash.THUMBHASH_MAX_SIDE
import app.fresence.thumbhash.thumbHashImage
import app.fresence.ui.room.clip.clipSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameRecorder
import org.bytedeco.javacv.Frame
import java.io.File
import java.nio.ByteBuffer
import java.nio.ShortBuffer
import java.util.concurrent.CopyOnWriteArrayList
import javax.swing.SwingUtilities
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

class ClipFrameTest {
    private val width = 64
    private val height = 48

    private fun recordRedClip(
        frames: Int = 5,
        audio: Boolean = false,
        width: Int = this.width,
        height: Int = this.height,
        red: (index: Int) -> Int = { 255 },
    ): File {
        val file = File.createTempFile("clip", ".mp4").apply { deleteOnExit() }
        val frame = Frame(width, height, Frame.DEPTH_UBYTE, 3)
        val pixels = frame.image[0] as ByteBuffer
        FFmpegFrameRecorder(file, width, height, 0).apply {
            format = "mp4"
            videoCodec = avcodec.AV_CODEC_ID_H264
            frameRate = 10.0
            gopSize = frames
            pixelFormat = avutil.AV_PIX_FMT_YUV420P
            if (audio) {
                audioChannels = 1
                sampleRate = SAMPLE_RATE
                audioCodec = avcodec.AV_CODEC_ID_AAC
                isInterleaved = false
            }
            start()
            if (audio) recordSamples(ShortBuffer.allocate(SAMPLE_RATE * frames / 10))
            repeat(frames) { index ->
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        val o = y * frame.imageStride + x * 3
                        pixels.put(o, 0).put(o + 1, 0).put(o + 2, red(index).toByte())
                    }
                }
                record(frame, avutil.AV_PIX_FMT_BGR24)
            }
            stop()
            release()
        }
        return file
    }

    private suspend fun List<*>.awaitOnly(frames: Int) {
        withTimeout(20.seconds) { while (size < frames) delay(10.milliseconds) }
        delay(300.milliseconds)
    }

    @Test
    fun firstFrameComesFromTheVideoFile() = runBlocking {
        val frame = clipFirstFrame(recordRedClip().path, decoder = FfmpegClipDecoder)!!
        assertEquals(width to height, frame.width to frame.height)
        val center = frame.toPixelMap()[width / 2, height / 2]
        assertTrue(center.red > 0.8f && center.green < 0.2f && center.blue < 0.2f, "center pixel $center")
    }

    @Test
    fun playbackHandsFramesOverOnTheUiThread() = runBlocking {
        val threads = mutableListOf<Boolean>()
        FfmpegClipDecoder.play(recordRedClip().path, sound = false, limit = Duration.ZERO) { _, _, _ -> threads += SwingUtilities.isEventDispatchThread() }
        assertEquals(5, threads.size)
        assertTrue(threads.all { it })
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun aSourceVideoPlaysAtTheSizeOfTheClipItBecomes() = runBlocking {
        val sizes = mutableSetOf<Pair<Int, Int>>()
        FfmpegClipDecoder.play(recordRedClip(width = 1280, height = 720).path, sound = true, limit = null) { frame, _, _ ->
            sizes += frame.width to frame.height
        }
        assertEquals(setOf(clipSize(1280 to 720)), sizes)
    }

    @Test
    fun pausedPlaybackHoldsTheSeekedFrameUntilResumed() = runBlocking {
        val pausedAt = MutableStateFlow<Duration?>(300.milliseconds)
        val positions = CopyOnWriteArrayList<Duration>()
        val playback = launch(Dispatchers.IO) {
            FfmpegClipDecoder.play(recordRedClip().path, sound = true, limit = null, pausedAt = pausedAt) { _, at, _ -> positions += at }
        }
        positions.awaitOnly(1)
        assertTrue(playback.isActive)
        assertEquals(listOf(300.milliseconds), positions)

        pausedAt.value = null
        withTimeout(2.seconds) { playback.join() }
        assertEquals(300.milliseconds, positions.first())
        assertTrue(positions.drop(1).all { it > 300.milliseconds }, "positions $positions")
        assertEquals(400.milliseconds, positions.last())
    }

    @Test
    fun movingThePauseWhileHeldShowsTheFrameAtTheNewTime() = runBlocking {
        val pausedAt = MutableStateFlow<Duration?>(300.milliseconds)
        val positions = CopyOnWriteArrayList<Duration>()
        val playback = launch(Dispatchers.IO) {
            FfmpegClipDecoder.play(recordRedClip().path, sound = true, limit = null, pausedAt = pausedAt) { _, at, _ -> positions += at }
        }
        positions.awaitOnly(1)
        pausedAt.value = 100.milliseconds
        positions.awaitOnly(2)
        playback.cancel()
        assertEquals(listOf(300, 100).map { it.milliseconds }, positions)
    }

    @Test
    fun pausingWhereItPlaysShowsNoOtherFrame() = runBlocking {
        val pausedAt = MutableStateFlow<Duration?>(null)
        val positions = CopyOnWriteArrayList<Duration>()
        val playback = launch(Dispatchers.IO) {
            FfmpegClipDecoder.play(recordRedClip().path, sound = true, limit = null, pausedAt = pausedAt) { _, at, _ ->
                positions += at
                if (at == 200.milliseconds) pausedAt.value = at
            }
        }
        positions.awaitOnly(3)
        assertEquals(listOf(0, 100, 200).map { it.milliseconds }, positions)
        playback.cancel()
    }

    @Test
    fun seekingWhilePausedShowsTheFrameAtThatTime() = runBlocking {
        val clip = recordRedClip(frames = 10, audio = true) { it * 25 }
        val reds = CopyOnWriteArrayList<Float>()
        val playback = launch(Dispatchers.IO) {
            FfmpegClipDecoder.play(clip.path, sound = true, limit = null, pausedAt = MutableStateFlow(700.milliseconds)) { frame, _, _ ->
                reds += frame.toPixelMap()[width / 2, height / 2].red
            }
        }
        reds.awaitOnly(1)
        playback.cancel()
        assertEquals(1, reds.size)
        assertEquals(175 / 255f, reds.single(), 0.05f)
    }

    @Test
    fun unreadableFileHasNoFirstFrame() = runBlocking {
        val junk = File.createTempFile("clip", ".mp4").apply {
            deleteOnExit()
            writeText("not a video")
        }
        assertNull(clipFirstFrame(junk.path, decoder = FfmpegClipDecoder))
    }

    @Test
    fun theCoreGetsTheFirstFrameScaledToTheThumbHashSize() {
        val frame = FfmpegClipFrameExtractor.firstFrame(recordRedClip(width = 320, height = 240).path)!!

        assertEquals(THUMBHASH_MAX_SIDE to 75, frame.width to frame.height)
        val center = frame.argb[frame.width * frame.height / 2 + frame.width / 2]
        assertEquals(0xFF, center ushr 24)
        assertTrue((center shr 16 and 0xFF) > 200 && (center shr 8 and 0xFF) < 50 && (center and 0xFF) < 50, "center pixel ${center.toUInt().toString(16)}")
    }

    @Test
    fun theCoreGetsNoFrameFromAnUnreadableFile() {
        val junk = File.createTempFile("clip", ".mp4").apply {
            deleteOnExit()
            writeText("not a video")
        }
        assertNull(FfmpegClipFrameExtractor.firstFrame(junk.path))
    }

    @Test
    fun thumbHashBecomesAnImageOfItsSize() {
        val image = thumbHashImage("1QcSHQRnh493V4dIh4eXh1h4kJUI")!!.toImageBitmap()
        assertEquals(23 to 32, image.width to image.height)
        assertEquals(Color(64, 77, 113), image.toPixelMap()[0, 0])
    }

    private companion object {
        const val SAMPLE_RATE = 44_100
    }
}
