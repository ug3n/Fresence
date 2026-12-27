package app.fresence.uikit

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.unit.IntRect
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.pow
import kotlin.math.sqrt

private const val LINEAR_THRESHOLD = 0.04045f
private const val LINEAR_SLOPE = 12.92f
private const val GAMMA = 2.4f
private const val GAMMA_OFFSET = 0.055f
private const val GAMMA_SCALE = 1.055f
private const val SCALE = 100f

private class OkLab(val l: Float, val a: Float, val b: Float)

private fun linear(channel: Float): Float = if (channel <= LINEAR_THRESHOLD) channel / LINEAR_SLOPE else ((channel + GAMMA_OFFSET) / GAMMA_SCALE).pow(GAMMA)

private fun Color.toOkLab(): OkLab {
    val r = linear(red)
    val g = linear(green)
    val b = linear(blue)
    val l = cbrt(0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b)
    val m = cbrt(0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b)
    val s = cbrt(0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b)
    return OkLab(
        0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s,
        1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s,
        0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s,
    )
}

// Bit i of a pixel's mask is set when each of its channels is within slack of colors[i].
class ColorMatch(colors: List<Color>, slack: Float) {
    init {
        require(colors.size <= Long.SIZE_BITS) { "${colors.size} colors" }
    }

    private val red = channelNear(colors, slack) { it.red }
    private val green = channelNear(colors, slack) { it.green }
    private val blue = channelNear(colors, slack) { it.blue }

    fun of(argb: Int): Long = red[argb shr 16 and 0xFF] and green[argb shr 8 and 0xFF] and blue[argb and 0xFF]

    fun at(map: PixelMap, x: Int, y: Int): Long = of(map.buffer[map.bufferOffset + y * map.stride + x])
}

private fun channelNear(colors: List<Color>, slack: Float, channel: (Color) -> Float) = LongArray(256) { value ->
    colors.indices.fold(0L) { bits, i -> if (abs(value / 255f - channel(colors[i])) < slack) bits or (1L shl i) else bits }
}

fun PixelMap.boundsOf(match: ColorMatch, area: IntRect = IntRect(0, 0, width, height), runsOver: Int = 0): IntRect? {
    var left = Int.MAX_VALUE
    var top = Int.MAX_VALUE
    var right = -1
    var bottom = -1
    for (y in area.top until area.bottom) {
        val row = bufferOffset + y * stride
        var run = 0
        for (x in area.left until area.right) {
            run = if (match.of(buffer[row + x]) == 0L) 0 else run + 1
            if (run <= runsOver) continue
            if (x - run + 1 < left) left = x - run + 1
            if (x > right) right = x
            if (y < top) top = y
            if (y > bottom) bottom = y
        }
    }
    return if (right < 0) null else IntRect(left, top, right + 1, bottom + 1)
}

// Euclidean distance in OKLab times 100: black to white is 100, a just noticeable difference between flat patches is about 2.
fun oklabDistance(from: Color, to: Color): Float {
    val x = from.toOkLab()
    val y = to.toOkLab()
    val dl = x.l - y.l
    val da = x.a - y.a
    val db = x.b - y.b
    return sqrt(dl * dl + da * da + db * db) * SCALE
}
