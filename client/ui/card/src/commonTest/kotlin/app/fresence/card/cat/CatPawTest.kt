package app.fresence.card.cat

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private const val STEPS = 1_000

class CatPawTest {
    private val paws = List(STEPS + 1) { paw(PAW_REST, it / STEPS.toFloat()) }

    @Test
    fun aPawThatIsAwayIsWhollyBehindTheEdge() {
        assertTrue(!paws.first().inFront && paws.first().at.y - PAW_TOP > 0f)
    }

    @Test
    fun aPawGoesOverTheEdgeOnlyWhileItIsAboveIt() {
        val over = paws.first { it.inFront }
        assertTrue(over.at.y + PAW_BOTTOM <= 0.1f, "the paw appears over the tile at ${over.at.y}")
    }

    @Test
    fun aPawNeverJumpsOnItsWay() {
        assertTrue(paws.zipWithNext().all { (a, b) -> abs(a.at.y - b.at.y) < 0.1f })
    }
}
