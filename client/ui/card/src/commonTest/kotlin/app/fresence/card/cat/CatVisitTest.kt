package app.fresence.card.cat

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertTrue

private const val SMILING = 2_000
private const val BETWEEN_TAPS = 600
private const val RAISED = -24f
private const val DOWN = 4f
private const val SEEN_MS = 120

private object OneSeat : CatPlace {
    override fun isFree(seat: Int) = false

    override fun aim(seat: Int, at: Offset) = null
}

class CatVisitTest {
    @Test
    fun thePawIsSeenRaisedBeforeItSwats() {
        val visit = CatVisit(TapsScene, OneSeat)
        visit.advance(SMILING)
        repeat(3) {
            visit.tapped(null)
            if (it < 2) visit.advance(BETWEEN_TAPS)
        }
        val path = List(BETWEEN_TAPS) {
            visit.advance(1)
            visit.shot.pose.paw.y
        }
        val strike = path.indexOfLast { it < RAISED }
        assertTrue(path.count { it < RAISED } >= SEEN_MS, "raised for ${path.count { it < RAISED }} ms")
        assertTrue(path.drop(strike).any { it > DOWN }, "the raised paw never came down")
    }
}
