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
    private val many = ThumbRow(36, CARD, Sizes)

    @Test
    fun postsPastOneLineWrapIntoLinesAndScrollOnlyPastThree() {
        val two = ThumbRow(6, CARD, Sizes)
        assertEquals(0f, two.maxScroll)
        assertEquals(two.cell(0, 0f).left, two.cell(4, 0f).left)
        assertEquals(two.cell(0, 0f).bottom + 8f, two.cell(4, 0f).top)

        val full = ThumbRow(13, CARD, Sizes)
        assertEquals(full.cell(0, 0f).left, full.cell(5, 0f).left)
        assertEquals(full.cell(5, 0f).bottom + 8f, full.cell(10, 0f).top)
        assertEquals(CARD - 12f, full.cell(4, full.maxScroll).right)
    }

    @Test
    fun theCookieGoesDownWithTheMouseWithoutJumpingBetweenLines() {
        val row = ThumbRow(6, CARD, Sizes)
        val from = row.cell(0, 0f).center
        val down = (0..64).map { row.along(Offset(from.x, from.y + it), 0f).y }
        assertEquals(0f, down.first())
        assertEquals(1f, down.last())
        assertTrue(down.zipWithNext().all { (was, now) -> now - was in 0f..0.05f }, "$down")
        assertEquals(Offset(1f, 1f), row.along(Offset(row.cell(3, 0f).center.x, row.cell(4, 0f).center.y), 0f))
    }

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
    fun postsThatScrollStandInTheSameCells() {
        val row = ThumbRow(15, CARD, Sizes)
        repeat(15) { assertEquals(Size(72f, 56f), row.cell(it, 0f).size) }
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
        assertNull(many.under(Offset(ARROW_ZONE - 1f, 0f), scroll))
        assertNull(many.under(Offset(CARD - ARROW_ZONE + 1f, 0f), scroll))
        assertEquals(2, many.under(Offset(many.cell(2, scroll).center.x, 0f), scroll))
        assertEquals(0, many.under(Offset(20f, 0f), 0f))
    }

    @Test
    fun theGapBetweenThumbnailsBelongsToTheNearerOne() {
        val row = ThumbRow(3, CARD, Sizes)
        val edge = row.cell(0, 0f).right
        assertEquals(0, row.under(Offset(edge + 3f, 0f), 0f))
        assertEquals(1, row.under(Offset(edge + 5f, 0f), 0f))
        assertNull(row.under(Offset(2f, 0f), 0f))
        assertNull(row.under(Offset(CARD - 2f, 0f), 0f))
    }
}
