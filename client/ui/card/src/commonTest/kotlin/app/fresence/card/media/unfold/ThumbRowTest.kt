package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val ARROW_ZONE = 36f

class ThumbRowTest {
    private val many = ThumbRow(12, CARD, Sizes)

    @Test
    fun aFewPostsStandFromTheLeftInCellsOfTheirOwnSize() {
        val row = ThumbRow(3, CARD, Sizes)
        assertEquals(0f, row.maxScroll)
        assertEquals(12f, row.cell(0, 0f).left)
        assertEquals(12f + 3 * 72f + 2 * 8f, row.cell(2, 0f).right)
        repeat(3) { assertEquals(Size(72f, 56f), row.cell(it, 0f).size) }
        assertFalse(row.more(0f).back || row.more(0f).ahead)
    }

    @Test
    fun aThumbnailTravelsFromItsFaceInThePillToItsSlot() {
        val row = ThumbRow(3, CARD, Sizes)
        val face = Rect(Offset(150f, 4f), Size(20f, 20f))
        val slot = row.cell(2, 0f)

        assertEquals(face, row.travelling(2, 0f, face, 0f))
        val half = row.travelling(2, 0f, face, 0.5f)
        assertEquals((face.left + slot.left) / 2, half.left)
        assertEquals(2f, half.top)
        assertEquals((face.right + slot.right) / 2, half.right, 0.001f)
        assertEquals(40f, half.bottom)
        assertEquals(slot, row.travelling(2, 0f, face, 1f))
        assertEquals(slot, row.travelling(2, 0f, face = null, p = 0f))
    }

    @Test
    fun fivePostsScrollInTheSameCells() {
        val row = ThumbRow(5, CARD, Sizes)
        repeat(5) { assertEquals(Size(72f, 56f), row.cell(it, 0f).size) }
        assertEquals(8f, row.cell(1, 0f).left - row.cell(0, 0f).right)
        assertEquals(CARD - 12f, row.cell(4, row.maxScroll).right)
    }

    @Test
    fun theCurrentPostStaysInViewWithANeighbourBesideItOnBothWays() {
        var scroll = 0f
        for (at in (0..11) + (10 downTo 0)) {
            scroll = many.keepsInView(at, scroll)
            val ends = many.more(scroll)
            val from = if (ends.back) ARROW_ZONE else 0f
            val to = if (ends.ahead) CARD - ARROW_ZONE else CARD
            for (seen in (at - 1).coerceAtLeast(0)..(at + 1).coerceAtMost(11)) {
                val cell = many.cell(seen, scroll)
                assertTrue(cell.left >= from && cell.right <= to, "post $seen at $scroll with $at current")
            }
        }
        assertEquals(0f, scroll)
    }

    @Test
    fun theRowRestsWhileTheCurrentPostAlreadyHasItsNeighbours() {
        val scroll = many.keepsInView(5, 0f)
        assertEquals(scroll, many.keepsInView(4, scroll))
    }

    @Test
    fun anArrowShiftsThreeCellsAndStopsAtTheEnds() {
        val once = many.shifted(1, 0f)
        val twice = many.shifted(1, once)
        assertEquals(many.cell(0, 0f).left + 3 * 80f, many.cell(3, 0f).left)
        assertEquals(many.cell(3, once).left, many.cell(6, twice).left)
        assertEquals(once, many.shifted(-1, twice))
        assertEquals(many.maxScroll, many.shifted(1, many.shifted(1, twice)))
        assertEquals(0f, many.shifted(-1, once))
        assertEquals(many.cell(3, once).left, many.cell(5, many.shifted(-1, many.maxScroll)).left)
    }

    @Test
    fun anArrowStandsOnlyAtAnEndThatHasMore() {
        assertFalse(many.more(0f).back)
        assertTrue(many.more(0f).ahead)
        assertTrue(many.more(100f).back)
        assertFalse(many.more(many.maxScroll).ahead)
    }

    @Test
    fun thePointerUnderAnArrowIsOverNoThumbnail() {
        val scroll = 100f
        assertNull(many.under(ARROW_ZONE - 1f, scroll))
        assertNull(many.under(CARD - ARROW_ZONE + 1f, scroll))
        assertEquals(2, many.under(many.cell(2, scroll).center.x, scroll))
        assertEquals(0, many.under(20f, 0f))
    }

    @Test
    fun theGapBetweenThumbnailsBelongsToTheNearerOne() {
        val row = ThumbRow(3, CARD, Sizes)
        val edge = row.cell(0, 0f).right
        assertEquals(0, row.under(edge + 3f, 0f))
        assertEquals(1, row.under(edge + 5f, 0f))
        assertNull(row.under(2f, 0f))
        assertNull(row.under(CARD - 2f, 0f))
    }
}
