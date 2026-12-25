package app.fresence.widget

import androidx.compose.ui.unit.dp
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val StripSlotWidth = 46.dp

class WidgetStripTest {
    @Test
    fun everyoneFitsWithoutMoreCircle() {
        val plan = stripPlan(width = 160.dp, total = 3)
        assertEquals(3, plan.shown)
        assertEquals(0, plan.hidden)
    }

    @Test
    fun moreCircleTakesTheLastSlotAndCountsTheRest() {
        val plan = stripPlan(width = 140.dp, total = 5)
        assertEquals(2, plan.shown)
        assertEquals(3, plan.hidden)
    }

    @Test
    fun twoCellWidgetShrinksSlotsToKeepThree() {
        val plan = stripPlan(width = 116.dp, total = 4)
        assertEquals(2, plan.shown)
        assertEquals(2, plan.hidden)
        assertEquals(116.dp / 3 - 2.dp, stripAvatar(height = 60.dp, slot = 116.dp / 3))
    }

    @Test
    fun wideWidgetKeepsFullSizeSlots() {
        val plan = stripPlan(width = 268.dp, total = 9)
        assertEquals(4, plan.shown)
        assertEquals(5, plan.hidden)
    }

    @Test
    fun narrowestWidthStillShowsMoreCircle() {
        val plan = stripPlan(width = 20.dp, total = 4)
        assertEquals(0, plan.shown)
        assertEquals(4, plan.hidden)
    }

    @Test
    fun oneRowIsStripAndTwoRowsIsList() {
        assertFalse(isListHeight(84.dp))
        assertTrue(isListHeight(160.dp))
    }

    @Test
    fun stripAvatarShrinksSoTheNameStillFitsUnderIt() {
        assertEquals(34.dp, stripAvatar(52.dp, StripSlotWidth))
        assertEquals(44.dp, stripAvatar(90.dp, StripSlotWidth))
        assertEquals(28.dp, stripAvatar(20.dp, StripSlotWidth))
    }

    @Test
    fun listShowsAsManyRowsAsFitAndNoFooterOnOverflow() {
        val plan = listPlan(height = 136.dp, listed = 5, offline = 2)
        assertEquals(3, plan.rows)
        assertFalse(plan.footer)
    }

    @Test
    fun footerAppearsOnlyWhenThereIsRoomLeft() {
        assertTrue(listPlan(height = 150.dp, listed = 3, offline = 1).footer)
        assertFalse(listPlan(height = 136.dp, listed = 3, offline = 1).footer)
        assertFalse(listPlan(height = 200.dp, listed = 3, offline = 0).footer)
    }
}
