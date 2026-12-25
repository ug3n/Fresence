package app.fresence.card.tile

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.card.media.aspect
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class Recording(private val inner: Canvas) : Canvas by inner {
    val blends = mutableListOf<BlendMode>()
    var layers = 0

    override fun saveLayer(bounds: Rect, paint: Paint) {
        layers++
        inner.saveLayer(bounds, paint)
    }

    override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
        blends += paint.blendMode
        inner.drawRect(left, top, right, bottom, paint)
    }

    override fun drawCircle(center: Offset, radius: Float, paint: Paint) {
        blends += paint.blendMode
        inner.drawCircle(center, radius, paint)
    }

    override fun drawRoundRect(left: Float, top: Float, right: Float, bottom: Float, radiusX: Float, radiusY: Float, paint: Paint) {
        blends += paint.blendMode
        inner.drawRoundRect(left, top, right, bottom, radiusX, radiusY, paint)
    }

    override fun drawPath(path: Path, paint: Paint) {
        blends += paint.blendMode
        inner.drawPath(path, paint)
    }
}

private class Drawn(val recording: Recording, bitmap: ImageBitmap) {
    private val pixels = bitmap.toPixelMap()

    fun alphaAt(x: Float, y: Float): Float = pixels[x.toInt(), y.toInt()].alpha

    fun toneAt(x: Float, y: Float): Float = pixels[x.toInt(), y.toInt()].red

    fun assertNoCompositing() {
        assertEquals(0, recording.layers, "no offscreen layer")
        assertTrue(recording.blends.all { it == BlendMode.SrcOver }, "cuts are geometry, not blend modes: ${recording.blends.distinct()}")
    }
}

private fun draw(width: Int, height: Int, block: DrawScope.() -> Unit): Drawn {
    val bitmap = ImageBitmap(width, height)
    val recording = Recording(Canvas(bitmap))
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, recording, Size(width.toFloat(), height.toFloat()), block)
    return Drawn(recording, bitmap)
}

private val Ink = FlatInk(Color(0f, 0f, 0f), Color(0.5f, 0.5f, 0.5f), Color(0.8f, 0.8f, 0.8f))

class CutsWithoutLayersTest {
    @Test
    fun driveFigureDrawsItsRimSlotAndLightSolidOverALightInsideAndASoftLevel() {
        val height = 200
        val width = (height * Figure.DRIVE.aspect).toInt()
        val drawn = draw(width, height) { drawFigure(Figure.DRIVE, 0.5f, Ink) }
        assertEquals(0f, drawn.toneAt(width * 0.4f, height * 0.64f), 0.02f, "slot")
        assertEquals(0f, drawn.toneAt(width * 0.8f, height * 0.82f), 0.02f, "light")
        assertEquals(0f, drawn.toneAt(width * 0.4f, height * 0.95f), 0.02f, "rim")
        assertEquals(0.5f, drawn.toneAt(width * 0.4f, height * 0.8f), 0.02f, "used level")
        assertEquals(0.8f, drawn.toneAt(width * 0.4f, height * 0.3f), 0.02f, "free inside")
        drawn.assertNoCompositing()
    }

    @Test
    fun everyFigureDrawsWithoutALayerOrBlendMode() {
        Figure.entries.forEach { figure ->
            val drawn = draw(260, 200) { drawFigure(figure, 0.5f, Ink) }
            drawn.assertNoCompositing()
        }
    }

    @Test
    fun dimmLeavesItsChipsOpenWithoutALayer() {
        val width = 200
        val height = 100
        val drawn = draw(width, height) { drawDimm(Color.Black) }
        val board = height * 0.64f
        val chip = board * 0.5f
        val gap = (width - chip * 3) / 4
        repeat(3) { i ->
            assertEquals(0f, drawn.alphaAt(gap + i * (chip + gap) + chip / 2, board / 2), "chip $i")
        }
        assertEquals(1f, drawn.alphaAt(gap / 2, board / 2), "board between the chips")
        drawn.assertNoCompositing()
    }

    @Test
    fun chipFillIsDrawnWithoutALayerOrBlendMode() {
        val drawn = draw(100, 100) { drawChipFill(Ink, 0.5f) }
        assertEquals(0.8f, drawn.toneAt(50f, 20f), 0.01f)
        assertEquals(0.5f, drawn.toneAt(50f, 80f), 0.01f)
        drawn.assertNoCompositing()
    }
}
