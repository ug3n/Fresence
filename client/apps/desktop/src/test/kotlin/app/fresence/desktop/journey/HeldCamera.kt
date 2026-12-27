package app.fresence.desktop.journey

import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import java.awt.Color
import java.awt.RenderingHints
import java.awt.image.BufferedImage

private val HAND_TURNS = listOf(0.0, 7.0, -12.0, 4.0, -5.0)

// ZXing takes data for a corner eye in about one code of a hundred, at one angle and not at the next.
internal class HeldCamera {
    private var looks = 0

    fun look(picture: BufferedImage): String? = picture.turned(HAND_TURNS[looks++ % HAND_TURNS.size]).readCode()
}

private fun BufferedImage.turned(degrees: Double): BufferedImage {
    if (degrees == 0.0) return this
    return BufferedImage(width, height, BufferedImage.TYPE_INT_RGB).also { turned ->
        val canvas = turned.createGraphics()
        canvas.color = Color.WHITE
        canvas.fillRect(0, 0, width, height)
        canvas.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
        canvas.rotate(Math.toRadians(degrees), width / 2.0, height / 2.0)
        canvas.drawImage(this, 0, 0, null)
        canvas.dispose()
    }
}

private fun BufferedImage.readCode(): String? = try {
    val pixels = RGBLuminanceSource(width, height, getRGB(0, 0, width, height, null, 0, width))
    QRCodeReader().decode(BinaryBitmap(HybridBinarizer(pixels))).text
} catch (_: ReaderException) {
    null
}
