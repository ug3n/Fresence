package app.fresence.card.scene

import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.toPixelMap
import fresence.content.v1.CanvasOp
import fresence.content.v1.CanvasPaint
import fresence.content.v1.CanvasText
import fresence.content.v1.SceneCanvas
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

private const val WIDTH = 120f
private const val HEIGHT = 40f

class PackFontTest {
    private fun drawn(font: String): IntArray {
        val text = CanvasText(text = "Ill 10", x = 4f, y = 28f, size = 24f, font = font, paint = CanvasPaint(color = "#000000"))
        val canvas = SceneCanvas(w = WIDTH, h = HEIGHT, ops = listOf(CanvasOp(text = text)))
        val drawing = CanvasDrawing(canvas, emptyList(), scale = 1f, ribbons = 0f)
        return SkiaCanvasReplayer.replay(drawing, lightColorScheme()).toPixelMap().buffer
    }

    @Test
    fun `a text is drawn with the font its style pack brings`() {
        val packed = drawn("test@1/code")

        assertContentEquals(drawn("google_sans_code"), packed)
        assertFalse(drawn("google_sans").contentEquals(packed))
    }

    @Test
    fun `a font a pack does not have is refused`() {
        assertFailsWith<IllegalStateException> { drawn("test@1/none") }
        assertFailsWith<IllegalArgumentException> { drawn("test@1/../code") }
    }
}
