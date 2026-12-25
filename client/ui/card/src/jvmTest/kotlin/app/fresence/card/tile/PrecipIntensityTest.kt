package app.fresence.card.tile

import app.fresence.card.sky.SkyScene
import app.fresence.card.sky.UNMEASURED_SNOW_CM
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.deckHeaviness
import app.fresence.card.sky.precipIntensity
import app.fresence.card.sky.snowIntensity
import fresence.content.v1.WeatherCondition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class PrecipIntensityTest {
    private fun sceneOf(condition: WeatherCondition, precipMm: Double) =
        SkyScene(WeatherNow(place = "", tempC = 10.0, condition = condition, precipMm = precipMm), Instant.fromEpochSeconds(1_700_000_000))

    @Test
    fun dryAndDrizzleFloorStartAtZero() {
        assertEquals(0f, precipIntensity(0f))
        assertEquals(0f, precipIntensity(0.1f))
    }

    @Test
    fun amsStepsLandOnTheirAnchors() {
        assertEquals(0.2f, precipIntensity(0.5f), 1e-4f)
        assertEquals(0.5f, precipIntensity(2.5f), 1e-4f)
        assertEquals(0.8f, precipIntensity(7.5f), 1e-4f)
    }

    @Test
    fun everyStepLooksDifferentUpToTheCap() {
        val values = listOf(0.3f, 1f, 4f, 10f, 30f).map(::precipIntensity)
        assertTrue(values.zipWithNext().all { (a, b) -> b > a }, "$values")
        assertEquals(1f, precipIntensity(300f))
    }

    @Test
    fun rainWithZeroPrecipitationStillRains() {
        val rainy = listOf(
            WeatherCondition.WEATHER_CONDITION_RAIN,
            WeatherCondition.WEATHER_CONDITION_SHOWERS,
            WeatherCondition.WEATHER_CONDITION_THUNDER,
            WeatherCondition.WEATHER_CONDITION_HAIL,
        )
        for (condition in rainy) {
            val scene = sceneOf(condition, 0.0)
            assertEquals(0.2f, scene.intensity, 1e-4f, "$condition")
        }
    }

    @Test
    fun heavyRainKeepsItsAmountAboveTheFloor() {
        val scene = sceneOf(WeatherCondition.WEATHER_CONDITION_RAIN, 30.0)
        assertEquals(1f, scene.intensity, 1e-4f)
    }

    @Test
    fun drizzleWithZeroPrecipitationStaysBelowLightRain() {
        val scene = sceneOf(WeatherCondition.WEATHER_CONDITION_DRIZZLE, 0.0)
        assertTrue(scene.intensity > 0f && scene.intensity < 0.2f, "${scene.intensity}")
    }

    @Test
    fun snowWithZeroPrecipitationFollowsTheUnmeasuredSnowScale() {
        val scene = sceneOf(WeatherCondition.WEATHER_CONDITION_SNOW, 0.0)
        assertEquals(snowIntensity(UNMEASURED_SNOW_CM), scene.intensity, 1e-4f)
    }

    @Test
    fun heavierRainDarkensTheDeck() {
        val deck = listOf(0f, 0.5f, 1f).map { deckHeaviness(WeatherCondition.WEATHER_CONDITION_RAIN, it)!! }
        assertTrue(deck.zipWithNext().all { (a, b) -> b > a }, "$deck")
    }

    @Test
    fun cloudsKeepTheirDeck() {
        assertNull(deckHeaviness(WeatherCondition.WEATHER_CONDITION_CLOUDS, 1f))
    }
}
