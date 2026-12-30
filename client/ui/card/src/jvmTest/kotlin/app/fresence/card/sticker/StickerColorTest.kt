package app.fresence.card.sticker

import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import app.fresence.model.GridPoint
import app.fresence.model.Stroke
import app.fresence.model.packStrokes
import fresence.content.v1.Ink
import fresence.content.v1.StickerItem
import kotlin.test.Test
import kotlin.test.assertEquals

private const val PIXELS = 100

class StickerColorTest {
    private val density = Density(1f)
    private val pen = MarkPen(TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr), FontFamily.Default)
    private val line = StickerItem(ink = Ink.INK_RED, strokes = packStrokes(listOf(Stroke(100, listOf(GridPoint(0, 500), GridPoint(1000, 500))))))

    private fun middle(item: StickerItem): Color {
        val image = ImageBitmap(PIXELS, PIXELS)
        val mark = checkNotNull(stickerMark(item))
        CanvasDrawScope().draw(density, LayoutDirection.Ltr, Canvas(image), Size(PIXELS.toFloat(), PIXELS.toFloat())) {
            drawMarks(listOf(mark), Rect(0f, 0f, size.width, size.height), pen)
        }
        return image.toPixelMap()[PIXELS / 2, PIXELS / 2]
    }

    @Test
    fun aColouredItemDrawsItsColourRatherThanItsInk() {
        assertEquals(Color(0xFFFF8800), middle(line.copy(color = 0xFF8800)))
    }

    @Test
    fun anItemWithoutAColourOrWithOneAboveRgbDrawsItsInk() {
        assertEquals(inkColor(Ink.INK_RED), middle(line))
        assertEquals(inkColor(Ink.INK_RED), middle(line.copy(color = 0x1FF8800)))
    }
}
