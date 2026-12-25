@file:Suppress("ktlint:compose:mutable-state-autoboxing")

package app.fresence.card.tile

import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import app.fresence.media.ClipDecoder
import app.fresence.media.clipFrames
import app.fresence.media.clipSource
import app.fresence.thumbhash.RgbaImage
import kotlinx.coroutines.flow.first
import org.jetbrains.skia.ColorAlphaType
import org.jetbrains.skia.ColorType
import org.jetbrains.skia.ImageInfo
import kotlin.time.Duration.Companion.seconds
import org.jetbrains.skia.Image as SkiaImage

private const val BYTES_PER_PIXEL = 4

actual fun RgbaImage.toImageBitmap(): ImageBitmap =
    SkiaImage.makeRaster(ImageInfo(width, height, ColorType.RGBA_8888, ColorAlphaType.UNPREMUL), rgba, width * BYTES_PER_PIXEL)
        .toComposeImageBitmap()

actual suspend fun clipFirstFrame(file: String, side: Int?, decoder: ClipDecoder?): ImageBitmap? {
    val source = clipSource(file)
    return clipFrames(source.url, listOf(source.start.seconds), side ?: 0).first()
}

// A browser cannot tell cheaply whether a video has an audio track; clips here come from the microphone-recording demo.
actual suspend fun clipHasSound(file: String, decoder: ClipDecoder?): Boolean = !clipSource(file).muted
