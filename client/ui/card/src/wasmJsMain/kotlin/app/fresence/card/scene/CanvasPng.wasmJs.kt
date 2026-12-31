package app.fresence.card.scene

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asSkiaBitmap
import org.jetbrains.skia.EncodedImageFormat
import org.jetbrains.skia.Image

internal actual fun ImageBitmap.png(): ByteArray {
    val image = Image.makeFromBitmap(asSkiaBitmap())
    val data = requireNotNull(image.encodeToData(EncodedImageFormat.PNG)) { "the picture was not encoded" }
    return data.bytes.also {
        data.close()
        image.close()
    }
}
