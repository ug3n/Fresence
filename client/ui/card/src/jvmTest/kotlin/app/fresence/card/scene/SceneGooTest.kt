package app.fresence.card.scene

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals

private const val UNIT = 3f
private const val WIDE = 312f
private const val HIGH = 152f

class SceneGooTest {
    private val blobs = floatArrayOf(60f, 100f, 18f, 92f, 96f, 14f, 170f, 60f, 22f, 240f, 130f, 12f, 280f, 40f, 9f)

    private fun joined(x: Float, y: Float, blobs: FloatArray, blend: Float, floor: Float): Float {
        var d = floor
        for (b in blobs.indices step 3) {
            val r = blobs[b + 2]
            if (r <= 0.3f) continue
            val dx = x - blobs[b]
            val dy = y - blobs[b + 1]
            val c = sqrt(dx * dx + dy * dy) - r
            val h = (0.5f + 0.5f * (d - c) / blend).coerceIn(0f, 1f)
            d += (c - d) * h - blend * h * (1f - h)
        }
        return d
    }

    @Test
    fun aCircleTooFarToJoinLeavesTheDistanceAsItWas() {
        val random = Random(1)
        repeat(20_000) {
            val circles = FloatArray(21) { at -> random.nextFloat() * if (at % 3 == 2) 30f else WIDE }
            val x = random.nextFloat() * WIDE
            val y = random.nextFloat() * HIGH
            val blend = 1f + random.nextFloat() * 30f
            val floor = if (it % 3 == 0) 1000f else random.nextFloat() * 200f - 60f
            assertEquals(joined(x, y, circles, blend, floor), gooDistance(x, y, circles, blend, floor), 0.001f)
        }
    }

    private fun painted(draw: DrawScope.() -> Unit): IntArray {
        val width = (WIDE * UNIT).toInt()
        val height = (HIGH * UNIT).toInt()
        val image = ImageBitmap(width, height)
        CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(image), Size(width.toFloat(), height.toFloat()), draw)
        val pixels = image.toPixelMap()
        return IntArray(width * height) { (pixels[it % width, it / width].alpha * 255).toInt() }
    }

    @Test
    fun theOutlineDrawnWithoutAMaskCoversWhatAntialiasingCovers() {
        val goo = Goo().apply { fill(WIDE, HIGH, blobs, blend = 15f, floor = 130f, wave = 1.8f, phase = 0.7f) }
        val path = Path()
        val width = (WIDE * UNIT).toInt()
        for (level in listOf(0f, -7f)) {
            val smooth = painted {
                goo.trace(path, level, UNIT)
                drawPath(path, Color.Black)
            }
            val drawn = painted { with(goo) { drawOutline(path, level, UNIT, Color.Black, 1f, hardEdge = true) } }
            assertEquals(1.0, drawn.sumOf { it }.toDouble() / smooth.sumOf { it }, 0.002, "a different area at $level")
            val awayFromTheEdge = smooth.indices.filter { at ->
                listOf(at, at - 1, at + 1, at - width, at + width).map { smooth.getOrElse(it) { 0 } }.distinct().let { it == listOf(0) || it == listOf(255) }
            }
            assertEquals(emptyList(), awayFromTheEdge.filter { abs(smooth[it] - drawn[it]) > 1 }.take(5), "painted off the edge at $level")
        }
    }
}
