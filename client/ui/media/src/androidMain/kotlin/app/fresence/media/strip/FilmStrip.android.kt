package app.fresence.media.strip

import android.media.MediaMetadataRetriever
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.IntSize
import app.fresence.media.Lease
import app.fresence.media.Leases
import app.fresence.media.retriever
import kotlinx.coroutines.Dispatchers
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

internal actual val PlatformStripDecoder: ClipStripDecoder? = object : ClipStripDecoder {
    override val stripDecodesOn = Dispatchers.IO

    override fun openStrip(file: String): ClipStripReader? {
        val lease = Leases.retriever()
        val strip = try {
            lease.value.setDataSource(file)
            lease.value.number(MediaMetadataRetriever.METADATA_KEY_DURATION)?.let { RetrieverStrip(lease, it.milliseconds) }
        } catch (_: RuntimeException) {
            null
        }
        if (strip == null) lease.close()
        return strip
    }
}

// Closer frames than this share a keyframe in a recorded clip, so they are decoded exactly.
private val KeyframeSpacing = 1.seconds

private class RetrieverStrip(private val lease: Lease<MediaMetadataRetriever>, override val length: Duration) : ClipStripReader {
    private val option =
        if (length / FILM_STRIP_FRAMES >= KeyframeSpacing) MediaMetadataRetriever.OPTION_CLOSEST_SYNC else MediaMetadataRetriever.OPTION_CLOSEST

    override fun frameAt(at: Duration, cell: IntSize): ImageBitmap? = try {
        val retriever = lease.value
        val width = retriever.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)
        val height = retriever.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)
        if (width == null || height == null) {
            null
        } else {
            val rotation = retriever.number(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION) ?: 0
            val side = stripBoxSide(width, height, rotation, cell)
            retriever.getScaledFrameAtTime(at.inWholeMicroseconds, option, side, side)?.asImageBitmap()
        }
    } catch (_: RuntimeException) {
        null
    }

    override fun close() = lease.close()
}

private fun MediaMetadataRetriever.number(key: Int): Int? = extractMetadata(key)?.toIntOrNull()
