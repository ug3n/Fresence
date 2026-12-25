package app.fresence.card.tile

import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.sp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ScriptTextFitTest {
    private val density = Density(1f)
    private val measurer = TextMeasurer(createFontFamilyResolver(), density, LayoutDirection.Ltr)

    private fun fitted(text: String, width: Int, lines: Int): TextLayoutResult = measurer.fitted(text, TextStyle(), 20.sp, width, density) { lines }

    private fun widthAt(text: String, size: Float): Int = measurer.measure(text, TextStyle(fontSize = size.sp), maxLines = 1, softWrap = false).size.width

    @Test
    fun aLongNoteStopsAtTheFloorAndEllipsizes() {
        val shown = fitted("remember to water the plants and feed the cat before leaving ".repeat(5), width = 80, lines = 4)

        assertEquals(TILE_FLOOR_SP.sp, shown.layoutInput.style.fontSize)
        assertEquals(TextOverflow.Ellipsis, shown.layoutInput.overflow)
        assertEquals(4, shown.lineCount)
        assertTrue(shown.hasVisualOverflow)
    }

    @Test
    fun aCaptionSmallerThanTheFloorNeverGrowsOnALargeFont() {
        val large = Density(1f, fontScale = 1.3f)

        val shown = measurer.fitted("overflowing caption ".repeat(5), TextStyle(), 7.sp, 40, large) { 1 }

        assertEquals(7.sp, shown.layoutInput.style.fontSize)
    }

    @Test
    fun aWordIsKeptWholeAtASmallerSizeAboveTheFloor() {
        val word = "Wednesdays"
        val width = widthAt(word, 14f)

        val shown = fitted("on $word", width, lines = 3)

        val size = shown.layoutInput.style.fontSize.value
        assertTrue(size in TILE_FLOOR_SP..14f, "$size")
        val lines = (0 until shown.lineCount).map { shown.layoutInput.text.substring(shown.getLineStart(it), shown.getLineEnd(it)).trim() }
        assertTrue(word in lines || lines == listOf("on $word"), "$lines")
    }
}
