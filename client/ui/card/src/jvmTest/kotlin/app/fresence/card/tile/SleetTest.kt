package app.fresence.card.tile

import androidx.compose.ui.graphics.Color
import app.fresence.card.sky.SkyColors
import app.fresence.card.sky.SkyScene
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.deckHeaviness
import app.fresence.card.sky.precipIntensity
import app.fresence.card.sky.sleetLook
import app.fresence.card.sky.sleetSnowShare
import fresence.content.v1.WeatherCondition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class SleetTest {
    private val now = Instant.fromEpochSeconds(1_700_000_000)

    private fun sleet(precipMm: Double, snowCm: Double, condition: WeatherCondition = WeatherCondition.WEATHER_CONDITION_SLEET) =
        SkyScene(WeatherNow(place = "", condition = condition, tempC = 0.0, precipMm = precipMm, snowCm = snowCm), now)

    @Test
    fun snowShareIsTheMeltedSnowOverThePrecipitation() {
        assertEquals(0.3f, sleetSnowShare(precipMm = 1f, snowCm = 0.21f), 1e-3f)
        assertEquals(0.7f, sleetSnowShare(precipMm = 4f, snowCm = 1.96f), 1e-3f)
    }

    @Test
    fun snowShareStaysInsideTheSleetBand() {
        assertEquals(0.2f, sleetSnowShare(precipMm = 10f, snowCm = 0.1f), 1e-4f)
        assertEquals(0.8f, sleetSnowShare(precipMm = 1f, snowCm = 5f), 1e-4f)
    }

    @Test
    fun missingAmountsSplitTheMixEvenly() {
        assertEquals(0.5f, sleetSnowShare(precipMm = 0f, snowCm = 1f))
        assertEquals(0.5f, sleetSnowShare(precipMm = 1f, snowCm = 0f))
        assertEquals(0.5f, sleet(1.0, 0.0).snowShare)
    }

    @Test
    fun sleetHourDrawsAsSleetNotAsPlainRain() {
        val scene = sleet(1.0, 0.3)
        assertTrue(scene.showsSleet)
        assertFalse(scene.showsRain)
        assertFalse(scene.showsSnow)
    }

    @Test
    fun otherRainyHoursKeepTheirLook() {
        val others = listOf(
            WeatherCondition.WEATHER_CONDITION_RAIN,
            WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN,
            WeatherCondition.WEATHER_CONDITION_THUNDER,
        )
        for (condition in others) {
            val scene = sleet(1.0, 0.3, condition)
            assertTrue(scene.showsRain, "$condition")
            assertFalse(scene.showsSleet, "$condition")
        }
    }

    @Test
    fun intensityFollowsThePrecipitationCurve() {
        assertEquals(precipIntensity(4f), sleet(4.0, 1.0).intensity, 1e-4f)
    }

    @Test
    fun sleetWithZeroPrecipitationStillFalls() {
        assertEquals(precipIntensity(0.5f), sleet(0.0, 0.0).intensity, 1e-4f)
    }

    @Test
    fun streaksAndWetFlakesSplitByTheSnowShare() {
        val mostlyRain = sleetLook(0.5f, 0.3f)
        val mostlySnow = sleetLook(0.5f, 0.7f)
        assertEquals(1f, mostlyRain.streakShare + 0.3f, 1e-4f)
        assertTrue(mostlySnow.flakes > mostlyRain.flakes)
        assertTrue(mostlySnow.streakShare < mostlyRain.streakShare)
    }

    @Test
    fun heavierSleetHasMoreFlakesAndFallsFaster() {
        val light = sleetLook(0.2f, 0.5f)
        val heavy = sleetLook(0.8f, 0.5f)
        assertTrue(heavy.flakes > light.flakes)
        assertTrue(heavy.size > light.size)
        assertTrue(heavy.fallMs < light.fallMs)
    }

    @Test
    fun wetFlakesFallFasterThanSnowAndSlowerThanRain() {
        for (intensity in listOf(0f, 0.5f, 1f)) {
            val fall = sleetLook(intensity, 0.5f).fallMs
            assertTrue(fall < 2800f, "$intensity: $fall")
            assertTrue(fall > 900f / 0.62f * 0.6f, "$intensity: $fall")
        }
    }

    @Test
    fun wetFlakesAreLargerThanTheSmallestSnowFlake() {
        assertTrue(sleetLook(0f, 0.5f).size > 0.75f)
    }

    @Test
    fun sleetDeckSitsBetweenLightAndHeavy() {
        val deck = listOf(0f, 0.5f, 1f).map { deckHeaviness(WeatherCondition.WEATHER_CONDITION_SLEET, it)!! }
        assertTrue(deck.zipWithNext().all { (a, b) -> b > a }, "$deck")
    }

    @Test
    fun wetFlakeColourIsBluerThanSnow() {
        val colors = SkyColors(Color.White, Color(0xFF9FA8DA), Color(0xFF3F51B5), Color(0xFF000000), warmth = 0.5f)
        assertTrue(colors.sleet.blue - colors.sleet.red > colors.snow.blue - colors.snow.red)
        assertEquals(colors.snow.alpha, colors.sleet.alpha, 1e-4f)
    }
}
