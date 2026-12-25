package app.fresence.card.sky

import app.fresence.card.tile.SunWave
import app.fresence.card.tile.sunSky
import fresence.content.v1.WeatherCondition
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class SunTileTest {
    private val sunrise = Instant.parse("2026-09-28T06:00:00Z")
    private val sunset = Instant.parse("2026-09-28T18:00:00Z")
    private val weather = WeatherNow(place = "", condition = WeatherCondition.WEATHER_CONDITION_CLEAR, tempC = 10.0, sunrise = sunrise, sunset = sunset)

    @Test
    fun waveCrossesTheHorizonAtSunriseAndSunset() {
        val wave = SunWave(hour(6), hour(18))
        assertEquals(wave.horizon, wave.height(hour(6)), EPSILON)
        assertEquals(wave.horizon, wave.height(hour(18)), EPSILON)
    }

    @Test
    fun wavePeaksAtSolarNoonAndBottomsAtMidnightBetweenSunsetAndSunrise() {
        val wave = SunWave(hour(7), hour(17))
        assertEquals(1f, wave.height(hour(12)), EPSILON)
        assertEquals(-1f, wave.height(hour(0)), EPSILON)
    }

    @Test
    fun aShortWinterDayKeepsMostOfTheWaveUnderTheHorizon() {
        val wave = SunWave(hour(9), hour(15))
        assertTrue(wave.horizon > 0f)
        assertTrue(wave.height(hour(8)) < wave.horizon)
        assertTrue(wave.height(hour(10)) > wave.horizon)
    }

    @Test
    fun dayThatWrapsTheViewersMidnightStillCrossesAtItsSunriseAndSunset() {
        val sky = sunSky(weather, Instant.parse("2026-09-28T23:00:00Z"), TimeZone.of("Asia/Singapore"))!!
        assertEquals(hour(14), sky.rise)
        assertEquals(hour(2), sky.set)
        assertEquals(sky.wave.horizon, sky.wave.height(hour(14)), EPSILON)
        assertEquals(sky.wave.horizon, sky.wave.height(hour(2)), EPSILON)
        assertEquals(1f, sky.wave.height(hour(20)), EPSILON)
    }

    @Test
    fun sunStandsAtTheViewersClock() {
        val sky = sunSky(weather, Instant.parse("2026-09-28T12:00:00Z"), TimeZone.of("Asia/Yekaterinburg"))!!
        assertEquals(hour(17), sky.now)
    }

    @Test
    fun noSunWithoutSunriseOrSunset() {
        assertEquals(null, sunSky(weather.copy(sunset = null), sunrise, TimeZone.UTC))
    }

    private fun hour(h: Int): Float = h * 60 / 1440f

    private companion object {
        const val EPSILON = 1e-4f
    }
}
