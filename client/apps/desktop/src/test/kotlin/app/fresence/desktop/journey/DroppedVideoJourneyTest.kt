package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import app.fresence.desktop.tempDir
import org.bytedeco.ffmpeg.global.avcodec
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacv.FFmpegFrameRecorder
import org.bytedeco.javacv.Frame
import java.awt.Color
import java.nio.ByteBuffer
import kotlin.test.Test

private val Send = hasText("Send") and hasClickAction()
private val NewClip = hasText("New clip") and hasClickAction()
private const val CLOSING_FRAMES = 60
private const val VIDEO_WIDTH = 640
private const val VIDEO_HEIGHT = 480
private const val VIDEO_FPS = 30
private const val VIDEO_SECONDS = 3

class DroppedVideoJourneyTest {
    @Test
    fun aDroppedVideoIsSentByOnePressAndReachesTheFriend() = journey("a dropped video to a friend", computer("ann"), phone("bob")) { (ann, bob) ->
        listOf(ann, bob).forEach(Device::opensTheApp)
        ann.isCalled("Ann")
        bob.isCalled("Bob")
        ann.hasFriend(bob)
        ann.drops(someVideo())
        ann.sendsAndLeavesTheEditorAtOnce()
        bob.hasPhotosOf(ann, 1)
        bob.step("opens the new clip") { bob.press(NewClip) }
        bob.seesThePicture()
        bob.closesThePicture()
    }
}

private fun Device.sendsAndLeavesTheEditorAtOnce() = step("sends the video and leaves the editor at once") {
    onFrames {
        press(Send)
        var frames = 0
        await("closed editor") {
            frames++
            !shows(Send)
        }
        check(frames <= CLOSING_FRAMES) { "the editor stayed for $frames frames after Send" }
    }
}

internal fun someVideo(seconds: Int = VIDEO_SECONDS): String {
    val file = tempDir("fresence-video").resolve("video.mp4").toFile()
    val frame = Frame(VIDEO_WIDTH, VIDEO_HEIGHT, Frame.DEPTH_UBYTE, 3)
    val pixels = frame.image[0] as ByteBuffer
    val fill = Color.ORANGE
    for (y in 0 until VIDEO_HEIGHT) {
        for (x in 0 until VIDEO_WIDTH) {
            val at = y * frame.imageStride + x * 3
            pixels.put(at, fill.blue.toByte()).put(at + 1, fill.green.toByte()).put(at + 2, fill.red.toByte())
        }
    }
    FFmpegFrameRecorder(file, VIDEO_WIDTH, VIDEO_HEIGHT, 0).apply {
        format = "mp4"
        videoCodec = avcodec.AV_CODEC_ID_H264
        frameRate = VIDEO_FPS.toDouble()
        pixelFormat = avutil.AV_PIX_FMT_YUV420P
        start()
        repeat(VIDEO_FPS * seconds) { record(frame, avutil.AV_PIX_FMT_BGR24) }
        stop()
        release()
    }
    return file.absolutePath
}
