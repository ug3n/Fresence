package app.fresence.desktop

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.desktop.ffmpeg.FfmpegClipDecoder
import app.fresence.desktop.ffmpeg.image
import app.fresence.media.ClipVideo
import app.fresence.media.LocalLogWarn
import app.fresence.media.LogError
import app.fresence.media.SeekRequest
import app.fresence.uikit.runComposeUiTest
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameRecorder
import org.bytedeco.javacv.Frame
import java.io.File
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.nanoseconds

@OptIn(ExperimentalTestApi::class)
class ClipSeekReportTest {
    @Test
    fun everySeekOnTheDecoderIsReportedOnceAfterItsFrameInsteadOfByTheBoundedWait() = runComposeUiTest {
        val clip = recordClip()
        val seek = mutableStateOf<SeekRequest?>(null)
        val reported = ConcurrentHashMap<Int, Long>()
        val reports = CopyOnWriteArrayList<Int>()
        val logged = CopyOnWriteArrayList<String>()
        var started = false
        val logWarn: LogError = { event, _, _ -> logged += event }
        val ambient = CardAmbient(FfmpegClipDecoder).apply { media.seekReportLimit = 1.hours }
        setContent {
            CompositionLocalProvider(*LocalCardAmbient providesWithMedia ambient, LocalLogWarn provides logWarn) {
                ClipVideo(
                    clip.path,
                    sound = false,
                    limit = null,
                    onEnded = {},
                    modifier = Modifier.size(200.dp),
                    onProgress = { _, _ -> started = true },
                    seek = seek.value,
                    onSeeked = { id, _ ->
                        reported[id] = System.nanoTime()
                        reports += id
                    },
                )
            }
        }
        waitUntil(timeoutMillis = WAIT_MS) { started }
        val delays = Targets.mapIndexed { index, at ->
            val id = index + 1
            val asked = System.nanoTime()
            seek.value = SeekRequest(at, id)
            waitUntil(timeoutMillis = WAIT_MS) { reported.containsKey(id) }
            (reported.getValue(id) - asked).nanoseconds
        }
        val sorted = delays.sorted()
        val median = sorted[sorted.size / 2].inWholeMilliseconds
        println("clip_seek_delay platform=desktop seeks=${delays.size} median_ms=$median worst_ms=${sorted.last().inWholeMilliseconds}")
        assertEquals((1..Targets.size).toList(), reports.toList())
        assertEquals(emptyList(), logged.toList(), "a seek was reported by the bounded wait")
    }

    private fun recordClip(): File {
        val file = File.createTempFile("seek", ".mp4").apply { deleteOnExit() }
        val frame = Frame(SIDE, SIDE, Frame.DEPTH_UBYTE, 3)
        val pixels = frame.image[0] as ByteBuffer
        FFmpegFrameRecorder(file, SIDE, SIDE, 0).apply {
            format = "mp4"
            videoCodec = avcodec.AV_CODEC_ID_H264
            frameRate = FPS
            gopSize = FPS.toInt()
            pixelFormat = avutil.AV_PIX_FMT_YUV420P
            start()
            repeat(FRAMES) { index ->
                for (y in 0 until SIDE) {
                    for (x in 0 until SIDE) {
                        val o = y * frame.imageStride + x * 3
                        pixels.put(o, (x * index).toByte()).put(o + 1, (y + index).toByte()).put(o + 2, (x xor y).toByte())
                    }
                }
                record(frame, avutil.AV_PIX_FMT_BGR24)
            }
            stop()
            release()
        }
        return file
    }

    private companion object {
        const val SIDE = 240
        const val FPS = 30.0
        const val FRAMES = 120
        const val WAIT_MS = 5_000L
        val Targets: List<Duration> = listOf(1000, 2500, 500, 500, 3200, 1700, 300, 2900).map { it.milliseconds }
    }
}
