package app.fresence.desktop.journey

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import java.awt.Color
import java.awt.image.BufferedImage
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val CODES = 300
private const val CODE_LENGTH = 195
private const val CODE_SIDE = 344
private const val MARGIN = 100
private const val LOOKS = 5
private val CodeLetters = ('A'..'Z') + ('a'..'z') + ('0'..'9')

class HeldCameraTest {
    @Test
    fun aCodeUnreadableAtOneAngleIsReadAtTheNext() {
        val random = Random(7)
        val codes = List(CODES) { String(CharArray(CODE_LENGTH) { CodeLetters.random(random) }) }

        val looksNeeded = codes.map { code ->
            val camera = HeldCamera()
            val picture = pictureOf(code)
            (1..LOOKS).firstOrNull { camera.look(picture) == code }
        }

        assertEquals(0, looksNeeded.count { it == null }, "codes never read")
        assertTrue(looksNeeded.any { it != 1 }, "every code was read at the first look, so this test proves nothing")
    }

    private fun pictureOf(code: String): BufferedImage {
        val hints = mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.M, EncodeHintType.MARGIN to 0)
        val modules = QRCodeWriter().encode(code, BarcodeFormat.QR_CODE, 0, 0, hints)
        val side = CODE_SIDE + 2 * MARGIN
        return BufferedImage(side, side, BufferedImage.TYPE_INT_RGB).also { picture ->
            for (y in 0 until side) {
                for (x in 0 until side) {
                    val column = Math.floorDiv((x - MARGIN) * modules.width, CODE_SIDE)
                    val row = Math.floorDiv((y - MARGIN) * modules.height, CODE_SIDE)
                    val dark = column in 0 until modules.width && row in 0 until modules.height && modules[column, row]
                    picture.setRGB(x, y, (if (dark) Color.BLACK else Color.WHITE).rgb)
                }
            }
        }
    }
}
