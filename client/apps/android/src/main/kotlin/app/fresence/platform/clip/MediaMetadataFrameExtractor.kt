package app.fresence.platform.clip

import android.graphics.Bitmap
import app.fresence.card.tile.readClipFirstFrame
import app.fresence.client.media.ClipThumbnails
import app.fresence.model.LocalFile
import app.fresence.thumbhash.THUMBHASH_MAX_SIDE
import app.fresence.thumbhash.argbToThumbHash
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.math.max
import kotlin.math.min

private class Frame(val width: Int, val height: Int, val argb: IntArray)

class MediaMetadataFrameExtractor : ClipThumbnails {
    override fun thumbhash(file: LocalFile): ByteString? = firstFrame(file.path)?.let { argbToThumbHash(it.width, it.height, it.argb).toByteString() }

    private fun firstFrame(path: String): Frame? {
        val frame = readClipFirstFrame(path, THUMBHASH_MAX_SIDE, THUMBHASH_MAX_SIDE) ?: return null
        val scale = min(1f, THUMBHASH_MAX_SIDE.toFloat() / max(frame.width, frame.height))
        val width = max(1, (frame.width * scale).toInt())
        val height = max(1, (frame.height * scale).toInt())
        val scaled = Bitmap.createScaledBitmap(frame, width, height, true)
        val pixels = IntArray(width * height)
        scaled.getPixels(pixels, 0, width, 0, 0, width, height)
        if (scaled !== frame) scaled.recycle()
        frame.recycle()
        return Frame(width, height, pixels)
    }
}
