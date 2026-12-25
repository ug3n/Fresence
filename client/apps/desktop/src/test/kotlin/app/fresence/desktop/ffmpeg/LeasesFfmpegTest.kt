package app.fresence.desktop.ffmpeg

import app.fresence.desktop.decodedImage
import app.fresence.media.Leases
import app.fresence.media.Live
import app.fresence.media.LiveCounters
import app.fresence.media.useValue
import org.bytedeco.javacv.FrameGrabber
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class LeasesFfmpegTest {
    private fun live(kind: Live) = LiveCounters.snapshot().getValue(kind)

    @Test
    fun aGrabberThatFailsToStartLeavesNoLiveDecoder() {
        val before = live(Live.Decoder)
        val missing = File.createTempFile("fresence-missing-", ".mp4").also { it.delete() }
        assertFailsWith<FrameGrabber.Exception> { Leases.grabber(missing.path) }
        assertEquals(before, live(Live.Decoder))
    }

    @Test
    fun aClipThatCannotBeOpenedLeavesNoLiveDecoder() {
        val before = live(Live.Decoder)
        val missing = File.createTempFile("fresence-missing-", ".mp4").also { it.delete() }
        assertNull(FfmpegClipFrameExtractor.firstFrame(missing.path))
        assertEquals(before, live(Live.Decoder))
    }

    @Test
    fun anEncoderLeaseIsLiveUntilItIsClosed() {
        val before = live(Live.Encoder)
        val target = File.createTempFile("fresence-encoder-", ".mp4")
        try {
            val lease = Leases.recorder(target, 64, 64, 0)
            assertEquals(before + 1, live(Live.Encoder))
            lease.close()
            assertEquals(before, live(Live.Encoder))
        } finally {
            target.delete()
        }
    }

    @Test
    fun decodingAnImageLeavesNoLiveImageAndTheBitmapOutlivesIt() {
        val before = live(Live.Image)
        val png = Bitmap().apply {
            allocN32Pixels(8, 8)
            erase(0xFF336699.toInt())
        }.let { Image.makeFromBitmap(it).encodeToData(EncodedImageFormat.PNG)!!.bytes }
        val decoded = decodedImage(png)
        assertNotNull(decoded)
        assertEquals(8, decoded.width)
        assertEquals(before, live(Live.Image))
        assertEquals(before + 1, Leases.image(png).useValue { live(Live.Image) })
        assertEquals(before, live(Live.Image))
    }
}
