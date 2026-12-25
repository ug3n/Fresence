package app.fresence.card.sky

import app.fresence.card.tile.SkyChange
import app.fresence.card.tile.skyChange
import fresence.content.v1.WeatherCondition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_CLEAR as CLEAR
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_CLOUDS as CLOUDS
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_FOG as FOG
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_PARTLY as PARTLY
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_RAIN as RAIN
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_SHOWERS as SHOWERS
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_SNOW as SNOW
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_UNSPECIFIED as UNSPECIFIED

class SkyTileTest {
    private val now = Instant.parse("2026-09-30T14:20:00Z")
    private val hour = Instant.parse("2026-09-30T14:00:00Z")

    private fun weather(now: WeatherCondition, vararg next: Pair<WeatherCondition, Double>, tempC: Double = 12.0) = WeatherNow(
        place = "",
        tempC = tempC,
        condition = now,
        hours = next.mapIndexed { i, (condition, temp) -> ForecastHour(at = hour + (i + 1).hours, condition = condition, tempC = temp) },
    )

    @Test
    fun rainNowEndsAtTheFirstDryHour() {
        val sky = weather(RAIN, SHOWERS to 12.0, CLOUDS to 13.0, CLEAR to 13.0)
        assertEquals(SkyChange(RAIN, hour + 2.hours, ends = true), skyChange(sky, now))
    }

    @Test
    fun dryNowNamesTheComingPrecipitation() {
        val sky = weather(CLEAR, PARTLY to 17.0, CLOUDS to 16.0, SNOW to 1.0)
        assertEquals(SkyChange(SNOW, hour + 3.hours, ends = false), skyChange(sky, now))
    }

    @Test
    fun cloudsComingOverASunnySkyAreNoChange() {
        assertEquals(null, skyChange(weather(CLEAR, CLOUDS to 12.0, FOG to 11.0), now))
    }

    @Test
    fun changesPastTwelveHoursAreNotAnnounced() {
        val dry = Array(12) { CLEAR to 10.0 }
        assertEquals(null, skyChange(weather(CLEAR, *dry, RAIN to 9.0), now))
    }

    @Test
    fun hoursAlreadyPassedAndUnknownConditionsAreSkipped() {
        val sky = weather(CLEAR, UNSPECIFIED to 12.0, RAIN to 11.0)
        assertEquals(SkyChange(RAIN, hour + 2.hours, ends = false), skyChange(sky, hour + 1.hours + 30.minutes))
        assertEquals(null, skyChange(sky, hour + 2.hours))
    }
}
