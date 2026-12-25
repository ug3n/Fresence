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
import kotlin.test.assertTrue
import kotlin.time.Instant

class SnowIntensityTest {
    private val now = Instant.parse("2026-01-10T12:00:00Z")

    private fun scene(condition: WeatherCondition, snowCm: Double) =
        SkyScene(WeatherNow(place = "", condition = condition, tempC = -2.0, precipMm = 1.0, snowCm = snowCm), now)

    @Test
    fun dryFloorStartsAtZero() {
        assertEquals(0f, snowIntensity(0f))
        assertEquals(0f, snowIntensity(0.1f))
    }

    @Test
    fun stepsLandOnTheirAnchors() {
        assertEquals(0.25f, snowIntensity(0.5f), 1e-4f)
        assertEquals(0.45f, snowIntensity(1f), 1e-4f)
        assertEquals(0.75f, snowIntensity(2.5f), 1e-4f)
        assertEquals(1f, snowIntensity(6f), 1e-4f)
    }

    @Test
    fun everyRowLooksDifferentUpToTheCap() {
        val values = listOf(0.2f, 0.7f, 1.5f, 3f, 6f).map(::snowIntensity)
        assertTrue(values.zipWithNext().all { (a, b) -> b > a }, "$values")
        assertEquals(1f, snowIntensity(40f))
    }

    @Test
    fun lightModerateAndHeavyFallInTheirBands() {
        assertTrue(snowIntensity(0.9f) < snowIntensity(1f))
        assertTrue(snowIntensity(2.4f) < 0.75f)
        assertTrue(snowIntensity(2.6f) > 0.75f)
    }

    @Test
    fun snowHourWithoutAmountDrawsAtTheLightStep() {
        val unmeasured = scene(WeatherCondition.WEATHER_CONDITION_SNOW, 0.0)
        assertEquals(snowIntensity(UNMEASURED_SNOW_CM), unmeasured.intensity, 1e-6f)
        assertTrue(unmeasured.intensity > 0f)
        assertTrue(unmeasured.intensity < snowIntensity(1f))
    }

    @Test
    fun snowFollowsSnowfallNotWaterAmount() {
        val light = scene(WeatherCondition.WEATHER_CONDITION_SNOW, 0.3)
        val heavy = scene(WeatherCondition.WEATHER_CONDITION_SNOW, 4.0)
        assertTrue(heavy.intensity > light.intensity)
        assertEquals(snowIntensity(4f), heavy.intensity, 1e-6f)
    }

    @Test
    fun snowShowersFollowSnowfallToo() {
        assertEquals(snowIntensity(1.5f), scene(WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS, 1.5).intensity, 1e-6f)
    }

    @Test
    fun grainsKeepTheirOwnLook() {
        assertEquals(precipIntensity(1f), scene(WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS, 6.0).intensity, 1e-6f)
    }

    @Test
    fun heavierSnowDarkensTheDeck() {
        listOf(WeatherCondition.WEATHER_CONDITION_SNOW, WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS).forEach { condition ->
            val deck = listOf(0f, 0.5f, 1f).map { deckHeaviness(condition, it)!! }
            assertTrue(deck.zipWithNext().all { (a, b) -> b > a }, "$condition $deck")
        }
    }
}
