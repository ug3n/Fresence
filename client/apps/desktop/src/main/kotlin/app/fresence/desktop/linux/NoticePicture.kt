package app.fresence.desktop.linux

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.platform.Font
import app.fresence.card.sticker.stickerPicture
import app.fresence.uikit.resources.Res
import fresence.content.v1.Sticker
import org.freedesktop.dbus.Struct
import org.freedesktop.dbus.annotations.Position
import org.freedesktop.dbus.types.Variant

private const val PICTURE_PX = 256
private const val STICKER_FONT = "font/google_sans.ttf"
private const val CHANNELS = 4
private const val CHANNEL_BITS = 8
private const val CHANNEL_MAX = 255
private const val IMAGE_DATA_SIGNATURE = "(iiibiiay)"

internal suspend fun noticePicture(sticker: Sticker): ImageBitmap? {
    val font = Font(STICKER_FONT, Res.readBytes(STICKER_FONT), FontWeight.Bold)
    return stickerPicture(sticker, PICTURE_PX, PICTURE_PX, createFontFamilyResolver(), FontFamily(font))
}

@Suppress("unused")
internal class ImageData(
    @field:Position(0) val width: Int,
    @field:Position(1) val height: Int,
    @field:Position(2) val rowStride: Int,
    @field:Position(3) val hasAlpha: Boolean,
    @field:Position(4) val bitsPerSample: Int,
    @field:Position(5) val channels: Int,
    @field:Position(6) val data: ByteArray,
) : Struct()

internal fun imageHint(picture: ImageBitmap): Variant<ImageData> {
    val pixels = picture.toPixelMap()
    val data = ByteArray(pixels.width * pixels.height * CHANNELS)
    for (y in 0 until pixels.height) {
        for (x in 0 until pixels.width) {
            val color = pixels[x, y]
            val at = (y * pixels.width + x) * CHANNELS
            listOf(color.red, color.green, color.blue, color.alpha).forEachIndexed { i, value -> data[at + i] = (value * CHANNEL_MAX + 0.5f).toInt().toByte() }
        }
    }
    val image = ImageData(pixels.width, pixels.height, pixels.width * CHANNELS, true, CHANNEL_BITS, CHANNELS, data)
    return Variant(image, IMAGE_DATA_SIGNATURE)
}
