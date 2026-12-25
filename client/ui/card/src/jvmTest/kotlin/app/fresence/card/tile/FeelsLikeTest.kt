package app.fresence.card.tile

import app.fresence.card.sky.SkyScene
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.at
import app.fresence.card.sky.frostLevel
import app.fresence.card.sky.heatLevel
import app.fresence.model.toWire
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherDay
import fresence.content.v1.WeatherHour
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

class FeelsLikeTest {
    private val now = Instant.fromEpochSeconds(1_700_000_000)

    private fun clear(tempC: Double, feelsC: Double? = null, condition: WeatherCondition = WeatherCondition.WEATHER_CONDITION_CLEAR) =
        WeatherNow(place = "", tempC = tempC, feelsC = feelsC, condition = condition, sunrise = now - 5.hours, sunset = now + 7.hours)

    private fun sceneOf(weather: WeatherNow) = SkyScene(weather, now)

    @Test
    fun heatStartsAtThirtyTwoFeelsLike() {
        assertEquals(0f, heatLevel(clear(29.0, 31.9)))
        assertTrue(heatLevel(clear(29.0, 32.0)) > 0f)
        assertTrue(sceneOf(clear(29.0, 35.0)).showsHaze, "29 C that feels like 35 shimmers")
        assertFalse(sceneOf(clear(34.0, 30.0)).showsHaze, "34 C that feels like 30 does not")
    }

    @Test
    fun heatIsStrongFromThirtyEight() {
        val levels = listOf(32.0, 34.0, 36.0, 38.0).map { heatLevel(clear(20.0, it)) }
        assertTrue(levels.zipWithNext().all { (a, b) -> b > a }, "$levels")
        assertEquals(1f, heatLevel(clear(20.0, 38.0)), 1e-4f)
        assertEquals(1f, heatLevel(clear(20.0, 45.0)), 1e-4f)
    }

    @Test
    fun frostStartsAtMinusTenFeelsLike() {
        assertEquals(0f, frostLevel(clear(-4.0, -9.9)))
        assertTrue(frostLevel(clear(-4.0, -10.0)) > 0f)
        assertTrue(sceneOf(clear(-4.0, -12.0)).showsFrost, "-4 C that feels like -12 is frosty")
        assertFalse(sceneOf(clear(-14.0, -8.0)).showsFrost, "-14 C that feels like -8 is not")
    }

    @Test
    fun rimeGrowsWithDepthToMinusTwentyFive() {
        val levels = listOf(-10.0, -15.0, -20.0, -25.0).map { frostLevel(clear(0.0, it)) }
        assertTrue(levels.zipWithNext().all { (a, b) -> b > a }, "$levels")
        assertEquals(1f, frostLevel(clear(0.0, -25.0)), 1e-4f)
        assertEquals(1f, frostLevel(clear(0.0, -40.0)), 1e-4f)
    }

    @Test
    fun withoutFeelsLikeTheTemperatureDrivesTheSky() {
        assertTrue(sceneOf(clear(33.0)).showsHaze)
        assertFalse(sceneOf(clear(31.0)).showsHaze)
        assertTrue(sceneOf(clear(-12.0)).showsFrost)
        assertFalse(sceneOf(clear(-9.0)).showsFrost)
        assertEquals(heatLevel(clear(36.0)), heatLevel(clear(10.0, 36.0)))
        assertEquals(frostLevel(clear(-18.0)), frostLevel(clear(5.0, -18.0)))
    }

    @Test
    fun heatNeedsAClearDay() {
        assertFalse(sceneOf(clear(30.0, 40.0, WeatherCondition.WEATHER_CONDITION_RAIN)).showsHaze)
        assertEquals(0f, sceneOf(clear(30.0, 20.0)).hazeLevel)
    }

    @Test
    fun feelsLikeZeroOnTheWireMeansAbsent() {
        fun readFeels(feels: Int, temp: Float): Double? {
            val hour = WeatherHour(at = now.toWire(), temp_c = temp, condition = WeatherCondition.WEATHER_CONDITION_CLEAR, feels_c = feels)
            val day = WeatherDay(sunrise = (now - 5.hours).toWire(), sunset = (now + 7.hours).toWire())
            return Weather(place = "", hours = listOf(hour), days = listOf(day)).at(now)?.feelsC
        }
        assertNull(readFeels(0, 34f))
        assertEquals(-12.0, readFeels(-12, -4f))
        assertEquals(35.0, readFeels(35, 29f))
    }
}
