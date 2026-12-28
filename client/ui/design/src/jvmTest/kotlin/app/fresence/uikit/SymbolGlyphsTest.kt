package app.fresence.uikit

import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.createFontFamilyResolver
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame

class SymbolGlyphsTest {
    private val glyphs = SymbolGlyphs(createFontFamilyResolver())

    private fun shaped(name: String, density: Density = Density(2f)) = glyphs.glyph(name, FontFamily.Default, 24.dp, density)

    @Test
    fun anIconMountedAgainIsNotShapedAgain() {
        val first = shaped("check")
        repeat(100) { shaped("name_$it") }

        assertSame(first.multiParagraph, shaped("check").multiParagraph)
    }

    @Test
    fun anIconKeepsItsSizeInDpOnEveryDensity() {
        for (density in listOf(Density(1f), Density(2f), Density(2f, fontScale = 1.3f))) {
            val glyph = shaped("check", density)
            val px = with(density) { glyph.layoutInput.style.fontSize.toPx() }

            assertEquals(with(density) { 24.dp.toPx() }, px, absoluteTolerance = 0.01f)
            assertEquals(density, glyph.layoutInput.density)
        }
    }
}
