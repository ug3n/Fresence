package app.fresence.platform.photo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.media.MediaCodecList
import android.os.ParcelFileDescriptor
import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.fresence.client.media.MAX_PHOTO_SIDE
import app.fresence.client.media.PHOTO_QUALITY
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.PhotoEncoding
import app.fresence.model.photoFormat
import app.fresence.thumbhash.thumbHashImage
import fresence.content.v1.PhotoMime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlin.math.abs

private const val SHELL_SOURCES = "/data/local/tmp/photo-sources"
private const val SHELL_OUT = "/data/local/tmp/photo-out"
private const val TODAYS_SIDE = 1280
private const val SIZE_SLACK = 0.15

@RunWith(AndroidJUnit4::class)
class BitmapPhotoEncoderTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val log = object : Logger {
        override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

        override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
        override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
        override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
    }
    private val encoder = BitmapPhotoEncoder(instrumentation.targetContext.cacheDir, log)

    private fun hasAv1() = MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
        info.isEncoder && info.supportedTypes.any { it.equals("video/av01", ignoreCase = true) }
    }

    private fun shell(command: String): ByteArray =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command)).use { it.readBytes() }

    private fun handOut(name: String, bytes: ByteArray) {
        val (_, input) = instrumentation.uiAutomation.executeShellCommandRw("cp /dev/stdin $SHELL_OUT/$name")
        ParcelFileDescriptor.AutoCloseOutputStream(input).use { it.write(bytes) }
    }

    @Test
    fun aCameraPhotoIsPostedAsUprightAvifAt2048() {
        val bitmap = Bitmap.createBitmap(6000, 4000, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint()
        paint.color = Color.RED
        canvas.drawRect(0f, 0f, 3000f, 4000f, paint)
        paint.color = Color.BLUE
        canvas.drawRect(3000f, 0f, 6000f, 4000f, paint)
        val jpeg = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        bitmap.recycle()
        val tiff = byteArrayOf(77, 77, 0, 42, 0, 0, 0, 8, 0, 1, 1, 18, 0, 3, 0, 0, 0, 1, 0, 6, 0, 0, 0, 0, 0, 0)
        val exif = "Exif".encodeToByteArray() + byteArrayOf(0, 0) + tiff
        val app1 = byteArrayOf(-1, -31, 0, (exif.size + 2).toByte()) + exif
        val source = jpeg.copyOfRange(0, 2) + app1 + jpeg.copyOfRange(2, jpeg.size)
        val sent = encoder.encode(source, MAX_PHOTO_SIDE, PHOTO_QUALITY, PhotoEncoding.AVIF)!!
        val format = photoFormat(sent)!!
        assertEquals(if (hasAv1()) PhotoMime.PHOTO_MIME_AVIF else PhotoMime.PHOTO_MIME_WEBP, format.mime)
        assertEquals((if (hasAv1()) 1364 else 1365) to 2048, format.width to format.height)
        val upright = BitmapFactory.decodeByteArray(sent, 0, sent.size)
        assertNotNull(upright)
        try {
            assertTrue(Color.red(upright.getPixel(upright.width / 2, upright.height / 4)) > 200)
            assertTrue(Color.blue(upright.getPixel(upright.width / 2, upright.height * 3 / 4)) > 200)
        } finally {
            upright.recycle()
        }
    }

    private fun png(bitmap: Bitmap): ByteArray = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()

    @Test
    fun aPostedPhotoGetsAThumbhashOfItsShapeAndColours() {
        val picture = Bitmap.createBitmap(1500, 2000, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(picture)
        canvas.drawColor(Color.RED)
        canvas.drawRect(0f, 1000f, 1500f, 2000f, Paint().apply { color = Color.BLUE })
        val sent = encoder.encode(png(picture), MAX_PHOTO_SIDE, PHOTO_QUALITY, PhotoEncoding.AVIF)!!
        picture.recycle()
        val blur = thumbHashImage(encoder.thumbhash(sent)!!)!!
        assertTrue("a portrait photo gave ${blur.width}x${blur.height}", blur.width < blur.height)
        fun at(share: Float) = ((blur.height * share).toInt() * blur.width + blur.width / 2) * 4
        fun red(share: Float) = blur.rgba[at(share)].toInt() and 0xff
        fun blue(share: Float) = blur.rgba[at(share) + 2].toInt() and 0xff
        assertTrue("top red ${red(0.15f)} blue ${blue(0.15f)}", red(0.15f) > blue(0.15f) + 80)
        assertTrue("bottom red ${red(0.85f)} blue ${blue(0.85f)}", blue(0.85f) > red(0.85f) + 80)
    }

    @Test
    fun aFailedAvifEncodeStillPostsTheWebpAndLogsAWarning() {
        val warnings = mutableListOf<Pair<String, Throwable?>>()
        val recording = object : Logger {
            override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

            override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
            override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
                warnings += event to cause
            }

            override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit
        }
        val failing = BitmapPhotoEncoder(instrumentation.targetContext.cacheDir, recording, av1 = "stub") { throw IOException("photo_encoder_failed") }
        val source = png(Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888))
        val sent = failing.encode(source, MAX_PHOTO_SIDE, PHOTO_QUALITY, PhotoEncoding.AVIF)!!
        assertEquals(PhotoMime.PHOTO_MIME_WEBP, photoFormat(sent)!!.mime)
        assertEquals(listOf("photo_avif_encode_failed"), warnings.map { it.first })
        assertEquals("photo_encoder_failed", warnings.single().second?.message)
    }

    @Test
    fun aTransparentPictureIsPostedOnWhiteNotBlack() {
        assumeTrue("no AV1 encoder", hasAv1())
        val picture = Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888)
        Canvas(picture).drawRect(400f, 0f, 800f, 600f, Paint().apply { color = Color.WHITE })
        val sent = encoder.encode(png(picture), MAX_PHOTO_SIDE, PHOTO_QUALITY, PhotoEncoding.AVIF)!!
        picture.recycle()
        val decoded = BitmapFactory.decodeByteArray(sent, 0, sent.size)!!
        try {
            val left = decoded.getPixel(200, 300)
            assertTrue(Color.red(left) >= 249 && Color.green(left) >= 249 && Color.blue(left) >= 249)
        } finally {
            decoded.recycle()
        }
    }

    private fun heifwriterThreads() = Thread.getAllStackTraces().keys.count { it.name == "HeifEncoderThread" && it.isAlive }

    @Test
    fun postingManyPhotosLeavesNoEncoderThreads() {
        assumeTrue("no AV1 encoder", hasAv1())
        val source = png(Bitmap.createBitmap(800, 600, Bitmap.Config.ARGB_8888))
        repeat(5) {
            val sent = encoder.encode(source, MAX_PHOTO_SIDE, PHOTO_QUALITY, PhotoEncoding.AVIF)!!
            assertEquals(PhotoMime.PHOTO_MIME_AVIF, photoFormat(sent)!!.mime)
        }
        assertEquals(0, heifwriterThreads())
    }

    @Test
    fun aPhoneAvifMadeOfTilesShowsWhole() {
        val bytes = instrumentation.context.assets.open("phone-grid.avif").use { it.readBytes() }
        val shown = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        assertNotNull(shown)
        assertEquals(2048 to 1365, shown.width to shown.height)
        shown.recycle()
    }

    @Test
    fun samplePhotosCostAboutTodaysWebpBytes() {
        assumeTrue("no AV1 encoder", hasAv1())
        val names = String(shell("ls $SHELL_SOURCES")).lines().filter { it.endsWith(".jpg") }
        assumeTrue("no jpg in $SHELL_SOURCES", names.isNotEmpty())
        var avifTotal = 0L
        var webpTotal = 0L
        for (name in names) {
            val source = shell("cat $SHELL_SOURCES/$name")
            val avif = encoder.encode(source, MAX_PHOTO_SIDE, PHOTO_QUALITY, PhotoEncoding.AVIF)!!
            val webp = encoder.encode(source, TODAYS_SIDE, PHOTO_QUALITY, PhotoEncoding.WEBP)!!
            handOut("${name.removeSuffix(".jpg")}.avif", avif)
            Log.i("PhotoSize", "photo_size name=$name avif=${avif.size} webp=${webp.size}")
            avifTotal += avif.size
            webpTotal += webp.size
        }
        Log.i("PhotoSize", "photo_size_total avif=$avifTotal webp=$webpTotal")
        assertTrue("avif $avifTotal against webp $webpTotal", abs(avifTotal.toDouble() / webpTotal - 1) <= SIZE_SLACK)
    }
}
