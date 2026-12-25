package app.fresence.platform.qr

import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.ReaderException
import com.google.zxing.common.HybridBinarizer

enum class QrEffort { FRAME, STILL }

fun decodeQr(source: LuminanceSource, effort: QrEffort): String? {
    val hints = buildMap {
        put(DecodeHintType.POSSIBLE_FORMATS, listOf(BarcodeFormat.QR_CODE))
        put(DecodeHintType.ALSO_INVERTED, true)
        if (effort == QrEffort.STILL) put(DecodeHintType.TRY_HARDER, true)
    }
    return try {
        MultiFormatReader().decode(BinaryBitmap(HybridBinarizer(source)), hints).text
    } catch (_: ReaderException) {
        null
    }
}
