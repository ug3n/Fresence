package app.fresence.card.tile

import androidx.compose.ui.graphics.Color
import app.fresence.card.sky.FREEZING_FROST_LEVEL
import app.fresence.card.sky.SkyColors
import app.fresence.card.sky.SkyScene
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.deckHeaviness
import app.fresence.card.sky.precipIntensity
import app.fresence.card.sky.rainLook
import fresence.content.v1.WeatherCondition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class FreezingRainTest {
    private fun sceneOf(condition: WeatherCondition, precipMm: Double, tempC: Double = -2.0) =
        SkyScene(WeatherNow(place = "", tempC = tempC, condition = condition, precipMm = precipMm), Instant.fromEpochSeconds(1_700_000_000))

    private val freezing = WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN

    private fun skyColorsOf(dark: Boolean) = SkyColors(
        content = if (dark) Color(0xFFE6E1E5) else Color(0xFF1C1B1F),
        primary = Color(0xFFD0BCFF),
        inversePrimary = Color(0xFF6750A4),
        scrim = Color.Black,
        warmth = 0.3f,
    )

    @Test
    fun onlyFreezingRainTakesTheFreezingLook() {
        assertTrue(sceneOf(freezing, 1.0).showsFreezing)
        assertFalse(sceneOf(WeatherCondition.WEATHER_CONDITION_RAIN, 1.0).showsFreezing)
        assertFalse(sceneOf(WeatherCondition.WEATHER_CONDITION_DRIZZLE, 0.3).showsFreezing)
    }

    @Test
    fun freezingRainIsRainWithItsOwnDrops() {
        val scene = sceneOf(freezing, 1.0)
        assertTrue(scene.showsRain)
        assertFalse(scene.showsDrizzle)
    }

    @Test
    fun freezingDrizzleKeepsItsAmountInsteadOfJumpingToLightRain() {
        assertEquals(precipIntensity(0.3f), sceneOf(freezing, 0.3).intensity, 1e-4f)
    }

    @Test
    fun freezingRainWithZeroPrecipitationStillFalls() {
        val scene = sceneOf(freezing, 0.0)
        assertTrue(scene.intensity > 0f && scene.intensity < 0.2f, "${scene.intensity}")
    }

    @Test
    fun freezingDropsFallSlowerThanRainAtTheSameAmount() {
        for (intensity in listOf(0.14f, 0.33f, 0.63f)) {
            val rain = rainLook(intensity, fine = false)
            val ice = rainLook(intensity, fine = false, freezing = true)
            assertTrue(ice.fallMs >= rain.fallMs * 1.5f, "$intensity ${ice.fallMs} ${rain.fallMs}")
            assertEquals(rain.drops, ice.drops, 1e-4f)
        }
    }

    @Test
    fun amountStillScalesTheFreezingDrops() {
        val drops = listOf(0.14f, 0.33f, 0.63f).map { rainLook(it, fine = false, freezing = true).drops }
        assertTrue(drops.zipWithNext().all { (a, b) -> b > a }, "$drops")
    }

    @Test
    fun freezingRainHasCoolGlassyColoursOnBothThemes() {
        val dark = skyColorsOf(dark = true).freezing
        val light = skyColorsOf(dark = false).freezing
        for (color in listOf(dark, light)) assertTrue(color.blue > color.red, "$color")
    }

    @Test
    fun freezingRainShowsFrostAtAFixedLightLevelAboveFreezing() {
        val warm = sceneOf(freezing, 1.0, tempC = 1.0)
        val cold = sceneOf(freezing, 1.0, tempC = -3.0)
        assertEquals(FREEZING_FROST_LEVEL, warm.frostLevel)
        assertEquals(FREEZING_FROST_LEVEL, cold.frostLevel)
        assertTrue(FREEZING_FROST_LEVEL in 0.3f..0.7f)
        assertTrue(warm.showsFrost)
    }

    @Test
    fun hardFrostStaysFullAndOtherRainHasNone() {
        assertEquals(1f, sceneOf(freezing, 1.0, tempC = -25.0).frostLevel)
        assertEquals(1f, sceneOf(WeatherCondition.WEATHER_CONDITION_CLEAR, 0.0, tempC = -25.0).frostLevel)
        assertEquals(0f, sceneOf(WeatherCondition.WEATHER_CONDITION_RAIN, 1.0, tempC = -2.0).frostLevel)
    }

    @Test
    fun freezingDeckIsGreyAndGetsHeavierWithTheAmount() {
        val deck = listOf(0f, 0.5f, 1f).map { deckHeaviness(freezing, it)!! }
        assertTrue(deck.zipWithNext().all { (a, b) -> b > a }, "$deck")
    }
}
