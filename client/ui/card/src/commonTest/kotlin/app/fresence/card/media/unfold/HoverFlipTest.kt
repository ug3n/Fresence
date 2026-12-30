package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Offset
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val ROW_TOP = 222f
private val Pill = Offset(172f, ROW_TOP + 14f)

class HoverFlipTest {
    private val row = ThumbRow(4, CARD, Sizes)
    private val hover = HoverFlip(slop = 6f).apply { opened(Pill) }

    private fun move(to: Offset, at: Long, scroll: Float = 0f) =
        hover.moved(to, row.under(Offset(to.x, 0f), scroll).takeIf { to.y in ROW_TOP..ROW_TOP + Sizes.cellHeight }, at)

    @Test
    fun goingDownFromThePillToThePhotoFlipsNothing() {
        for (step in 1..30) {
            val at = step * 100L
            move(Pill + Offset(if (step % 2 == 0) 6f else -6f, step * 8f), at)
            assertNull(hover.due(at + 99L))
        }
    }

    @Test
    fun aThumbnailFlipsAfterFortyMillisecondsOnItOnce() {
        move(Pill + Offset(60f, 0f), 1000L)
        assertNull(hover.due(1039L))
        assertEquals(2, hover.due(1040L))
        assertNull(hover.due(2000L))
    }

    @Test
    fun theDwellStartsAgainOnAnotherThumbnailAndNotWithinOne() {
        move(Pill + Offset(60f, 0f), 1000L)
        move(Pill + Offset(64f, 0f), 1030L)
        assertEquals(2, hover.due(1040L))
        move(Pill + Offset(150f, 0f), 1100L)
        move(Pill + Offset(60f, 0f), 1120L)
        assertNull(hover.due(1140L))
        assertEquals(2, hover.due(1160L))
    }

    @Test
    fun sixDpSidewaysSinceOpeningIsNotEnough() {
        move(Pill + Offset(6f, 0f), 0L)
        assertNull(hover.due(100L))
        move(Pill + Offset(7f, 0f), 200L)
        assertEquals(2, hover.due(240L))
    }

    @Test
    fun aThumbnailMovingUnderAStillMouseFlipsNothing() {
        val rest = Pill + Offset(60f, 0f)
        move(rest, 0L)
        assertEquals(2, hover.due(40L))
        hover.moved(rest, 3, 100L)
        assertNull(hover.due(200L))
    }

    @Test
    fun afterAWheelOrKeyFlipAJiggleFlipsNothingBack() {
        val rest = Pill + Offset(60f, 0f)
        move(rest, 0L)
        hover.forget()
        assertNull(hover.due(100L))
        move(rest + Offset(2f, 1f), 200L)
        assertNull(hover.due(300L))
        move(rest + Offset(8f, 0f), 400L)
        assertEquals(2, hover.due(440L))
    }

    @Test
    fun leavingTheRowBeforeTheDwellEndsFlipsNothing() {
        move(Pill + Offset(60f, 0f), 0L)
        move(Pill + Offset(60f, 100f), 20L)
        assertNull(hover.due(100L))
    }

    @Test
    fun withoutAPointerAtOpeningTheFirstMoveIsTheStart() {
        hover.opened(null)
        move(Pill + Offset(60f, 0f), 0L)
        assertNull(hover.due(100L))
        move(Pill + Offset(70f, 0f), 200L)
        assertEquals(2, hover.due(240L))
    }
}
