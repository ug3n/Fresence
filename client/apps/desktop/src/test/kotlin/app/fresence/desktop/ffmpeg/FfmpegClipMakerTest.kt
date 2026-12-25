package app.fresence.desktop.ffmpeg

import androidx.compose.ui.graphics.toPixelMap
import app.fresence.client.RecordingLog
import app.fresence.desktop.ProcessLog
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.platform.VideoFile
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameGrabber
import org.bytedeco.javacv.FFmpegFrameRecorder
import org.bytedeco.javacv.Frame
import java.io.File
import java.nio.ByteBuffer
import java.nio.ShortBuffer
import kotlin.math.abs
import kotlin.math.min
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

class FfmpegClipMakerTest {
    @Test
    fun aLandscapeVideoBecomesAClipOfTheCutWithItsShapeAndSound() = runBlocking {
        val video = FfmpegClipMaker.open(recordVideo(1280, 720).path)!!

        val clip = made(video, ClipCut(1.seconds, 2.5.seconds))

        FFmpegFrameGrabber(clip).use { grabber ->
            grabber.start()
            assertEquals(720 to 406, grabber.imageWidth to grabber.imageHeight)
            assertTrue(abs(grabber.lengthInTime / 1000 - 1500) < 200, "length ${grabber.lengthInTime / 1000} ms")
            assertEquals(1, grabber.audioChannels)
        }
    }

    @Test
    fun aSentVideoIsH264At720() = runBlocking {
        val video = FfmpegClipMaker.open(recordVideo(1920, 1080, seconds = 1.0).path)!!

        val clip = made(video, ClipCut(0.seconds, 1.seconds))

        FFmpegFrameGrabber(clip).use { grabber ->
            grabber.start()
            assertEquals(avcodec.AV_CODEC_ID_H264, grabber.videoCodec)
            assertEquals(720 to 406, grabber.imageWidth to grabber.imageHeight)
        }
    }

    @Test
    fun aMutedCutHasNoSound() = runBlocking {
        val video = FfmpegClipMaker.open(recordVideo(320, 240).path)!!

        val clip = made(video, ClipCut(0.seconds, 2.seconds, muted = true))

        FFmpegFrameGrabber(clip).use { grabber ->
            grabber.start()
            assertEquals(0, grabber.audioChannels)
        }
    }

    @Test
    fun theClipStartsAtTheCut() = runBlocking {
        val video = FfmpegClipMaker.open(recordVideo(320, 240).path)!!

        val clip = made(video, ClipCut(1.seconds, 2.seconds))

        FFmpegFrameGrabber(clip).use { grabber ->
            grabber.pixelFormat = avutil.AV_PIX_FMT_BGR24
            grabber.start()
            assertEquals(Second.GREEN, colorOf(grabber.grabImage()!!))
        }
    }

    @Test
    fun aPortraitPhoneVideoStaysPortrait() = runBlocking {
        val video = FfmpegClipMaker.open(recordVideo(320, 240, displayRotation = 90.0).path)!!
        assertEquals(240 to 320, video.width to video.height)

        val clip = made(video, ClipCut(0.seconds, 1.seconds))

        FFmpegFrameGrabber(clip).use { grabber ->
            grabber.start()
            assertEquals(240 to 320, grabber.imageWidth to grabber.imageHeight)
        }
    }

    @Test
    fun aTurnedVideoTurnsTheWayFfmpegPlaysIt() = runBlocking {
        val source = recordVideo(320, 240, displayRotation = 90.0, halves = true)
        val video = FfmpegClipMaker.open(source.path)!!

        val clip = made(video, ClipCut(0.seconds, 1.seconds))

        FFmpegFrameGrabber(clip).use { grabber ->
            grabber.pixelFormat = avutil.AV_PIX_FMT_BGR24
            grabber.start()
            val frame = grabber.grabImage()!!
            assertEquals(Second.BLUE, colorAt(frame, frame.imageWidth / 2, frame.imageHeight / 8))
            assertEquals(Second.RED, colorAt(frame, frame.imageWidth / 2, frame.imageHeight * 7 / 8))
        }
    }

    @Test
    fun progressGrowsToTheEndOfTheCut() = runBlocking {
        val video = FfmpegClipMaker.open(recordVideo(320, 240).path)!!
        val reported = mutableListOf<Float>()

        FfmpegClipMaker.make(video, ClipCut(0.seconds, 3.seconds), { reported += it }) {}

        assertEquals(reported.sorted(), reported)
        assertTrue(reported.last() > 0.9f, "last progress ${reported.last()}")
    }

    @Test
    fun aFitPassContinuesTheProgressInsteadOfRestartingIt() = runBlocking {
        val video = FfmpegClipMaker.open(recordVideo(320, 240).path)!!
        val target = File.createTempFile("fit", ".mp4").apply { deleteOnExit() }
        val reported = mutableListOf<Float>()

        transcodeToFit(video.file, ClipCut(0.seconds, 3.seconds), target, { reported += it }, fits = { false })

        assertEquals(reported.sorted(), reported)
        assertTrue(reported.any { it > 0.85f && it < 1f }, "no progress from the fit pass: $reported")
        assertEquals(1f, reported.last())
    }

    @Test
    fun stripFramesCoverTheSideAndShowTheirMoment() = runBlocking {
        val file = recordVideo(320, 240).path

        val frames = FfmpegClipMaker.frames(file, listOf(0.5.seconds, 1.5.seconds, 2.5.seconds), side = 40).toList()

        assertEquals(3, frames.size)
        frames.forEach { assertEquals(40, min(it!!.width, it.height)) }
        val colors = frames.map { frame -> frame!!.toPixelMap().let { it[it.width / 2, it.height / 2] } }
        assertTrue(colors[0].red > 0.8f && colors[1].green > 0.8f && colors[2].blue > 0.8f, "colors $colors")
    }

    @Test
    fun aVideoKnowsItsLength() = runBlocking {
        val video: VideoFile = assertNotNull(FfmpegClipMaker.open(recordVideo(320, 240).path))

        assertTrue(abs(video.length.inWholeMilliseconds - 3000) < 200, "length ${video.length}")
    }

    @Test
    fun aFileThatIsNotAVideoIsNotOpened() = runBlocking {
        val junk = File.createTempFile("video", ".mp4").apply {
            deleteOnExit()
            writeText("not a video")
        }

        assertNull(FfmpegClipMaker.open(junk.path))
    }

    @Test
    fun aVideoThatFailsToOpenIsNamedInTheLog() = runBlocking {
        val junk = File.createTempFile("video", ".mp4").apply {
            deleteOnExit()
            writeText("not a video")
        }
        val log = RecordingLog("desktop")

        try {
            ProcessLog.attach(log)
            FfmpegClipMaker.open(junk.path)
        } finally {
            ProcessLog.attach(null)
        }

        assertEquals(1, log.causes("clip_video_open_failed").filterNotNull().size)
    }

    @Test
    fun aVideoShorterThanTheShortestCutIsNotOpened() = runBlocking {
        assertNull(FfmpegClipMaker.open(recordVideo(320, 240, seconds = 0.5).path))
    }

    @Test
    fun theMadeClipIsGoneOnceUsed() = runBlocking {
        val video = FfmpegClipMaker.open(recordVideo(320, 240).path)!!

        val path = FfmpegClipMaker.make(video, ClipCut(0.seconds, 1.seconds), {}) { it }

        assertFalse(File(path).exists())
    }

    @Suppress("ktlint:standard:max-line-length")
    private suspend fun made(video: VideoFile, cut: ClipCut): String = FfmpegClipMaker.make(video, cut, {}) { clip ->
        File.createTempFile("clip", ".mp4").also {
            File(clip).copyTo(it, overwrite = true)
            it.deleteOnExit()
        }.path
    }

    private enum class Second(val bgr: Triple<Int, Int, Int>) {
        RED(Triple(0, 0, 255)),
        GREEN(Triple(0, 255, 0)),
        BLUE(Triple(255, 0, 0)),
    }

    private fun colorOf(frame: Frame): Second = colorAt(frame, frame.imageWidth / 2, frame.imageHeight / 2)

    private fun colorAt(frame: Frame, x: Int, y: Int): Second {
        val pixels = frame.image[0] as ByteBuffer
        val o = y * frame.imageStride + x * 3
        val bgr = Triple(pixels.get(o).toInt() and 0xFF, pixels.get(o + 1).toInt() and 0xFF, pixels.get(o + 2).toInt() and 0xFF)
        return Second.entries.minBy { abs(it.bgr.first - bgr.first) + abs(it.bgr.second - bgr.second) + abs(it.bgr.third - bgr.third) }
    }

    private fun recordVideo(width: Int, height: Int, seconds: Double = 3.0, displayRotation: Double = 0.0, halves: Boolean = false): File {
        val file = File.createTempFile("video", ".mp4").apply { deleteOnExit() }
        val frame = Frame(width, height, Frame.DEPTH_UBYTE, 3)
        val pixels = frame.image[0] as ByteBuffer
        val frames = (seconds * FPS).toInt()
        FFmpegFrameRecorder(file, width, height, 1).apply {
            format = "mp4"
            videoCodec = avcodec.AV_CODEC_ID_H264
            frameRate = FPS.toDouble()
            pixelFormat = avutil.AV_PIX_FMT_YUV420P
            sampleRate = SAMPLE_RATE
            audioCodec = avcodec.AV_CODEC_ID_AAC
            if (displayRotation != 0.0) setDisplayRotation(displayRotation)
            start()
            repeat(frames) { index ->
                for (y in 0 until height) {
                    for (x in 0 until width) {
                        val second = if (halves) (if (x < width / 2) Second.RED else Second.BLUE) else Second.entries[index / FPS % Second.entries.size]
                        val (b, g, r) = second.bgr
                        val o = y * frame.imageStride + x * 3
                        pixels.put(o, b.toByte()).put(o + 1, g.toByte()).put(o + 2, r.toByte())
                    }
                }
                record(frame, avutil.AV_PIX_FMT_BGR24)
                recordSamples(ShortBuffer.allocate(SAMPLE_RATE / FPS))
            }
            stop()
            release()
        }
        return file
    }

    private companion object {
        const val FPS = 10
        const val SAMPLE_RATE = 44_100
    }
}
