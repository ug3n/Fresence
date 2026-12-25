package app.fresence.devcapture

import kotlin.math.min
import kotlin.math.roundToInt

private const val TARGET_SHORT_SIDE = 1080
private const val MIN_SHORT_SIDE = 540
private const val SHRINK_STEP = 0.75f
private const val BITS_PER_PIXEL = 0.12f
private const val MIN_BITRATE = 8_000_000
private const val MAX_BITRATE = 48_000_000

internal data class EncoderPlan(val width: Int, val height: Int, val frameRate: Int, val bitrate: Int)

internal fun planEncoder(displayWidth: Int, displayHeight: Int, refreshHz: Int, maxFrameRateAt: (width: Int, height: Int) -> Int): EncoderPlan {
    var scale = min(1f, TARGET_SHORT_SIDE.toFloat() / min(displayWidth, displayHeight))
    var width = scaledEven(displayWidth, scale)
    var height = scaledEven(displayHeight, scale)
    while (maxFrameRateAt(width, height) < refreshHz && min(width, height) * SHRINK_STEP >= MIN_SHORT_SIDE) {
        scale *= SHRINK_STEP
        width = scaledEven(displayWidth, scale)
        height = scaledEven(displayHeight, scale)
    }
    val rate = min(refreshHz, maxFrameRateAt(width, height)).takeIf { it > 0 } ?: refreshHz
    val bitrate = (width.toLong() * height * rate * BITS_PER_PIXEL).toLong().coerceIn(MIN_BITRATE.toLong(), MAX_BITRATE.toLong()).toInt()
    return EncoderPlan(width, height, rate, bitrate)
}

private fun scaledEven(side: Int, scale: Float): Int = (side * scale).roundToInt() and 1.inv()
