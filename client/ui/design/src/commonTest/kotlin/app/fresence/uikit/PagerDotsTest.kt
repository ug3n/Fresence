package app.fresence.uikit

import androidx.compose.ui.unit.Density
import kotlin.test.Test
import kotlin.test.assertEquals

class PagerDotsTest {
    private val density = Density(1f)

    @Test
    fun aTenPageSeriesKeepsItsWindowInsideTheEnds() {
        assertEquals(0f, pagerDotsFirst(10, 5, 0f))
        assertEquals(0f, pagerDotsFirst(10, 5, 2f))
        assertEquals(3f, pagerDotsFirst(10, 5, 5f))
        assertEquals(5f, pagerDotsFirst(10, 5, 9f))
    }

    @Test
    fun tappingTheVisibleDotsAfterTheLastPageSelectsThosePages() = with(density) {
        assertEquals(listOf(5, 6, 7, 8, 9), listOf(4f, 18f, 32f, 46f, 68f).map { pagerDotAt(10, 5, 9f, it) })
    }

    @Test
    fun theWideActiveDotAndItsNeighboursRemainSeparateTapTargets() = with(density) {
        assertEquals(listOf(3, 4, 5, 6, 7), listOf(4f, 18f, 40f, 62f, 76f).map { pagerDotAt(10, 5, 5f, it) })
        assertEquals(3, pagerDotAt(10, 5, 5f, -50f))
        assertEquals(7, pagerDotAt(10, 5, 5f, 150f))
    }
}
