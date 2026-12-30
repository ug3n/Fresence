package app.fresence.ui.media.capture

import androidx.compose.ui.unit.dp
import kotlin.math.PI
import kotlin.test.Test
import kotlin.test.assertEquals

private val Travel = 109.dp
private val Radius = 51.dp
private const val SPIN = 100f
private val Rolled = (109f / 51f * 180f / PI).toFloat()

class CaptureCookieTest {
    private fun place(flip: Float, discard: Float) = cookiePlace(flip, discard, SPIN, Travel, Radius)

    @Test
    fun anUnpulledCookieStaysInTheCentreAndOnlySpins() {
        assertEquals(CookiePlace(0.dp, SPIN), place(flip = 0f, discard = 0f))
    }

    @Test
    fun aPulledCookieRollsOntoTheTileAsAWheel() {
        val flipped = place(flip = 1f, discard = 0f)
        assertEquals(Travel, flipped.shift)
        assertEquals(SPIN + Rolled, flipped.turn, 0.01f)
        val binned = place(flip = 0f, discard = 1f)
        assertEquals(-Travel, binned.shift)
        assertEquals(SPIN - Rolled, binned.turn, 0.01f)
    }

    @Test
    fun aPullCaughtMidwayBackNeverLeavesTheSideTiles() {
        assertEquals(0.dp, place(flip = 0.5f, discard = 0.5f).shift)
        assertEquals(Travel, place(flip = 1.4f, discard = -0.2f).shift)
    }

    @Test
    fun theSpinUnwindsWithinOneTooth() {
        assertEquals(20f, unwound(420f), 0.01f)
    }
}
