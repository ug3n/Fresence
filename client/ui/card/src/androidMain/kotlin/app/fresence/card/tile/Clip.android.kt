package app.fresence.card.tile

import android.graphics.Bitmap
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.fresence.card.resources.Res
import app.fresence.media.ASSET_FILE_PREFIX
import app.fresence.media.ClipDecoder
import app.fresence.media.Leases
import app.fresence.media.coverSize
import app.fresence.media.retriever
import app.fresence.media.useValue
import app.fresence.thumbhash.RgbaImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import java.io.IOException

private const val BYTES_PER_PIXEL = 4
private const val AUDIO_MIME_PREFIX = "audio/"

actual fun RgbaImage.toImageBitmap(): ImageBitmap = rgbaBitmap().asImageBitmap()

fun RgbaImage.rgbaBitmap(): Bitmap {
    val colors = IntArray(width * height) { i ->
        val o = i * BYTES_PER_PIXEL
        (rgba[o + 3].toInt() and 0xff shl 24) or (rgba[o].toInt() and 0xff shl 16) or
            (rgba[o + 1].toInt() and 0xff shl 8) or (rgba[o + 2].toInt() and 0xff)
    }
    return Bitmap.createBitmap(colors, width, height, Bitmap.Config.ARGB_8888)
}

actual suspend fun clipFirstFrame(file: String, side: Int?, decoder: ClipDecoder?): ImageBitmap? {
    val asset = assetSource(file)
    return withContext(Dispatchers.IO) { readFirstFrame(file, asset) { retriever -> side?.let { retriever.coverBox(it) } } }?.asImageBitmap()
}

actual suspend fun clipHasSound(file: String, decoder: ClipDecoder?): Boolean {
    val asset = assetSource(file)
    return withContext(Dispatchers.IO) { hasAudioTrack(file, asset) }
}

private fun hasAudioTrack(file: String, asset: MediaDataSource?): Boolean {
    val extractor = MediaExtractor()
    return try {
        if (asset != null) extractor.setDataSource(asset) else extractor.setDataSource(file)
        (0 until extractor.trackCount).any { extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith(AUDIO_MIME_PREFIX) == true }
    } catch (_: IOException) {
        false
    } catch (_: RuntimeException) {
        false
    } finally {
        extractor.release()
    }
}

fun readClipFirstFrame(file: String, width: Int? = null, height: Int? = null): Bitmap? =
    readFirstFrame(file, null) { if (width != null && height != null) width to height else null }

private fun readFirstFrame(file: String, asset: MediaDataSource?, box: (MediaMetadataRetriever) -> Pair<Int, Int>?): Bitmap? = try {
    Leases.retriever().useValue { retriever ->
        if (asset != null) retriever.setDataSource(asset) else retriever.setDataSource(file)
        val size = box(retriever)
        if (size != null) {
            retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, size.first, size.second)
        } else {
            retriever.getFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
        }
    }
} catch (_: RuntimeException) {
    null
}

private fun MediaMetadataRetriever.coverBox(side: Int): Pair<Int, Int>? {
    val width = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: return null
    val height = extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: return null
    val cover = coverSize(width, height, side) ?: return null
    val longer = maxOf(cover.width, cover.height)
    return longer to longer
}

private const val COMPOSE_RESOURCES_ROOT = "composeResources/app.fresence.ui.resources/"

private class BytesSource(private val bytes: ByteArray) : MediaDataSource() {
    override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int {
        if (position >= bytes.size) return -1
        val count = minOf(size, bytes.size - position.toInt())
        bytes.copyInto(buffer, offset, position.toInt(), position.toInt() + count)
        return count
    }

    override fun getSize(): Long = bytes.size.toLong()

    override fun close() {}
}

private suspend fun assetSource(file: String): MediaDataSource? =
    file.takeIf { it.startsWith(ASSET_FILE_PREFIX) }?.let { BytesSource(Res.readBytes(it.substringAfter(COMPOSE_RESOURCES_ROOT))) }
