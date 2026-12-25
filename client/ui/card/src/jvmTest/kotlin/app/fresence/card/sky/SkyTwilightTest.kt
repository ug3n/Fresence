package app.fresence.card.sky

import fresence.content.v1.WeatherCondition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private val Sunrise = Instant.parse("2026-06-10T04:00:00Z")
private val Sunset = Instant.parse("2026-06-10T20:00:00Z")

class SkyTwilightTest {
    private fun sceneAt(
        event: Instant,
        offsetMin: Int,
        condition: WeatherCondition = WeatherCondition.WEATHER_CONDITION_CLEAR,
        cloudPct: Int = 0,
        precipMm: Double = 0.0,
    ) = SkyScene(
        WeatherNow(place = "", tempC = 14.0, condition = condition, precipMm = precipMm, sunrise = Sunrise, sunset = Sunset, cloudPct = cloudPct),
        event + offsetMin.minutes,
    )

    @Test
    fun goldenHourRunsSixtyToTwentyMinutesBeforeTheEvent() {
        assertEquals(0f, twilightBands(-61f).golden)
        assertEquals(0f, twilightBands(-60f).golden)
        assertTrue(twilightBands(-59f).golden > 0f)
        assertTrue(twilightBands(-40f).golden > 0.95f)
        assertTrue(twilightBands(-21f).golden > twilightBands(-21f).civil)
        assertEquals(0f, twilightBands(-10f).golden)
        assertEquals(0f, twilightBands(0f).golden)
        assertEquals(0f, twilightBands(10f).golden)
    }

    @Test
    fun civilTwilightIsTwentyMinutesEitherSideOfTheEvent() {
        assertEquals(0f, twilightBands(-30f).civil)
        assertTrue(twilightBands(-19f).civil > twilightBands(-19f).golden)
        assertTrue(twilightBands(0f).civil > 0.99f)
        assertTrue(twilightBands(15f).civil > 0f)
        assertEquals(0f, twilightBands(20f).civil)
        assertEquals(0f, twilightBands(45f).civil)
    }

    @Test
    fun noBandPastSixtyMinutes() {
        listOf(-600, -180, -61, 21, 60, 61, 300).forEach { min ->
            val bands = twilightBands(min.toFloat())
            assertEquals(0f, bands.golden, "golden at $min")
            assertEquals(0f, bands.civil, "civil at $min")
        }
    }

    @Test
    fun sunriseMirrorsSunset() {
        for (offset in -70..30 step 5) {
            val atSunset = sceneAt(Sunset, offset).twilight
            val atSunrise = sceneAt(Sunrise, -offset).twilight
            assertEquals(atSunset.golden, atSunrise.golden, "golden at sunset $offset")
            assertEquals(atSunset.civil, atSunrise.civil, "civil at sunset $offset")
            assertEquals(atSunset.nightIn, atSunrise.nightIn, "night at sunset $offset")
            assertFalse(atSunset.rising)
            assertTrue(atSunrise.rising)
        }
    }

    @Test
    fun hoursPastAnHourFromAnEventDrawAsBefore() {
        listOf(Sunset + 61.minutes, Sunset + 5.hours, Sunrise - 61.minutes, Sunrise + 61.minutes, Sunrise + 6.hours, Sunset - 61.minutes).forEach { at ->
            val twilight = SkyScene(WeatherNow("", WeatherCondition.WEATHER_CONDITION_CLEAR, 14.0, sunrise = Sunrise, sunset = Sunset), at).twilight
            assertFalse(twilight.active, "$at")
            assertEquals(0f, twilight.cloudLit)
            assertTrue(twilight.nightIn == 0f || twilight.nightIn == 1f)
        }
    }

    @Test
    fun missingSunTimesKeepTheDayDefault() {
        val twilight = SkyScene(WeatherNow("", WeatherCondition.WEATHER_CONDITION_CLEAR, 14.0), Sunset).twilight
        assertFalse(twilight.active)
    }

    @Test
    fun cloudUndersidesCatchTheLightOnlyAboveThirtyPercentCover() {
        assertEquals(0f, sceneAt(Sunset, 0, cloudPct = 0).twilight.cloudLit)
        assertEquals(0f, sceneAt(Sunset, 0, cloudPct = CLOUD_LIT_FROM_PCT).twilight.cloudLit)
        assertTrue(sceneAt(Sunset, 0, cloudPct = CLOUD_LIT_FROM_PCT + 5).twilight.cloudLit > 0f)
        assertTrue(sceneAt(Sunset, 0, cloudPct = 80).twilight.cloudLit > sceneAt(Sunset, 0, cloudPct = 40).twilight.cloudLit)
        assertEquals(0f, sceneAt(Sunset, -90, cloudPct = 80).twilight.cloudLit)
    }

    @Test
    fun overcastRainKeepsNoWarmBand() {
        listOf(
            WeatherCondition.WEATHER_CONDITION_RAIN,
            WeatherCondition.WEATHER_CONDITION_DRIZZLE,
            WeatherCondition.WEATHER_CONDITION_SNOW,
            WeatherCondition.WEATHER_CONDITION_THUNDER,
        ).forEach { condition ->
            listOf(-40, -10, 0, 15).forEach { offset ->
                val twilight = sceneAt(Sunset, offset, condition, cloudPct = 95, precipMm = 3.0).twilight
                assertEquals(0f, twilight.golden, "$condition at $offset")
                assertEquals(0f, twilight.civil, "$condition at $offset")
            }
        }
    }

    @Test
    fun overcastSkyIsDullerThanClear() {
        val clear = sceneAt(Sunset, 0).twilight.civil
        val overcast = sceneAt(Sunset, 0, WeatherCondition.WEATHER_CONDITION_CLOUDS, cloudPct = 90).twilight.civil
        assertTrue(overcast > 0f)
        assertTrue(overcast < clear * 0.6f)
    }

    @Test
    fun sunSinksOverTheFirstMinutesAfterSunsetAndRisesBeforeSunrise() {
        assertEquals(1f, sceneAt(Sunset, -5).twilight.sunUp)
        assertTrue(sceneAt(Sunset, 1).twilight.sunUp > 0.9f)
        assertTrue(sceneAt(Sunset, 4).twilight.sunUp in 0.2f..0.8f)
        assertEquals(0f, sceneAt(Sunset, 12).twilight.sunUp)
        assertEquals(sceneAt(Sunset, 4).twilight.sunUp, sceneAt(Sunrise, -4).twilight.sunUp)
        assertEquals(1f, sceneAt(Sunrise, 5).twilight.sunUp)
    }

    @Test
    fun theMoonIsGoneEightMinutesBeforeSunriseAndFadesInWithTheNightAfterSunset() {
        assertEquals(0f, sceneAt(Sunrise, -8).twilight.moonIn)
        assertTrue(sceneAt(Sunrise, -10).twilight.moonIn < 0.15f)
        assertEquals(1f, sceneAt(Sunrise, -20).twilight.moonIn)
        assertEquals(sceneAt(Sunset, 10).twilight.nightIn, sceneAt(Sunset, 10).twilight.moonIn)
        assertEquals(0f, sceneAt(Sunrise, 30).twilight.moonIn)
    }

    @Test
    fun theSunComesUpOnTheLeftBeforeSunriseAndSinksOnTheRightAfterSunset() {
        assertEquals(0f, sceneAt(Sunrise, -5).sunProgress)
        assertEquals(1f, sceneAt(Sunset, 5).sunProgress)
        assertTrue(sceneAt(Sunrise, 5).sunProgress < 0.05f)
    }

    @Test
    fun cloudsBlendIntoTheirNightToneAcrossTheEventWithoutAJump() {
        for (event in listOf(Sunset, Sunrise)) {
            val sign = if (event == Sunset) 1 else -1
            val tones = (-15..25).map { sceneAt(event, sign * it).twilight.cloudNight }
            assertEquals(0f, tones.first())
            assertEquals(1f, tones.last())
            assertTrue(tones.zipWithNext().all { (a, b) -> b >= a && b - a < 0.15f }, "$event $tones")
        }
    }

    @Test
    fun starsAndNightWashFadeInOverCivilTwilight() {
        assertEquals(0f, sceneAt(Sunset, 1).twilight.nightIn, 0.01f)
        assertTrue(sceneAt(Sunset, 10).twilight.nightIn in 0.3f..0.7f)
        assertEquals(1f, sceneAt(Sunset, 20).twilight.nightIn)
        assertEquals(1f, sceneAt(Sunset, 90).twilight.nightIn)
    }
}
