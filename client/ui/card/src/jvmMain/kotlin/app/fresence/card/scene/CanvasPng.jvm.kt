package app.fresence.card.scene

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

internal actual fun ImageBitmap.png(): ByteArray = Image.makeFromBitmap(asSkiaBitmap()).use { image ->
    requireNotNull(image.encodeToData(EncodedImageFormat.PNG)) { "the picture was not encoded" }.use { it.bytes }
}
