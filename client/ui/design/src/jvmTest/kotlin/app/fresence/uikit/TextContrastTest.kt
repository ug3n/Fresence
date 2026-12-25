package app.fresence.uikit

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TextContrastTest {
    private fun patch(fill: Color, ink: Color) = List(80) { fill } + List(20) { ink }

    @Test
    fun blackAndWhiteAreTwentyOneToOne() {
        assertEquals(21f, contrastRatio(Color.Black, Color.White), 0.01f)
    }

    @Test
    fun darkTextOnALightFillPasses() {
        assertNull(textOnFillProblem("label", patch(Color(0xFFF2F2F2), Color(0xFF202020))))
    }

    @Test
    fun lightTextOnALightFillIsReportedWithBothColours() {
        val problem = assertNotNull(textOnFillProblem("label", patch(Color(0xFFE8E8E8), Color(0xFFB0B0B0))))
        assertTrue("#e8e8e8" in problem && "#b0b0b0" in problem && "label" in problem, problem)
    }

    @Test
    fun darkTextOnADarkFillIsReported() {
        assertNotNull(textOnFillProblem("dark", patch(Color(0xFF1C1B1F), Color(0xFF4A4A50))))
    }

    @Test
    fun aFlatPatchHasNoInkToJudge() {
        assertNull(textOnFillProblem("blank", List(100) { Color(0xFF808080) }))
    }
}
