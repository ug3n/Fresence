@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.tile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asComposeImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.fresence.media.ClipDecoder
import app.fresence.media.coverSize
import app.fresence.thumbhash.RgbaImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.skia.Bitmap
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import org.jetbrains.skia.SamplingMode
import org.jetbrains.skia.Image as SkiaImage

private const val BYTES_PER_PIXEL = 4

actual fun RgbaImage.toImageBitmap(): ImageBitmap =
    SkiaImage.makeRaster(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL), rgba, width * BYTES_PER_PIXEL)
        .toComposeImageBitmap()

actual suspend fun clipFirstFrame(file: String, side: Int?, decoder: ClipDecoder?): ImageBitmap? {
    decoder ?: return null
    return withContext(Dispatchers.IO) {
        runCatching {
            val frame = decoder.firstFrame(file)
            if (frame != null && side != null) frame.covering(side) else frame
        }.getOrNull()
    }
}

actual suspend fun clipHasSound(file: String, decoder: ClipDecoder?): Boolean {
    decoder ?: return false
    return withContext(Dispatchers.IO) { runCatching { decoder.hasSound(file) }.getOrDefault(false) }
}

private fun ImageBitmap.covering(side: Int): ImageBitmap {
    val cover = coverSize(width, height, side) ?: return this
    val source = asSkiaBitmap()
    val scaled = Bitmap().apply { allocPixels(source.imageInfo.withWidthHeight(cover.width, cover.height)) }
    val image = SkiaImage.makeFromBitmap(source)
    try {
        image.scalePixels(scaled.peekPixels() ?: return this, SamplingMode.LINEAR, false)
    } finally {
        image.close()
    }
    return scaled.asComposeImageBitmap()
}
