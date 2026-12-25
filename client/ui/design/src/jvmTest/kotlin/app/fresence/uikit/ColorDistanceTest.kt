package app.fresence.uikit

import androidx.compose.ui.graphics.Color
import kotlin.test.Test
import kotlin.test.assertEquals

private fun grey(level: Int) = Color(level, level, level)

class ColorDistanceTest {
    @Test
    fun blackToWhiteIsOneHundredAndEqualColoursAreZero() {
        assertEquals(100f, oklabDistance(Color.Black, Color.White), 0.5f)
        assertEquals(0f, oklabDistance(grey(31), grey(31)))
    }

    @Test
    fun theDistanceIsSymmetric() {
        val a = Color(0xFF4DB6AC)
        val b = Color(0xFFF06292)
        assertEquals(oklabDistance(a, b), oklabDistance(b, a), 1e-4f)
    }

    @Test
    fun theCasesTheAuthorMarkedAsBlendingAreMeasuredBelowTheThresholds() {
        assertEquals(8.7f, oklabDistance(grey(226), grey(255)), 0.2f)
        assertEquals(3.3f, oklabDistance(grey(232), grey(243)), 0.2f)
    }
}
