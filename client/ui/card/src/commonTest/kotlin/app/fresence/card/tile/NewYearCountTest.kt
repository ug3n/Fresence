package app.fresence.card.tile

import app.fresence.card.sky.at
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals

class NewYearCountTest {
    private val berlin = TimeZone.of("Europe/Berlin")
    private val moscow = TimeZone.of("Europe/Moscow")

    private fun at(text: String, zone: TimeZone) = LocalDateTime.parse(text).toInstant(zone)

    @Test
    fun daysLeftCountCalendarDays() {
        assertEquals(NewYearCount.Days(23), newYearCount(at("2026-12-09T12:00", berlin), berlin, 2027))
        assertEquals(NewYearCount.Days(22), newYearCount(at("2026-12-10T00:00", berlin), berlin, 2027))
        assertEquals(NewYearCount.Days(2), newYearCount(at("2026-12-30T23:59", berlin), berlin, 2027))
    }

    @Test
    fun hoursOnTheLastDay() {
        assertEquals(NewYearCount.Hours(24), newYearCount(at("2026-12-31T00:00", berlin), berlin, 2027))
        assertEquals(NewYearCount.Hours(9), newYearCount(at("2026-12-31T15:00", berlin), berlin, 2027))
        assertEquals(NewYearCount.Hours(1), newYearCount(at("2026-12-31T23:59", berlin), berlin, 2027))
    }

    @Test
    fun keepsakeFromMidnight() {
        assertEquals(NewYearCount.Keepsake(2027), newYearCount(at("2027-01-01T00:00", berlin), berlin, 2027))
        assertEquals(NewYearCount.Keepsake(2027), newYearCount(at("2028-06-01T00:00", berlin), berlin, 2027))
    }

    @Test
    fun viewerZoneDecides() {
        val instant = at("2027-01-01T00:30", moscow)

        assertEquals(NewYearCount.Keepsake(2027), newYearCount(instant, moscow, 2027))
        assertEquals(NewYearCount.Hours(2), newYearCount(instant, berlin, 2027))
    }

    @Test
    fun aFarYearCountsWithoutOverflow() {
        assertEquals(NewYearCount.Days(26_686), newYearCount(at("2026-12-09T00:00", berlin), berlin, 2100))
    }
}
