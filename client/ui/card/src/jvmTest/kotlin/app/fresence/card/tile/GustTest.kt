package app.fresence.card.tile

import app.fresence.card.sky.GustSurges
import app.fresence.card.sky.MAX_SURGE_TILT_DEG
import app.fresence.card.sky.SKY_LOOP_MS
import app.fresence.card.sky.SkyScene
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.gustTilt
import fresence.content.v1.WeatherCondition
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class GustTest {
    private val loop = SKY_LOOP_MS

    private fun gusts(wind: Float = 45f, gust: Float = 80f) = assertNotNull(GustSurges.of(wind, gust))

    private fun sceneOf(wind: Double?, gust: Double?) = SkyScene(
        WeatherNow(place = "", tempC = 10.0, condition = WeatherCondition.WEATHER_CONDITION_RAIN, precipMm = 4.0, windKmh = wind, gustKmh = gust),
        Instant.fromEpochSeconds(1_700_000_000),
    )

    @Test
    fun noSurgeWithoutAQualifyingGust() {
        assertNull(sceneOf(wind = 45.0, gust = null).gusts, "no gust value")
        assertNull(sceneOf(wind = 45.0, gust = 49.0).gusts, "gust under 50 km/h")
        assertNull(sceneOf(wind = 40.0, gust = 59.0).gusts, "gust factor 1.475")
        assertNull(sceneOf(wind = 15.0, gust = 60.0).gusts, "near calm wind")
        assertNull(sceneOf(wind = null, gust = 80.0).gusts, "no wind value")
        assertNotNull(sceneOf(wind = 45.0, gust = 80.0).gusts)
        assertNotNull(sceneOf(wind = 33.0, gust = 50.0).gusts, "factor 1.5 and 50 km/h are in")
        assertNotNull(sceneOf(wind = 30.0, gust = 60.0).gusts)
    }

    @Test
    fun surgeNeverPassesTheGustRatioOrTheTiltCap() {
        val surges = gusts(wind = 45f, gust = 80f)
        var peak = 0f
        for (t in 0L until 2 * loop step 13) {
            val pulse = surges.pulse(t)
            assertTrue(pulse in 0f..1f, "pulse $pulse at $t")
            assertTrue(surges.factor(t) in 1f..80f / 45f + 1e-4f, "factor ${surges.factor(t)} at $t")
            assertTrue(abs(gustTilt(24f, surges.factor(t))) <= MAX_SURGE_TILT_DEG)
            peak = maxOf(peak, pulse)
        }
        assertTrue(peak > 0.6f, "the strongest surge reaches $peak")
        assertEquals(2f, gusts(wind = 20f, gust = 90f).ratio, "a huge factor is capped")
        assertEquals(-MAX_SURGE_TILT_DEG, gustTilt(-24f, 2f))
    }

    @Test
    fun surgesStartFourToEightSecondsApart() {
        val surges = gusts()
        val starts = List(4) { surges.startMs(it) }
        val gaps = starts.zipWithNext { a, b -> b - a } + (starts.first() + loop - starts.last())
        assertTrue(gaps.all { it in 4000f..8000f }, "$gaps")
        assertEquals(loop.toFloat(), gaps.sum(), 1f)
        assertEquals(starts, List(4) { gusts(wind = 30f, gust = 90f).startMs(it) }, "starts do not depend on the hour")
        assertTrue(List(4) { surges.strength(it) }.all { it in 0.6f..1f })
    }

    @Test
    fun surgeIsAlmostCalmAtTheStartOfTheLoopAndRepeatsEveryLoop() {
        val surges = gusts()
        assertEquals(0f, surges.pulse(0))
        assertEquals(0f, surges.pulse(loop - 1))
        for (t in 0L until loop step 97) assertEquals(surges.pulse(t), surges.pulse(t + loop), "t $t")
    }

    @Test
    fun surgeRisesAndFallsWithoutAJump() {
        val surges = gusts()
        for (t in 0L until 2 * loop) {
            assertTrue(abs(surges.pulse(t + 1) - surges.pulse(t)) < 0.0035f, "jump at $t")
        }
        val first = surges.startMs(0).toLong()
        val risen = surges.pulse(first + 700)
        assertTrue(risen > surges.pulse(first + 350) && risen > surges.pulse(first + 1400))
    }

    @Test
    fun driftTimeKeepsTheLoopClosedAndNeverRunsBackwards() {
        val surges = gusts()
        assertEquals(0L, surges.warp(0))
        for (t in 0L until 3 * loop step 11) {
            assertTrue(abs(surges.warp(t + loop) - surges.warp(t) - loop) <= 1, "t $t")
            assertTrue(surges.warp(t + 11) > surges.warp(t), "runs backwards at $t")
        }
        assertEquals(loop, surges.warp(loop))
    }

    @Test
    fun cloudsAndLeavesRunFasterDuringASurgeAndSlowerBetween() {
        val surges = gusts()
        val peakAt = (surges.startMs(0) + 700).toLong()
        assertTrue(surges.warp(peakAt + 100) - surges.warp(peakAt) > 100 * 1.2, "faster at the peak")
        val lull = (3 * loop / 4 + 4500)
        assertTrue(surges.warp(lull + 100) - surges.warp(lull) in 80L..99L, "slower in a lull")
    }

    @Test
    fun theSameHourDrawsTheSameSurges() {
        val a = sceneOf(wind = 45.0, gust = 80.0).gusts!!
        val b = sceneOf(wind = 45.0, gust = 80.0).gusts!!
        for (t in 0L until loop step 101) {
            assertEquals(a.pulse(t), b.pulse(t))
            assertEquals(a.warp(t), b.warp(t))
        }
    }
}
