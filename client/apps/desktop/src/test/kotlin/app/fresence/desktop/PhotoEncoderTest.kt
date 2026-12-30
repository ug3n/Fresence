package app.fresence.desktop

import app.fresence.client.RecordingLogger
import app.fresence.client.media.MAX_PHOTO_SIDE
import app.fresence.client.media.PHOTO_QUALITY
import app.fresence.client.runtime.PhotoEncoding
import app.fresence.desktop.ffmpeg.ffmpegPhoto
import app.fresence.desktop.ffmpeg.image
import app.fresence.model.photoFormat
import app.fresence.thumbhash.thumbHashAspect
import fresence.content.v1.PhotoMime
import org.bytedeco.ffmpeg.avformat.AVFormatContext
import org.bytedeco.ffmpeg.global.avformat
import org.bytedeco.ffmpeg.global.avutil
import org.bytedeco.javacpp.PointerPointer
import java.awt.Color
import java.awt.image.BufferedImage
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// The Redmi Note 12 decodes an AVIF frame with an AV1 MediaCodec capped at 1920x1080 or 1280x1280.
private const val PHONE_AV1_SAFE_SIDE = 1080

class PhotoEncoderTest {
    @Test
    fun anEncodedAvifHasAThumbhashOfItsShape() {
        val photo = javaClass.getResource("/photos/halves.avif")!!.readBytes()
        val format = assertNotNull(photoFormat(photo))

        val hash = assertNotNull(SkiaPhotoEncoder.thumbhash(photo))

        val aspect = assertNotNull(thumbHashAspect(hash))
        assertEquals(format.width.toFloat() / format.height, aspect, 0.2f)
    }

    @Test
    fun aCameraPhotoIsPostedAsUprightAvifAt2048() {
        val image = BufferedImage(6000, 4000, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().apply {
                color = Color.RED
                fillRect(0, 0, 3000, 4000)
                color = Color.BLUE
                fillRect(3000, 0, 3000, 4000)
                dispose()
            }
        }
        val jpeg = ByteArrayOutputStream().also { ImageIO.write(image, "jpeg", it) }.toByteArray()
        val tiff = byteArrayOf(77, 77, 0, 42, 0, 0, 0, 8, 0, 1, 1, 18, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0)
        val exif = "Exif".encodeToByteArray() + byteArrayOf(0, 0) + tiff
        val app1 = byteArrayOf(-1, -31, 0, (exif.size + 2).toByte()) + exif
        val source = jpeg.take(2).toByteArray() + app1 + jpeg.drop(2).toByteArray()
        val sent = assertNotNull(SkiaPhotoEncoder.encode(source, MAX_PHOTO_SIDE, PHOTO_QUALITY, PhotoEncoding.AVIF))
        val format = assertNotNull(photoFormat(sent))
        assertEquals(PhotoMime.PHOTO_MIME_AVIF, format.mime)
        assertEquals(1364 to 2048, format.width to format.height)
        val file = File.createTempFile("fresence-photo-test-", ".avif")
        try {
            file.writeBytes(sent)
            val upright = assertNotNull(ffmpegPhoto(file))
            val top = Color(upright.getRGB(upright.width / 2, upright.height / 4))
            val bottom = Color(upright.getRGB(upright.width / 2, upright.height * 3 / 4))
            assertTrue(top.red > 200 && top.blue < 60)
            assertTrue(bottom.blue > 200 && bottom.red < 60)
        } finally {
            file.delete()
        }
    }

    @Test
    fun aDesktopPhotoAt2048OpensOnAPhoneWhoseAv1DecoderStopsAt1920x1080() {
        val image = BufferedImage(3000, 2000, BufferedImage.TYPE_INT_RGB).apply {
            createGraphics().apply {
                color = Color.RED
                fillRect(0, 0, 1500, 2000)
                color = Color.BLUE
                fillRect(1500, 0, 1500, 2000)
                dispose()
            }
        }
        val jpeg = ByteArrayOutputStream().also { ImageIO.write(image, "jpeg", it) }.toByteArray()
        val sent = assertNotNull(SkiaPhotoEncoder.encode(jpeg, MAX_PHOTO_SIDE, PHOTO_QUALITY, PhotoEncoding.AVIF))
        val format = assertNotNull(photoFormat(sent))
        assertEquals(PhotoMime.PHOTO_MIME_AVIF, format.mime)
        assertEquals(2048 to 1364, format.width to format.height)
        val file = File.createTempFile("fresence-photo-test-", ".avif")
        try {
            file.writeBytes(sent)
            val frames = codedFrames(file)
            assertTrue(frames.isNotEmpty())
            assertTrue(frames.all { (width, height) -> maxOf(width, height) <= PHONE_AV1_SAFE_SIDE }, "coded frames $frames")
            val upright = assertNotNull(ffmpegPhoto(file))
            assertEquals(2048 to 1364, upright.width to upright.height)
            for ((x, y) in listOf(10 to 10, 10 to 1362, 1000 to 700)) {
                val color = Color(upright.getRGB(x, y))
                assertTrue(color.red > 200 && color.green < 60 && color.blue < 60, "($x, $y) is $color")
            }
            for ((x, y) in listOf(2040 to 10, 2040 to 1362, 1100 to 700)) {
                val color = Color(upright.getRGB(x, y))
                assertTrue(color.blue > 200 && color.green < 60 && color.red < 60, "($x, $y) is $color")
            }
        } finally {
            file.delete()
        }
    }

    private fun codedFrames(file: File): List<Pair<Int, Int>> {
        val context = AVFormatContext(null)
        if (avformat.avformat_open_input(context, file.path, null, null) < 0) throw IOException("open failed")
        try {
            if (avformat.avformat_find_stream_info(context, null as PointerPointer<*>?) < 0) throw IOException("probe failed")
            return (0 until context.nb_streams()).map { context.streams(it).codecpar() }
                .filter { it.codec_type() == avutil.AVMEDIA_TYPE_VIDEO }
                .map { it.width() to it.height() }
        } finally {
            avformat.avformat_close_input(context)
        }
    }

    @Test
    fun aFailedAvifEncodeStillPostsTheWebpAndLogsAnError() {
        val log = RecordingLogger()
        val encoder = SkiaPhotoEncoder(avif = { throw IOException("photo_encoder_failed") }, log = log)
        val source = ByteArrayOutputStream().also { ImageIO.write(BufferedImage(800, 600, BufferedImage.TYPE_INT_RGB), "png", it) }.toByteArray()
        val sent = assertNotNull(encoder.encode(source, MAX_PHOTO_SIDE, PHOTO_QUALITY, PhotoEncoding.AVIF))
        val format = assertNotNull(photoFormat(sent))
        assertEquals(PhotoMime.PHOTO_MIME_WEBP, format.mime)
        assertEquals(800 to 600, format.width to format.height)
        assertEquals(listOf("warn:photo_avif_encode_failed"), log.events)
        assertEquals("photo_encoder_failed", log.causes("warn:photo_avif_encode_failed").single()?.message)
    }

    @Test
    fun aTransparentPictureIsPostedOnWhiteNotBlack() {
        val picture = BufferedImage(800, 600, BufferedImage.TYPE_INT_ARGB).apply {
            createGraphics().apply {
                color = Color.WHITE
                fillRect(400, 0, 400, 600)
                dispose()
            }
        }
        val png = ByteArrayOutputStream().also { ImageIO.write(picture, "png", it) }.toByteArray()
        val sent = assertNotNull(SkiaPhotoEncoder.encode(png, MAX_PHOTO_SIDE, PHOTO_QUALITY, PhotoEncoding.AVIF))
        val file = File.createTempFile("fresence-photo-test-", ".avif")
        try {
            file.writeBytes(sent)
            val decoded = assertNotNull(ffmpegPhoto(file))
            val left = Color(decoded.getRGB(200, 300))
            assertTrue(left.red >= 249 && left.green >= 249 && left.blue >= 249, "left half is $left")
        } finally {
            file.delete()
        }
    }

    @Test
    fun aSmallPhotoIsNotUpscaled() {
        org.jetbrains.skia.Surface.makeRasterN32Premul(800, 600).use { surface ->
            val source = surface.makeImageSnapshot().use { it.encodeToData()!!.use { data -> data.bytes } }
            val sent = assertNotNull(SkiaPhotoEncoder.encode(source, MAX_PHOTO_SIDE, PHOTO_QUALITY, PhotoEncoding.AVIF))
            val format = assertNotNull(photoFormat(sent))
            assertEquals(800 to 600, format.width to format.height)
        }
    }
}
