package app.fresence.card.sky

import app.fresence.card.tile.MoonLayout
import app.fresence.card.tile.moonLayout
import app.fresence.card.tile.night
import app.fresence.card.tile.symbol
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_CLEAR as CLEAR
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_CLOUDS as CLOUDS
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_PARTLY as PARTLY
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_RAIN as RAIN
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_SHOWERS as SHOWERS
import fresence.content.v1.WeatherCondition.WEATHER_CONDITION_SNOW as SNOW

class WeatherSkyTest {
    private val sunrise = Instant.parse("2026-09-28T01:00:00Z")
    private val sunset = Instant.parse("2026-09-28T13:00:00Z")
    private val weather = WeatherNow(place = "", tempC = 10.0, condition = CLEAR, sunrise = sunrise, sunset = sunset)

    @Test
    fun dayAndNightComeFromTheViewersNow() {
        assertTrue(skyClock(weather, sunrise + 6.hours).isDay)
        assertFalse(skyClock(weather, sunset + 1.hours).isDay)
        assertFalse(skyClock(weather, sunrise - 1.hours).isDay)
        assertTrue(skyClock(weather, sunrise + 1.days + 1.hours).isDay, "a day-old reading keeps the daily rhythm")
    }

    @Test
    fun sunPositionIsTheShareOfDaylightPassed() {
        assertEquals(0.5f, skyClock(weather, sunrise + 6.hours).dayProgress)
    }

    @Test
    fun aDayLongerThanEighteenHoursStaysDayUntilSunset() {
        val whiteNightSunrise = Instant.parse("2026-06-21T00:35:00Z")
        val whiteNight = WeatherNow(
            place = "",
            tempC = 18.0,
            condition = CLEAR,
            sunrise = whiteNightSunrise,
            sunset = whiteNightSunrise + 18.hours + 50.minutes,
        )
        val lateEvening = whiteNightSunrise + 18.hours + 30.minutes
        val clock = skyClock(whiteNight, lateEvening)
        assertTrue(clock.isDay)
        assertTrue(abs(clock.dayProgress - 0.982f) < 0.001f, "progress ${clock.dayProgress}")
        assertEquals(whiteNight.sunset, daylight(whiteNight, lateEvening)?.next)
        assertFalse(skyClock(whiteNight, whiteNight.sunset!! + 1.hours).isDay)
    }

    @Test
    fun aPolarDayHasNoNight() {
        val midnight = Instant.parse("2026-06-21T00:00:00Z")
        val polar = WeatherNow(place = "", tempC = 5.0, condition = CLEAR, sunrise = midnight, sunset = midnight + 1.days)
        for (hour in 0..<24) assertTrue(skyClock(polar, midnight + hour.hours).isDay, "night at $hour h")
        assertEquals(0.75f, skyClock(polar, midnight + 18.hours).dayProgress)
    }

    @Test
    fun nightProgressRunsFromSunsetToSunrise() {
        assertEquals(0.5f, skyClock(weather, sunset + 6.hours).nightProgress)
        assertEquals(0f, skyClock(weather, sunrise + 6.hours).nightProgress)
    }

    @Test
    fun daylightIsTheShareOfDayPassedAndCountsDownToSunset() {
        assertEquals(Daylight(isDay = true, progress = 0.25f, next = sunset), daylight(weather, sunrise + 3.hours))
    }

    @Test
    fun atNightTheSunWaitsForTheNextSunrise() {
        assertEquals(Daylight(isDay = false, progress = 0f, next = sunrise + 1.days), daylight(weather, sunset + 2.hours))
        assertEquals(Daylight(isDay = false, progress = 0f, next = sunrise), daylight(weather, sunrise - 1.hours))
    }

    @Test
    fun aDayOldReadingStillPointsAtTodaysSunset() {
        assertEquals(sunset + 1.days, daylight(weather, sunrise + 1.days + 6.hours)?.next)
    }

    @Test
    fun daylightIsUnknownWithoutSunTimes() {
        assertEquals(null, daylight(WeatherNow(place = "", tempC = 0.0, condition = SNOW), sunrise))
        assertEquals(null, daylight(weather.copy(sunset = sunrise), sunrise))
    }

    @Test
    fun missingSunTimesFallBackToMidday() {
        assertTrue(skyClock(WeatherNow(place = "", tempC = 0.0, condition = SNOW), sunset + 5.hours).isDay)
    }

    @Test
    fun skyRedrawsAtMostFifteenTimesASecond() {
        assertTrue(SkyFrame * 15 > 999.milliseconds, "redraw period $SkyFrame is faster than 15fps")
    }

    @Test
    fun moonPhaseFollowsTheDate() {
        val newMoon = moonPhase(Instant.parse("2026-09-11T03:27:00Z"))
        val fullMoon = moonPhase(Instant.parse("2026-09-26T16:49:00Z"))
        assertTrue(newMoon.illumination < 0.02f, "new moon lit ${newMoon.illumination}")
        assertTrue(abs(fullMoon.illumination - 1f) < 0.02f, "full moon lit ${fullMoon.illumination}")
        assertTrue(moonPhase(Instant.parse("2026-09-18T00:00:00Z")).waxing)
        assertFalse(moonPhase(Instant.parse("2026-10-02T00:00:00Z")).waxing)
    }

    private val newMoon = Instant.parse("2026-09-11T03:27:00Z")
    private val fullMoon = Instant.parse("2026-09-26T16:49:00Z")

    @Test
    fun moonPhaseNameHasEightStepsAroundTheCycle() {
        assertEquals(MoonPhaseName.NEW, moonPhaseName(moonAge(newMoon)))
        assertEquals(MoonPhaseName.WAXING_CRESCENT, moonPhaseName(moonAge(newMoon + 3.days + 16.hours)))
        assertEquals(MoonPhaseName.FIRST_QUARTER, moonPhaseName(moonAge(newMoon + 7.days + 9.hours)))
        assertEquals(MoonPhaseName.WAXING_GIBBOUS, moonPhaseName(moonAge(newMoon + 11.days)))
        assertEquals(MoonPhaseName.FULL, moonPhaseName(moonAge(fullMoon)))
        assertEquals(MoonPhaseName.WANING_GIBBOUS, moonPhaseName(moonAge(fullMoon + 3.days + 16.hours)))
        assertEquals(MoonPhaseName.LAST_QUARTER, moonPhaseName(moonAge(fullMoon + 7.days + 9.hours)))
        assertEquals(MoonPhaseName.WANING_CRESCENT, moonPhaseName(moonAge(fullMoon + 11.days)))
    }

    @Test
    fun moonCountsDownToFullWhileWaxingAndToNewWhileWaning() {
        val waxing = moonNext(moonAge(fullMoon - 4.days))
        assertTrue(waxing.toFull)
        assertTrue(waxing.days in 3..5, "days to full ${waxing.days}")
        val waning = moonNext(moonAge(fullMoon + 4.days))
        assertFalse(waning.toFull)
        assertTrue(waning.days in 10..12, "days to new ${waning.days}")
    }

    @Test
    fun moonCountdownNeverShowsZeroBeforeThePhase() {
        assertEquals(1, moonNext(moonAge(fullMoon - 3.hours)).days)
    }

    @Test
    fun theMoonHasItsOwnLayoutAtEveryOfferedSize() {
        assertEquals(MoonLayout.CELL, moonLayout(1, 1))
        assertEquals(MoonLayout.WIDE, moonLayout(2, 1))
        assertEquals(MoonLayout.SQUARE, moonLayout(2, 2))
        assertEquals(MoonLayout.TALL, moonLayout(1, 2))
        assertEquals(MoonLayout.ROW, moonLayout(4, 1))
    }

    @Test
    fun daylightCountsToTheNextSunEvent() {
        val day = daylight(weather, sunrise + 10.hours + 38.minutes)!!
        assertTrue(day.isDay)
        assertEquals(sunset, day.next)
        val night = daylight(weather, sunset + 1.hours)!!
        assertFalse(night.isDay)
        assertEquals(sunrise + 1.days, night.next)
    }

    @Test
    fun windComesFromTheNearestCompassPoint() {
        assertEquals(0, windDirectionIndex(0.0))
        assertEquals(0, windDirectionIndex(359.0))
        assertEquals(6, windDirectionIndex(270.0))
        assertEquals(1, windDirectionIndex(50.0))
        assertEquals(4, windDirectionIndex(-180.0))
    }

    @Test
    fun conditionSymbolFollowsTheTimeOfDay() {
        assertEquals("wb_sunny", CLEAR.symbol(isDay = true))
        assertEquals("bedtime", CLEAR.symbol(isDay = false))
        assertEquals("partly_cloudy_night", PARTLY.symbol(isDay = false))
        assertEquals("rainy", RAIN.symbol(isDay = false))
    }

    @Test
    fun temperatureLayoutFollowsTheTileSize() {
        assertEquals(TempLayout.CELL, tempLayout(1, 1))
        assertEquals(TempLayout.WIDE, tempLayout(2, 1))
        assertEquals(TempLayout.SQUARE, tempLayout(2, 2))
        assertEquals(TempLayout.DAYLIGHT, tempLayout(4, 1))
        assertEquals(TempLayout.HOURLY, tempLayout(4, 2))
    }

    private val today = Instant.parse("2026-09-28T00:00:00Z")

    private fun forecast(sunsetAt: String, firstHour: Int = 11) = WeatherNow(
        place = "",
        tempC = 21.0,
        condition = PARTLY,
        sunrise = sunrise,
        sunset = Instant.parse(sunsetAt),
        hours = (0 until 6).map { ForecastHour(at = today + (firstHour + it).hours, condition = CLOUDS, tempC = 20.0 - it) },
    )

    @Test
    fun hourColumnsStartWithNowAndFollowWithTheUpcomingHours() {
        val columns = hourColumns(forecast("2026-09-28T20:00:00Z"), today + 10.hours + 30.minutes)
        assertEquals(listOf(10.5, 11.0, 12.0, 13.0, 14.0, 15.0), columns.map { (it.at - today) / 1.hours })
        assertTrue(columns.all { it is HourColumn.Forecast })
        val now = columns.first() as HourColumn.Forecast
        assertTrue(now.isNow)
        assertEquals(21.0, now.tempC)
    }

    @Test
    fun sunsetInsideTheWindowTakesAColumnAndDropsTheLastHour() {
        val columns = hourColumns(forecast("2026-09-28T12:40:00Z"), today + 10.hours + 30.minutes)
        assertEquals(6, columns.size)
        assertEquals(HourColumn.Sun(today + 12.hours + 40.minutes, rising = false), columns[3])
        assertEquals(today + 14.hours, columns.last().at)
        assertFalse((columns[4] as HourColumn.Forecast).isDay, "hours after sunset are night")
    }

    @Test
    fun sunriseInsideTheWindowIsMarkedAsRising() {
        val columns = hourColumns(forecast("2026-09-28T20:00:00Z", firstHour = 23), today + 22.hours)
        assertEquals(HourColumn.Sun(today + 25.hours, rising = true), columns[4])
        assertEquals(6, columns.size)
    }

    @Test
    fun rainbowNeedsSunLowAndRainAtOnce() {
        val showers = weather.copy(condition = SHOWERS)
        assertTrue(rainbowVisible(showers, sunset - 1.hours), "late afternoon shower")
        assertTrue(rainbowVisible(showers, sunrise + 1.hours), "morning shower")
        assertFalse(rainbowVisible(showers, sunrise + 6.hours), "the sun is too high at noon")
        assertFalse(rainbowVisible(showers, sunset + 1.hours), "no sun after sunset")
        assertTrue(rainbowVisible(weather.copy(condition = PARTLY, precipMm = 0.4), sunset - 1.hours), "rain between clouds")
        assertFalse(rainbowVisible(weather.copy(condition = PARTLY), sunset - 1.hours), "no rain")
        assertFalse(rainbowVisible(weather.copy(condition = RAIN, precipMm = 3.0), sunset - 1.hours), "no sun behind overcast")
        assertFalse(rainbowVisible(WeatherNow(place = "", tempC = 10.0, condition = SHOWERS), sunset - 1.hours), "unknown sun height")
    }

    @Test
    fun hazeIsAHotClearSky() {
        val hot = weather.copy(tempC = 32.0)
        assertTrue(hazeVisible(hot))
        assertFalse(hazeVisible(hot.copy(tempC = 31.0)))
        assertFalse(hazeVisible(hot.copy(condition = RAIN)))
    }

    @Test
    fun frostFromMinusTen() {
        assertTrue(frostVisible(weather.copy(tempC = -10.0)))
        assertTrue(frostVisible(weather.copy(tempC = -30.0, condition = SNOW)))
        assertFalse(frostVisible(weather.copy(tempC = -9.0)))
    }

    @Test
    fun leavesFallInWindyAutumnOfEitherHemisphere() {
        fun day(date: String, hours: Int, windKmh: Double = 25.0): Pair<WeatherNow, Instant> {
            val rise = Instant.parse("${date}T06:00:00Z")
            return weather.copy(sunrise = rise, sunset = rise + hours.hours, windKmh = windKmh) to rise + 3.hours
        }
        listOf(
            Triple(day("2026-10-15", 11), true, "northern october"),
            Triple(day("2026-04-15", 11), true, "southern april"),
            Triple(day("2026-10-15", 13), false, "southern october is spring"),
            Triple(day("2026-04-15", 13), false, "northern april is spring"),
            Triple(day("2026-07-15", 9), false, "southern july is winter"),
            Triple(day("2026-10-15", 11, windKmh = 10.0), false, "calm"),
        ).forEach { (case, expected, name) -> assertEquals(expected, leafFallVisible(case.first, case.second), name) }
        val (october, at) = day("2026-10-15", 11)
        assertFalse(leafFallVisible(october.copy(condition = SNOW), at), "snow covers it")
        assertFalse(leafFallVisible(october.copy(sunrise = null), at), "unknown day length")
    }

    @Test
    fun hoursAlreadyPassedAreSkipped() {
        val columns = hourColumns(forecast("2026-09-28T20:00:00Z"), today + 12.hours + 30.minutes)
        assertEquals(listOf(12.5, 13.0, 14.0, 15.0, 16.0), columns.map { (it.at - today) / 1.hours })
    }
}
