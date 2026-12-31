package app.fresence.card.scene

import android.graphics.Bitmap
import android.graphics.RectF
import java.nio.ByteBuffer
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val BLOCK = 256
private const val CHANNELS = 4
private const val RANDOM_MAXIMUM = Int.MAX_VALUE
private const val RANDOM_AMPLITUDE = 16807
private const val RANDOM_Q = 127773
private const val RANDOM_R = 2836
private const val COARSE_SAMPLES_A_CELL = 4f
private const val COARSER = 0.7f
private const val BYTE_MAX = 255

internal data class Grain(val frequency: Float, val octaves: Int, val seed: Int)

/** Noise as alpha: the pixel (0, 0) starts at ([left], [top]) in units of the command, [density] pixels are one unit. */
internal class GrainField(val bitmap: Bitmap, val left: Float, val top: Float, val density: Float, val smooth: Boolean)

private data class GrainPart(val grain: Grain, val density: Float, val x: Int, val y: Int, val width: Int, val height: Int)

/** Each command gets the part of the noise it covers and no more, as the cost check counts it; a second replay finds the same part. */
internal class GrainFields {
    private val tables = HashMap<Int, GrainTable>()
    private val fields = HashMap<GrainPart, GrainField>()

    /** [area] is in units of the command, [pixels] is the most a field may take: past it the noise is coarser. */
    fun field(grain: Grain, area: RectF, density: Float, pixels: Float): GrainField {
        var part = grain.part(area, min(density, COARSE_SAMPLES_A_CELL * grain.frequency * (1 shl (grain.octaves - 1))))
        while (part.width.toFloat() * part.height > pixels) part = grain.part(area, part.density * COARSER)
        return fields.getOrPut(part) { render(part, smooth = part.density < density) }
    }

    private fun Grain.part(area: RectF, density: Float): GrainPart {
        val x = floor(area.left * density).toInt() - 1
        val y = floor(area.top * density).toInt() - 1
        val width = max(1, ceil(area.right * density).toInt() + 1 - x)
        val height = max(1, ceil(area.bottom * density).toInt() + 1 - y)
        return GrainPart(this, density, x, y, width, height)
    }

    private fun render(part: GrainPart, smooth: Boolean): GrainField {
        val table = tables.getOrPut(part.grain.seed) { GrainTable(part.grain.seed) }
        val bitmap = Bitmap.createBitmap(part.width, part.height, Bitmap.Config.ALPHA_8)
        bitmap.copyPixelsFromBuffer(ByteBuffer.wrap(table.alpha(part, bitmap.rowBytes)))
        return GrainField(bitmap, part.x / part.density, part.y / part.density, part.density, smooth)
    }
}

/** The tables of Skia's SkPerlinNoiseShader for one seed, the first of its four channels: the desktop draws with that shader. */
private class GrainTable(seed: Int) {
    private var state = seed.let { if (it <= 0) -(it % (RANDOM_MAXIMUM - 1)) + 1 else it }.coerceAtMost(RANDOM_MAXIMUM - 1)
    private val lattice = IntArray(BLOCK) { it }
    private val gradientX = FloatArray(BLOCK)
    private val gradientY = FloatArray(BLOCK)

    init {
        val raw = Array(CHANNELS) { IntArray(BLOCK * 2) { random() % (2 * BLOCK) } }[0]
        for (i in BLOCK - 1 downTo 1) {
            val other = random() % BLOCK
            val kept = lattice[i]
            lattice[i] = lattice[other]
            lattice[other] = kept
        }
        for (i in 0 until BLOCK) {
            val x = (raw[lattice[i] * 2] - BLOCK).toFloat()
            val y = (raw[lattice[i] * 2 + 1] - BLOCK).toFloat()
            val length = hypot(x, y).takeIf { it > 0f } ?: 1f
            gradientX[i] = x / length
            gradientY[i] = y / length
        }
    }

    private fun random(): Int {
        val next = RANDOM_AMPLITUDE * (state % RANDOM_Q) - RANDOM_R * (state / RANDOM_Q)
        state = if (next <= 0) next + RANDOM_MAXIMUM else next
        return state
    }

    fun alpha(part: GrainPart, stride: Int): ByteArray {
        val sums = FloatArray(part.width * part.height)
        var frequency = part.grain.frequency
        var ratio = 1f
        repeat(part.grain.octaves) {
            octave(sums, part, frequency / part.density, frequency / 2, ratio)
            frequency *= 2
            ratio /= 2
        }
        val bytes = ByteArray(stride * part.height)
        for (row in 0 until part.height) {
            for (column in 0 until part.width) {
                val value = (sums[row * part.width + column] / 2 + 0.5f).coerceIn(0f, 1f)
                bytes[row * stride + column] = (value * BYTE_MAX).roundToInt().toByte()
            }
        }
        return bytes
    }

    private fun octave(sums: FloatArray, part: GrainPart, step: Float, shift: Float, ratio: Float) {
        val width = part.width
        val left = IntArray(width)
        val right = IntArray(width)
        val inX = FloatArray(width)
        val easeX = FloatArray(width)
        for (column in 0 until width) {
            val at = (part.x + column + 0.5f) * step + shift
            val cell = floor(at)
            left[column] = lattice[cell.toInt() and (BLOCK - 1)]
            right[column] = lattice[(cell.toInt() + 1) and (BLOCK - 1)]
            inX[column] = at - cell
            easeX[column] = ease(at - cell)
        }
        for (row in 0 until part.height) {
            val at = (part.y + row + 0.5f) * step + shift
            val cell = floor(at)
            val inY = at - cell
            val easeY = ease(inY)
            val upper = cell.toInt()
            for (column in 0 until width) {
                val x = inX[column]
                val a = (left[column] + upper) and (BLOCK - 1)
                val b = (right[column] + upper) and (BLOCK - 1)
                val c = (left[column] + upper + 1) and (BLOCK - 1)
                val d = (right[column] + upper + 1) and (BLOCK - 1)
                val ab = mix(gradientX[a] * x + gradientY[a] * inY, gradientX[b] * (x - 1) + gradientY[b] * inY, easeX[column])
                val cd = mix(gradientX[c] * x + gradientY[c] * (inY - 1), gradientX[d] * (x - 1) + gradientY[d] * (inY - 1), easeX[column])
                sums[row * width + column] += mix(ab, cd, easeY) * ratio
            }
        }
    }

    private fun ease(t: Float) = t * t * (3 - 2 * t)

    private fun mix(a: Float, b: Float, share: Float) = a + (b - a) * share
}
