package app.fresence.platform.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.qrcode.QRCodeWriter
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val SIDE_PX = 600
private const val BLACK = 0xFF000000.toInt()
private const val WHITE = 0xFFFFFFFF.toInt()
private const val LINK = "https://fresence.example/join#AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA"

class QrDecoderTest {
    @Test
    fun readsAShareLinkFromACameraFrameAndAScreenshot() {
        val code = render(LINK, dark = BLACK, light = WHITE)
        assertEquals(LINK, decodeQr(code, QrEffort.FRAME))
        assertEquals(LINK, decodeQr(code, QrEffort.STILL))
    }

    @Test
    fun readsALightCodeOnADarkBackground() {
        assertEquals(LINK, decodeQr(render(LINK, dark = WHITE, light = BLACK), QrEffort.FRAME))
    }

    @Test
    fun aPictureWithoutACodeYieldsNothing() {
        assertNull(decodeQr(RGBLuminanceSource(SIDE_PX, SIDE_PX, IntArray(SIDE_PX * SIDE_PX) { WHITE }), QrEffort.STILL))
    }
}

private fun render(text: String, dark: Int, light: Int): RGBLuminanceSource {
    val matrix = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, SIDE_PX, SIDE_PX)
    val pixels = IntArray(SIDE_PX * SIDE_PX) { if (matrix[it % SIDE_PX, it / SIDE_PX]) dark else light }
    return RGBLuminanceSource(SIDE_PX, SIDE_PX, pixels)
}
