package app.fresence.card.sky

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Canvas
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import fresence.content.v1.WeatherCondition
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val SIDE = 176
private val Colors = SkyColors(Color.White, Color(0xFFB0C4FF), Color(0xFF3050B0), Color.Black, 0.4f)

class SkyWindTest {
    private fun sceneOf(wind: Double, gust: Double? = null, condition: WeatherCondition = WeatherCondition.WEATHER_CONDITION_PARTLY) = SkyScene(
        WeatherNow(place = "", tempC = 14.0, condition = condition, windKmh = wind, gustKmh = gust),
        Instant.fromEpochSeconds(1_700_000_000),
    )

    private fun ink(scene: SkyScene, times: List<Long>): Float {
        val painter = SkyPainter(scene, wide = false, textShare = WEATHER_TEXT_FRACTION)
        return times.sumOf { t ->
            val bitmap = ImageBitmap(SIDE, SIDE)
            CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, Canvas(bitmap), Size(SIDE.toFloat(), SIDE.toFloat())) {
                with(painter) { drawPrecipitation(Colors, t) }
            }
            val pixels = bitmap.toPixelMap()
            var sum = 0.0
            for (y in 0 until SIDE) for (x in 0 until SIDE) sum += pixels[x, y].alpha
            sum
        }.toFloat()
    }

    private fun alphaSum(key: SpriteKey): Float {
        val pixels = bakeSprite(key).toPixelMap()
        var sum = 0.0
        for (y in 0 until pixels.height) for (x in 0 until pixels.width) sum += pixels[x, y].alpha
        return sum.toFloat()
    }

    private val samples = List(12) { it * SKY_LOOP_MS / 12 + 333 }

    private val layer = assertNotNull(bankDeck(WeatherCondition.WEATHER_CONDITION_PARTLY)).near

    @Test
    fun noWindLookBelowTheStrongWindThresholdWithoutAGust() {
        assertEquals(0f, windLevel(STRONG_WIND_KMPH - 0.1f))
        assertEquals(0f, cloudTear(STRONG_WIND_KMPH - 0.1f, rightward = true))
        assertEquals(false, sceneOf(wind = 30.0).showsWind)
        assertEquals(0f, ink(sceneOf(wind = 30.0), samples), "nothing is drawn on a breezy dry hour")
    }

    @Test
    fun windLevelGrowsWithWind() {
        val levels = listOf(40f, 50f, 60f, 80f, 120f).map(::windLevel)
        assertTrue(levels.zipWithNext().all { (a, b) -> a <= b } && levels.first() > 0f && levels.last() == 1f, "$levels")
    }

    @Test
    fun aWindyDrySkyDrawsNoWispsOrStripesOnTop() {
        listOf(50.0 to null, 50.0 to 85.0, 80.0 to null).forEach { (wind, gust) ->
            assertEquals(0f, ink(sceneOf(wind, gust), samples), "wind $wind gust $gust")
        }
        assertEquals(false, sceneOf(50.0, condition = WeatherCondition.WEATHER_CONDITION_CLEAR).showsWind, "a clear sky has nothing to move")
    }

    @Test
    fun aWindyHourMovesTheDeckFasterThanACalmOne() {
        val at = 6_000L
        val unit = bankUnit(Size(SIDE.toFloat(), SIDE.toFloat()))
        fun travel(wind: Float): Float {
            val boost = deckWindBoost(wind)
            return abs(bankShiftPx(layer, unit, at, boost, rightward = true) - bankShiftPx(layer, unit, 0, boost, rightward = true))
        }
        assertTrue(travel(50f) > travel(10f), "50 km/h against 10")
        assertTrue(travel(80f) > travel(50f), "80 km/h against 50")
        assertTrue(deckWindBoost(STRONG_WIND_KMPH) > deckWindBoost(STRONG_WIND_KMPH - 0.1f) * 1.1f, "the strong wind push shows right at the threshold")
        assertEquals(1 + 20f / 60f, deckWindBoost(20f), "a breezy hour keeps the master pace")
    }

    @Test
    fun aGustSurgePushesTheDeckBeyondTheSteadyWind() {
        val scene = sceneOf(wind = 50.0, gust = 85.0)
        val gusts = assertNotNull(scene.gusts)
        val steady = sceneOf(wind = 50.0)
        val peak = (0L until SKY_LOOP_MS step 50).maxBy { gusts.pulse(it) }
        assertNotEquals(gusts.warp(peak), peak, "the warped clock differs from the plain one at the peak")
        assertEquals(null, steady.gusts)
    }

    @Test
    fun aCloudSpriteIsTornDownwindOnlyInStrongWind() {
        val calm = SpriteKey(layer, 1.5f)
        val rightward = SpriteKey(layer, 1.5f, cloudTear(80f, rightward = true))
        val leftward = SpriteKey(layer, 1.5f, cloudTear(80f, rightward = false))
        assertEquals(1f, cloudTear(80f, rightward = true))
        assertEquals(-1f, cloudTear(80f, rightward = false))
        assertTrue(alphaSum(rightward) > alphaSum(calm) * 1.02f, "the tear stretches the cloud edges")
        assertEquals(alphaSum(rightward), alphaSum(leftward), alphaSum(calm) * 0.05f, "both directions tear alike")
        val a = bakeSprite(rightward).toPixelMap()
        val b = bakeSprite(leftward).toPixelMap()
        val differ = (0 until a.width step 7).any { x -> (0 until a.height step 7).any { y -> a[x, y] != b[x, y] } }
        assertTrue(differ, "downwind decides which side the tear trails")
    }

    @Test
    fun aGustCurtainSweepsOnlyOnARainOrSnowSurge() {
        val rainy = sceneOf(wind = 45.0, gust = 80.0, condition = WeatherCondition.WEATHER_CONDITION_RAIN)
        val gusts = assertNotNull(rainy.gusts)
        val peak = (0L until SKY_LOOP_MS step 50).maxBy { gusts.pulse(it) }
        val calm = (0L until SKY_LOOP_MS step 50).first { gusts.pulse(it) == 0f && gusts.age(it) !in 0f..1f }
        val steady = sceneOf(wind = 45.0, condition = WeatherCondition.WEATHER_CONDITION_RAIN)
        val surgeExtra = ink(rainy, listOf(peak)) - ink(steady, listOf(peak))
        val lullExtra = ink(rainy, listOf(calm)) - ink(steady, listOf(calm))
        assertTrue(surgeExtra > lullExtra, "the surge peak shows more rain than a lull")
    }
}
