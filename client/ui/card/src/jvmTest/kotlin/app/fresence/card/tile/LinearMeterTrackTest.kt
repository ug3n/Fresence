package app.fresence.card.tile

import kotlin.test.Test
import kotlin.test.assertTrue

private const val GAP = 10f
private const val CAP = 5f

class LinearMeterTrackTest {
    @Test
    fun theTrackDoesNotJumpWhenTheBarLeavesOrReachesZero() {
        val heads = (0..200).map { it * 0.1f }
        heads.zipWithNext().forEach { (a, b) ->
            val move = trackStart(b, GAP, CAP) - trackStart(a, GAP, CAP)
            assertTrue(move in 0f..2 * (b - a) + 1e-4f, "track start moved $move px for a fill move of ${b - a} px at $a")
        }
        assertTrue(trackStart(0f, GAP, CAP) == CAP)
        assertTrue(trackStart(50f, GAP, CAP) == 50f + GAP + CAP)
    }
}
