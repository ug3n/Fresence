package app.fresence.client.collect

import kotlinx.coroutines.test.runTest
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private val midnight = Instant.parse("2026-10-15T00:00:00Z")

private fun today(time: String) = Instant.parse("2026-10-15T$time:00Z")

private fun yesterday(time: String) = Instant.parse("2026-10-14T$time:00Z")

private fun stage(from: Instant, to: Instant, asleep: Boolean = true) = SleepStage(from, to, asleep)

class HealthTest {
    @Test
    fun `a session that ended today counts whole when it has no stages`() {
        val night = SleepSession(yesterday("23:00"), today("06:30"))

        assertEquals(450, sleepMinutes(listOf(night), midnight))
    }

    @Test
    fun `a session that ended before today is not last night`() {
        val earlier = SleepSession(yesterday("00:30"), yesterday("08:00"))

        assertNull(sleepMinutes(listOf(earlier), midnight))
    }

    @Test
    fun `no sessions means no value`() {
        assertNull(sleepMinutes(emptyList(), midnight))
    }

    @Test
    fun `night and nap that both ended today add up`() {
        val night = SleepSession(yesterday("23:00"), today("07:00"))
        val nap = SleepSession(today("14:00"), today("14:40"))

        assertEquals(480 + 40, sleepMinutes(listOf(night, nap), midnight))
    }

    @Test
    fun `a night that ended yesterday is left out next to a nap today`() {
        val night = SleepSession(yesterday("00:00"), yesterday("08:00"))
        val nap = SleepSession(today("14:00"), today("14:40"))

        assertEquals(40, sleepMinutes(listOf(night, nap), midnight))
    }

    @Test
    fun `awake stages do not count as sleep`() {
        val stages = listOf(
            stage(yesterday("23:00"), today("02:00")),
            stage(today("02:00"), today("02:20"), asleep = false),
            stage(today("02:20"), today("06:00")),
        )
        val night = SleepSession(yesterday("23:00"), today("06:00"), stages)

        assertEquals(180 + 220, sleepMinutes(listOf(night), midnight))
    }

    @Test
    fun `a session whose stages are all awake yields zero minutes`() {
        val awake = stage(yesterday("23:00"), today("01:00"), asleep = false)
        val night = SleepSession(yesterday("23:00"), today("01:00"), listOf(awake))

        assertEquals(0, sleepMinutes(listOf(night), midnight))
    }

    @Test
    fun `past nights go oldest first and a night with no record is zero`() {
        val midnights = (0..PAST_NIGHTS).map { midnight.minus(Duration.ofDays(it.toLong())) }
        val last = SleepSession(yesterday("23:00"), today("06:30"))
        val before = SleepSession(Instant.parse("2026-10-13T23:30:00Z"), yesterday("07:30"))
        val older = SleepSession(Instant.parse("2026-10-11T22:00:00Z"), Instant.parse("2026-10-12T05:00:00Z"))

        val reading = sleepReading(listOf(older, before, last), midnights)

        assertEquals(450, reading?.minutes)
        assertEquals(List(PAST_NIGHTS - 3) { 0 } + listOf(420, 0, 480), reading?.past)
    }

    @Test
    fun `a past night keeps its own midnight after a daylight saving shift`() {
        val santiago = ZoneId.of("America/Santiago")
        val midnights = midnightsBack(LocalDate.of(2026, 9, 6), santiago)
        val acrossMidnight = SleepSession(Instant.parse("2026-09-05T03:30:00Z"), Instant.parse("2026-09-05T04:30:00Z"))
        val last = SleepSession(Instant.parse("2026-09-06T03:00:00Z"), Instant.parse("2026-09-06T10:00:00Z"))

        assertEquals(listOf(0, 60), sleepReading(listOf(acrossMidnight, last), midnights)?.past?.takeLast(2))
    }

    @Test
    fun `past nights alone are no reading`() {
        val midnights = (0..PAST_NIGHTS).map { midnight.minus(Duration.ofDays(it.toLong())) }

        assertNull(sleepReading(listOf(SleepSession(yesterday("00:30"), yesterday("08:00"))), midnights))
    }

    @Test
    fun `health steps keep the hourly split up to the current hour`() {
        val reading = healthSteps(total = 900, hourly = mapOf(7 to 300L, 9 to 600L), hour = 10)

        assertEquals(
            StepsReading(
                900,
                List(11) { hour ->
                    if (hour == 7) {
                        300L
                    } else if (hour == 9) {
                        600L
                    } else {
                        0L
                    }
                },
            ),
            reading,
        )
    }

    @Test
    fun `health steps are absent without data today`() {
        assertNull(healthSteps(total = null, hourly = emptyMap(), hour = 10))
        assertNull(healthSteps(total = 0, hourly = emptyMap(), hour = 10))
    }

    @Test
    fun `health steps win over the sensor and the sensor is not read`() = runTest {
        val health = StepsReading(900, listOf(900))

        assertEquals(health, preferredSteps(health, healthCounts = false) { error("sensor must not be read") })
    }

    @Test
    fun `the sensor answers when health has no steps`() = runTest {
        val sensor = StepsReading(120, listOf(120))

        assertEquals(sensor, preferredSteps(null, healthCounts = false) { sensor })
    }

    @Test
    fun `the sensor stays off when health connect counts steps itself`() = runTest {
        assertNull(preferredSteps(null, healthCounts = true) { error("sensor must not be read") })
    }
}
