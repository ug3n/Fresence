package app.fresence.card.tile

import app.fresence.card.sky.SkyScene
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.visibilityHaze
import fresence.content.v1.WeatherCondition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class VisibilityHazeTest {
    private fun sceneOf(condition: WeatherCondition, visibilityHm: Int = 0) =
        SkyScene(WeatherNow(place = "", tempC = 10.0, condition = condition, visibilityHm = visibilityHm), Instant.fromEpochSeconds(1_700_000_000))

    @Test
    fun stepsLandOnTheirAnchors() {
        assertEquals(0f, visibilityHaze(100), 1e-4f)
        assertEquals(0.25f, visibilityHaze(50), 1e-4f)
        assertEquals(0.6f, visibilityHaze(10), 1e-4f)
        assertEquals(0.9f, visibilityHaze(2), 1e-4f)
        assertEquals(1f, visibilityHaze(1), 1e-4f)
    }

    @Test
    fun hazeGrowsAsVisibilityFalls() {
        val values = listOf(80, 30, 6, 2, 1).map(::visibilityHaze)
        assertTrue(values.zipWithNext().all { (a, b) -> b > a }, "$values")
        assertTrue(values.all { it in 0f..1f }, "$values")
    }

    @Test
    fun clearAirAndAbsentValueDrawNoHaze() {
        assertEquals(0f, visibilityHaze(0))
        assertEquals(0f, visibilityHaze(150))
        assertEquals(0f, sceneOf(WeatherCondition.WEATHER_CONDITION_CLEAR).haze)
        assertEquals(0f, sceneOf(WeatherCondition.WEATHER_CONDITION_RAIN).haze)
    }

    @Test
    fun fogCodeWithoutValueKeepsTodaysFullFog() {
        assertEquals(1f, sceneOf(WeatherCondition.WEATHER_CONDITION_FOG).haze)
    }

    @Test
    fun fogCodeWithAValueNeverReadsLighterThanFog() {
        assertEquals(0.6f, sceneOf(WeatherCondition.WEATHER_CONDITION_FOG, 80).haze, 1e-4f)
        assertEquals(visibilityHaze(2), sceneOf(WeatherCondition.WEATHER_CONDITION_FOG, 2).haze, 1e-4f)
    }

    @Test
    fun otherSkiesTakeHazeFromVisibility() {
        listOf(
            WeatherCondition.WEATHER_CONDITION_CLEAR,
            WeatherCondition.WEATHER_CONDITION_PARTLY,
            WeatherCondition.WEATHER_CONDITION_CLOUDS,
            WeatherCondition.WEATHER_CONDITION_RAIN,
        ).forEach { assertEquals(visibilityHaze(30), sceneOf(it, 30).haze, 1e-4f, "$it") }
    }
}
