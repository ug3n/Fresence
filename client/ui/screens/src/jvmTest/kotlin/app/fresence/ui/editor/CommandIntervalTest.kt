package app.fresence.ui.editor

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class CommandIntervalTest {
    @Test
    fun thirtySecondsShowAsThirtySeconds() {
        assertEquals(30, intervalAmount(30))
        assertEquals(1, intervalUnit(30))
    }

    @Test
    fun wholeMinutesShowInMinutes() {
        assertEquals(2, intervalAmount(120))
        assertEquals(60, intervalUnit(120))
    }

    @Test
    fun wholeHoursShowInHours() {
        assertEquals(1, intervalAmount(3600))
        assertEquals(3600, intervalUnit(3600))
    }

    @Test
    fun ninetySecondsStayInSeconds() {
        assertEquals(90, intervalAmount(90))
        assertEquals(1, intervalUnit(90))
    }

    @Test
    fun typingAnAmountKeepsTheUnit() {
        assertEquals(300, intervalAfterTyping(120, "5"))
        assertEquals(45, intervalAfterTyping(30, "45"))
    }

    @Test
    fun anEmptyOrZeroAmountChangesNothing() {
        assertNull(intervalAfterTyping(30, ""))
        assertNull(intervalAfterTyping(30, "0"))
    }

    @Test
    fun switchingTheUnitKeepsTheAmount() {
        assertEquals(120, intervalAfterUnit(2, 60))
        assertEquals(30 * 3600, intervalAfterUnit(30, 3600))
        assertEquals(5, intervalAfterUnit(300, 1))
    }
}
