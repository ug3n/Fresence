package app.fresence.ui.energy

import app.fresence.ui.platform.perDay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

class EnergyUsageTest {
    @Test
    fun trafficIsAveragedPerDaySinceBoot() {
        assertEquals(24_000, perDay(18_000, 18.hours))
        assertEquals(1_000, perDay(3_000, 3.days))
    }

    @Test
    fun trafficRightAfterBootIsZeroInsteadOfDividingByZero() {
        assertEquals(0, perDay(5_000, Duration.ZERO))
    }
}
