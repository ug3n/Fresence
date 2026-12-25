package app.fresence.client.collect

import java.time.LocalDate
import java.time.LocalDateTime
import kotlin.test.Test
import kotlin.test.assertEquals

private val MONDAY = LocalDate.of(2026, 10, 5)
private val TUESDAY = LocalDate.of(2026, 10, 6)
private val THURSDAY = LocalDate.of(2026, 10, 8)

private fun LocalDate.at(hour: Int, minute: Int = 0): LocalDateTime = atTime(hour, minute)

private fun StepDay.assertHoursSumToSteps() = assertEquals(steps, hours.sum())

class StepsTest {
    @Test
    fun `the first reading starts the day at zero`() {
        assertEquals(0, null.next(123_871, TUESDAY.at(9)).steps)
    }

    @Test
    fun `steps grow with the counter during the day`() {
        val day = null.next(1_000, TUESDAY.at(8)).next(1_500, TUESDAY.at(9)).next(4_200, TUESDAY.at(10))

        assertEquals(3_200, day.steps)
    }

    @Test
    fun `a delta since the previous reading goes into the hour of the new reading`() {
        val day = null.next(1_000, TUESDAY.at(8)).next(1_500, TUESDAY.at(9, 5)).next(4_200, TUESDAY.at(11, 30))

        assertEquals(0L, day.hours[8])
        assertEquals(500L, day.hours[9])
        assertEquals(0L, day.hours[10])
        assertEquals(2_700L, day.hours[11])
        day.assertHoursSumToSteps()
    }

    @Test
    fun `a new day starts from the last reading of yesterday`() {
        val monday = null.next(1_000, MONDAY.at(8)).next(9_000, MONDAY.at(23, 50))

        val tuesday = monday.next(9_300, TUESDAY.at(0, 10))

        assertEquals(300, tuesday.steps)
        assertEquals(300L, tuesday.hours[0])
        tuesday.assertHoursSumToSteps()
    }

    @Test
    fun `the same counter on a later day rolls the day over to zero`() {
        val monday = null.next(1_000, MONDAY.at(8)).next(9_000, MONDAY.at(23, 50))

        val tuesday = monday.next(9_000, TUESDAY.at(7))

        assertEquals(0, tuesday.steps)
        assertEquals(List(HOURS_IN_DAY) { 0L }, tuesday.hours)
    }

    @Test
    fun `a reboot mid-day keeps the steps taken before it`() {
        val beforeReboot = null.next(50_000, TUESDAY.at(8)).next(52_000, TUESDAY.at(9))

        val afterReboot = beforeReboot.next(150, TUESDAY.at(10)).next(400, TUESDAY.at(11))

        assertEquals(2_400, afterReboot.steps)
        assertEquals(2_000L, afterReboot.hours[9])
        assertEquals(150L, afterReboot.hours[10])
        assertEquals(250L, afterReboot.hours[11])
        afterReboot.assertHoursSumToSteps()
    }

    @Test
    fun `a reboot soon after the previous one keeps the steps taken before it`() {
        val beforeReboot = null.next(200, TUESDAY.at(8), boot = 7).next(500, TUESDAY.at(9), boot = 7)

        val afterReboot = beforeReboot.next(600, TUESDAY.at(11), boot = 8).next(900, TUESDAY.at(12), boot = 8)

        assertEquals(1_200, afterReboot.steps)
        assertEquals(300L, afterReboot.hours[9])
        assertEquals(600L, afterReboot.hours[11])
        assertEquals(300L, afterReboot.hours[12])
        afterReboot.assertHoursSumToSteps()
    }

    @Test
    fun `a reboot overnight past the last counter counts everything since the boot as today`() {
        val monday = null.next(200, MONDAY.at(22), boot = 7)

        val tuesday = monday.next(700, TUESDAY.at(6), boot = 8)

        assertEquals(700, tuesday.steps)
        tuesday.assertHoursSumToSteps()
    }

    @Test
    fun `a day stored without a boot count detects the reboot once the count is known`() {
        val stored = StepDay(TUESDAY, base = 1_000, last = 3_000)

        val sameBoot = stored.next(3_400, TUESDAY.at(10), boot = 7)
        val afterReboot = sameBoot.next(3_500, TUESDAY.at(12), boot = 8)

        assertEquals(2_400, sameBoot.steps)
        assertEquals(5_900, afterReboot.steps)
        afterReboot.assertHoursSumToSteps()
    }

    @Test
    fun `replaying the last counter keeps the boot count`() {
        val day = null.next(200, TUESDAY.at(8), boot = 7).next(500, TUESDAY.at(9), boot = 7)

        val replayed = day.next(day.last, TUESDAY.at(10))

        assertEquals(300, replayed.steps)
        assertEquals(7, replayed.boot)
    }

    @Test
    fun `a reboot overnight counts everything since the boot as today`() {
        val monday = null.next(50_000, MONDAY.at(22))

        val tuesday = monday.next(700, TUESDAY.at(6))

        assertEquals(700, tuesday.steps)
        assertEquals(700L, tuesday.hours[6])
        tuesday.assertHoursSumToSteps()
    }

    @Test
    fun `a reading after days of silence starts the day at zero`() {
        val monday = null.next(50_000, MONDAY.at(8)).next(50_200, MONDAY.at(9))

        val thursday = monday.next(58_000, THURSDAY.at(12))

        assertEquals(0, thursday.steps)
        thursday.assertHoursSumToSteps()
    }

    @Test
    fun `steps stored by the previous version land in the hour of the first reading after the update`() {
        val stored = StepDay(TUESDAY, base = 1_000, last = 3_000)

        val day = stored.next(3_400, TUESDAY.at(15, 20))

        assertEquals(2_400, day.steps)
        assertEquals(2_400L, day.hours[15])
        assertEquals(0L, day.hours[0])
    }

    @Test
    fun `the reading carries the hours up to and including the current one`() {
        val day = null.next(1_000, TUESDAY.at(8)).next(1_500, TUESDAY.at(17, 10))

        val reading = day.reading(TUESDAY.at(17, 40))

        assertEquals(500, reading.steps)
        assertEquals(18, reading.hours.size)
        assertEquals(500L, reading.hours.last())
    }

    @Test
    fun `a reading stamped before midnight after the day rolled keeps today's steps`() {
        val tuesday = null.next(1_000, MONDAY.at(8)).next(9_000, MONDAY.at(23, 50)).next(9_300, TUESDAY.at(0, 10))

        val late = tuesday.next(9_400, MONDAY.at(23, 59))

        assertEquals(TUESDAY, late.day)
        assertEquals(400, late.steps)
        late.assertHoursSumToSteps()
    }

    @Test
    fun `a clock set back a day keeps counting the current day`() {
        val tuesday = null.next(1_000, TUESDAY.at(8)).next(3_000, TUESDAY.at(9))

        val back = tuesday.next(3_500, MONDAY.at(22)).next(4_000, MONDAY.at(23))
        val forward = back.next(4_200, TUESDAY.at(10))

        assertEquals(3_000, back.steps)
        back.assertHoursSumToSteps()
        assertEquals(TUESDAY, forward.day)
        assertEquals(3_200, forward.steps)
        assertEquals(200L, forward.hours[10])
        forward.assertHoursSumToSteps()
    }

    @Test
    fun `a reboot while the clock is behind keeps the current day's steps`() {
        val tuesday = null.next(50_000, TUESDAY.at(8)).next(52_000, TUESDAY.at(9))

        val back = tuesday.next(300, MONDAY.at(23))

        assertEquals(2_300, back.steps)
        back.assertHoursSumToSteps()
    }
}
