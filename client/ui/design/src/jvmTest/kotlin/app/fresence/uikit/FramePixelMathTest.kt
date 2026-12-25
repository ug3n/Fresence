package app.fresence.uikit

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PixelMap
import androidx.compose.ui.graphics.toArgb
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

class FramePixelMathTest {
    private val width = 37
    private val height = 23

    private fun randomMap(random: Random, offset: Int = 0, stride: Int = width): PixelMap {
        val alphas = intArrayOf(0, 255, 17, 128, 254)
        val buffer = IntArray(offset + stride * height) {
            val alpha = if (random.nextBoolean()) alphas[random.nextInt(alphas.size)] else random.nextInt(256)
            (alpha shl 24) or random.nextInt(1 shl 24)
        }
        return PixelMap(buffer, width, height, offset, stride)
    }

    private fun referenceDistance(a: Color, b: Color) =
        maxOf(abs(a.red * a.alpha - b.red * b.alpha), abs(a.green * a.alpha - b.green * b.alpha), abs(a.blue * a.alpha - b.blue * b.alpha))

    private fun referenceOver(below: PixelMap, above: PixelMap): PixelMap {
        val buffer = IntArray(width * height)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val top = above[x, y]
                val bottom = below[x, y]
                val alpha = top.alpha + bottom.alpha * (1f - top.alpha)
                fun channel(t: Float, b: Float) = if (alpha == 0f) 0f else (t * top.alpha + b * bottom.alpha * (1f - top.alpha)) / alpha
                buffer[y * width + x] = Color(channel(top.red, bottom.red), channel(top.green, bottom.green), channel(top.blue, bottom.blue), alpha).toArgb()
            }
        }
        return PixelMap(buffer, width, height, 0, width)
    }

    @Test
    fun theInkOfARegionIsTheMeanChannelDistanceOfPremultipliedPixelsFromTheFirstFrame() {
        val random = Random(20261217)
        val trace = FrameTrace(1f, width to height)
        repeat(3) { trace.images += randomMap(random, offset = it * 5, stride = width + it) }
        val region = Rect(3f, 2f, 30f, 19f)
        val expected = trace.images.map { image ->
            var sum = 0f
            for (x in 3 until 30) for (y in 2 until 19) sum += referenceDistance(image[x, y], trace.images[0][x, y])
            sum / ((30 - 3) * (19 - 2))
        }
        assertEquals(expected, trace.inkOf(region))
    }

    @Test
    fun layersCompositeToTheSamePixelsAsTheColourMath() {
        val random = Random(20261218)
        repeat(4) {
            val below = randomMap(random)
            val above = randomMap(random)
            assertEquals(referenceOver(below, above).buffer.toList(), over(below, above).buffer.toList())
        }
    }
}
