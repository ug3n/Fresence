package app.fresence.card.tile

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class LifetimeTest {
    private val posted = Instant.parse("2026-10-15T00:00:00Z")

    @Test
    fun aDayLongPostEndsInItsLastThreeHours() {
        assertEquals(3.hours, Lifetime(posted, posted + 24.hours).endingWithin)
    }

    @Test
    fun anHourLongPostEndsInItsLastQuarter() {
        assertEquals(15.minutes, Lifetime(posted, posted + 1.hours).endingWithin)
    }

    @Test
    fun theArcIsWholeAsTheEndNearsAndGoneAtTheEnd() {
        val life = Lifetime(posted, posted + 24.hours)
        assertEquals(1f, life.arcLeft(posted + 21.hours))
        assertEquals(0f, life.arcLeft(posted + 24.hours))
        assertEquals(0f, life.arcLeft(posted + 25.hours))
    }

    @Test
    fun twentyMinutesOfThreeHoursStillFillAThirdOfTheOutline() {
        val life = Lifetime(posted, posted + 24.hours)
        assertEquals(1 / 3f, life.arcLeft(life.expiresAt - 20.minutes), absoluteTolerance = 0.001f)
    }

    @Test
    fun aPostWithoutItsPostingTimeEndsInTheLastThreeHours() {
        assertEquals(3.hours, Lifetime(null, posted + 1.hours).endingWithin)
    }
}
