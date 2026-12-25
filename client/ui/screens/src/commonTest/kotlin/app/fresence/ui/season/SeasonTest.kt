package app.fresence.ui.season

import kotlinx.datetime.LocalDate
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class SeasonTest {
    @Test
    fun newYearStartsOnTheFirstOfDecember() {
        assertNull(activeSeason(LocalDate(2026, 11, 30)))
        assertEquals(Season.NEW_YEAR, activeSeason(LocalDate(2026, 12, 1)))
        assertEquals(Season.NEW_YEAR, activeSeason(LocalDate(2026, 12, 31)))
    }

    @Test
    fun newYearEndsAfterTheLastOfJanuary() {
        assertEquals(Season.NEW_YEAR, activeSeason(LocalDate(2027, 1, 1)))
        assertEquals(Season.NEW_YEAR, activeSeason(LocalDate(2027, 1, 31)))
        assertNull(activeSeason(LocalDate(2027, 2, 1)))
    }

    @Test
    fun noSeasonInMarch() {
        assertNull(activeSeason(LocalDate(2027, 3, 15)))
    }
}
