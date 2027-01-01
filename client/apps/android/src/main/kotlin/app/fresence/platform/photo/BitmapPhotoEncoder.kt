package app.fresence.platform.photo

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.media.ExifInterface
import android.media.MediaCodecList
import android.os.Handler
import android.os.HandlerThread
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.heifwriter.AvifWriter
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.client.runtime.PhotoEncoding
import app.fresence.model.CropRect
import app.fresence.thumbhash.THUMBHASH_MAX_SIDE
import app.fresence.thumbhash.argbToThumbHash
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.max
import kotlin.math.min

private const val QUARTER_TURN_DEGREES = 90f

private const val AVIF_QUALITY = 70
private const val AVIF_TIMEOUT_MS = 30_000L
private val av1Encoder by lazy {
    MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.firstOrNull { info ->
        info.isEncoder && info.supportedTypes.any { it.equals("video/av01", ignoreCase = true) }
    }?.name
}
private val codecLogged = AtomicBoolean()

// heifwriter 1.2.0 starts a HandlerThread per writer and never quits it unless it is given a handler.
private val avifHandler by lazy { Handler(HandlerThread("AvifEncoder").apply { start() }.looper) }

class BitmapPhotoEncoder(
    private val cacheDir: File,
    private val log: Logger,
    private val av1: String? = av1Encoder,
    private val avif: (Bitmap) -> ByteArray = { writeAvif(cacheDir, it) },
) : PhotoEncoder {
    override fun thumbhash(photo: ByteArray): ByteString? {
        val small = decodeUpright(photo, THUMBHASH_MAX_SIDE) ?: return null
        val argb = IntArray(small.width * small.height)
        small.getPixels(argb, 0, small.width, 0, 0, small.width, small.height)
        val hash = argbToThumbHash(small.width, small.height, argb).toByteString()
        small.recycle()
        return hash
    }

    override fun encode(image: ByteArray, maxSide: Int, quality: Int, crop: CropRect?, format: PhotoEncoding): ByteArray? {
        val shaped = decodeUpright(image, maxSide, crop) ?: return null
        return try {
            val avifBytes = if (format == PhotoEncoding.AVIF && av1 != null) avifOrNull(shaped) else null
            if (avifBytes != null) {
                logCodecOnce("image/avif", av1)
                return avifBytes
            }
            val webp = ByteArrayOutputStream().use { out ->
                if (shaped.compress(Bitmap.CompressFormat.WEBP_LOSSY, quality, out)) out.toByteArray() else null
            }
            if (webp != null && format == PhotoEncoding.AVIF) logCodecOnce("image/webp", null)
            webp
        } finally {
            shaped.recycle()
        }
    }

    private fun avifOrNull(bitmap: Bitmap): ByteArray? {
        val flat = onWhite(bitmap)
        val even = evenSides(flat)
        return try {
            avif(even)
        } catch (e: Exception) {
            log.warn("photo_avif_encode_failed", cause = e)
            null
        } finally {
            if (even !== flat) even.recycle()
            if (flat !== bitmap) flat.recycle()
        }
    }

    private fun logCodecOnce(mime: String, encoder: String?) {
        if (codecLogged.compareAndSet(false, true)) log.info("photo_codec_chosen", "mime" to mime, "encoder" to encoder)
    }
}

private fun onWhite(bitmap: Bitmap): Bitmap {
    if (!bitmap.hasAlpha()) return bitmap
    val flat = Bitmap.createBitmap(bitmap.width, bitmap.height, Bitmap.Config.ARGB_8888)
    Canvas(flat).apply {
        drawColor(Color.WHITE)
        drawBitmap(bitmap, 0f, 0f, null)
    }
    return flat
}

// MIAF requires even sides of a 4:2:0 grid and libavif in strict mode (Chrome, a web client) refuses an odd one.
private fun evenSides(bitmap: Bitmap): Bitmap {
    val width = bitmap.width and 1.inv()
    val height = bitmap.height and 1.inv()
    if (width == bitmap.width && height == bitmap.height || width == 0 || height == 0) return bitmap
    return Bitmap.createBitmap(bitmap, 0, 0, width, height)
}

private fun writeAvif(cacheDir: File, bitmap: Bitmap): ByteArray {
    val target = File.createTempFile("fresence-photo-", ".avif", cacheDir)
    try {
        AvifWriter.Builder(target.path, bitmap.width, bitmap.height, AvifWriter.INPUT_MODE_BITMAP)
            .setQuality(AVIF_QUALITY).setHandler(avifHandler).build().use { writer ->
                writer.start()
                writer.addBitmap(bitmap)
                writer.stop(AVIF_TIMEOUT_MS)
            }
        return target.readBytes()
    } finally {
        target.delete()
    }
}

// The shorter side of the result covers [cover] pixels, a smaller picture stays as it is.
fun uprightImage(image: ByteArray, cover: Int = Int.MAX_VALUE): ImageBitmap {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(image, 0, image.size, bounds)
    val short = min(bounds.outWidth, bounds.outHeight)
    val maxSide = if (short <= cover) Int.MAX_VALUE else (cover.toLong() * max(bounds.outWidth, bounds.outHeight) / short).toInt()
    return requireNotNull(decodeUpright(image, maxSide)) { "photo_unreadable" }.asImageBitmap()
}

fun decodeUpright(image: ByteArray, maxSide: Int, crop: CropRect? = null): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(image, 0, image.size, bounds)
    if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
    val side = max(bounds.outWidth, bounds.outHeight)
    val decodeSide = if (crop == null) maxSide else Int.MAX_VALUE
    val sampled = BitmapFactory.Options().apply {
        inSampleSize = sampleSize(side, decodeSide)
        if (side / inSampleSize > decodeSide) {
            inScaled = true
            inDensity = side / inSampleSize
            inTargetDensity = decodeSide
        }
    }
    val decoded = BitmapFactory.decodeByteArray(image, 0, image.size, sampled) ?: return null
    val scale = if (crop == null) min(1f, maxSide.toFloat() / max(decoded.width, decoded.height)) else 1f
    val matrix = orientation(image).apply {
        postScale(scale, scale)
        if (crop != null) postRotate(crop.quarterTurns * QUARTER_TURN_DEGREES)
    }
    val shaped = Bitmap.createBitmap(decoded, 0, 0, decoded.width, decoded.height, matrix, true)
    if (shaped !== decoded) decoded.recycle()
    if (crop == null) return shaped
    val sourceCrop = crop.inSource(shaped.width, shaped.height)
    if (sourceCrop.size > shaped.width - sourceCrop.left || sourceCrop.size > shaped.height - sourceCrop.top) {
        shaped.recycle()
        return null
    }
    val square = Bitmap.createBitmap(shaped, sourceCrop.left, sourceCrop.top, sourceCrop.size, sourceCrop.size)
    if (square !== shaped) shaped.recycle()
    val size = min(sourceCrop.size, maxSide)
    val scaled = Bitmap.createScaledBitmap(square, size, size, true)
    if (scaled !== square) square.recycle()
    return scaled
}

internal fun sampleSize(side: Int, maxSide: Int): Int {
    var sample = 1
    while (side / (sample * 2) >= maxSide) sample *= 2
    return sample
}

private fun orientation(image: ByteArray): Matrix {
    val tag = try {
        ExifInterface(ByteArrayInputStream(image)).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
    } catch (_: IOException) {
        ExifInterface.ORIENTATION_NORMAL
    }
    return Matrix().apply {
        when (tag) {
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> setScale(-1f, 1f)
            ExifInterface.ORIENTATION_ROTATE_180 -> setRotate(180f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> setScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                setRotate(90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_90 -> setRotate(90f)
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                setRotate(-90f)
                postScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_ROTATE_270 -> setRotate(-90f)
        }
    }
}
