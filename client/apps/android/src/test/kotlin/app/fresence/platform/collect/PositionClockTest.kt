package app.fresence.platform.collect

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val boot = Instant.parse("2026-09-29T08:00:00Z")

private class Clocks {
    var elapsedMs = 0L
    var wallSkew = 0.milliseconds

    fun positionClock() = PositionClock(wallNow = { boot + elapsedMs.milliseconds + wallSkew }, elapsedNow = { elapsedMs })
}

class PositionClockTest {
    @Test
    fun `the same position update keeps its wall time while the clocks drift apart`() {
        val clocks = Clocks()
        val positions = clocks.positionClock()
        clocks.elapsedMs = 60_000
        val first = positions.wallTimeOf(50_000)

        clocks.elapsedMs = 70_000
        clocks.wallSkew = 1.milliseconds

        assertEquals(first, positions.wallTimeOf(50_000))
        assertEquals(boot + 50.seconds, first)
    }

    @Test
    fun `a new position update gets its own wall time`() {
        val clocks = Clocks()
        val positions = clocks.positionClock()
        clocks.elapsedMs = 60_000
        positions.wallTimeOf(50_000)

        clocks.wallSkew = 1.milliseconds

        assertEquals(boot + 55.seconds + 1.milliseconds, positions.wallTimeOf(55_000))
    }
}
