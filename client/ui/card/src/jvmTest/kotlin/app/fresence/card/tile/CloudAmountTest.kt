package app.fresence.card.tile

import app.fresence.card.sky.BankDeck
import app.fresence.card.sky.SkyScene
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.bankDeck
import app.fresence.card.sky.deckHeaviness
import fresence.content.v1.WeatherCondition
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

class CloudAmountTest {
    private val now = Instant.fromEpochSeconds(1_700_000_000)

    private fun sceneOf(condition: WeatherCondition, cloudPct: Int = 0, cloudLowPct: Int = 0) =
        SkyScene(WeatherNow(place = "", tempC = 10.0, condition = condition, cloudPct = cloudPct, cloudLowPct = cloudLowPct), now)

    private fun deckOf(pct: Int, low: Int = 0) = assertNotNull(bankDeck(WeatherCondition.WEATHER_CONDITION_CLOUDS, pct, low), "$pct/$low")

    private fun coverage(deck: BankDeck) = deck.layers.sumOf { ((1 - it.thrTop) + (1 - it.thrBottom)).toDouble() * it.alpha }

    @Test
    fun withoutCloudValuesEachConditionKeepsItsFixedDeck() {
        assertNull(bankDeck(WeatherCondition.WEATHER_CONDITION_CLEAR))
        assertNull(bankDeck(WeatherCondition.WEATHER_CONDITION_FOG))
        val expected = mapOf(
            WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR to (0.58f to 0f),
            WeatherCondition.WEATHER_CONDITION_PARTLY to (0.52f to 0f),
            WeatherCondition.WEATHER_CONDITION_CLOUDS to (0.27f to 0.1f),
        )
        for ((condition, look) in expected) {
            val deck = assertNotNull(bankDeck(condition), "$condition")
            assertEquals(look.first, deck.far.thrTop, "$condition")
            assertEquals(look.second, deck.heavy, "$condition")
            assertEquals(0f, deck.low, "$condition")
        }
    }

    @Test
    fun withoutCloudValuesSceneFlagsAreTodays() {
        val clouds = sceneOf(WeatherCondition.WEATHER_CONDITION_CLOUDS)
        assertTrue(clouds.showsClouds)
        assertFalse(clouds.showsSun)
        assertFalse(sceneOf(WeatherCondition.WEATHER_CONDITION_CLEAR).showsClouds)
        assertTrue(sceneOf(WeatherCondition.WEATHER_CONDITION_CLEAR).showsSun)
        assertTrue(sceneOf(WeatherCondition.WEATHER_CONDITION_PARTLY).showsSun)
        assertFalse(sceneOf(WeatherCondition.WEATHER_CONDITION_FOG).showsClouds)
    }

    @Test
    fun moreCloudCoversMore() {
        val values = (5..100 step 5).map { coverage(deckOf(it)) }
        assertTrue(values.zipWithNext().all { (a, b) -> b >= a }, "$values")
        assertTrue(values.last() > values.first() * 2, "$values")
    }

    @Test
    fun neighbouringAmountsLookAlike() {
        val step = coverage(deckOf(40)) - coverage(deckOf(35))
        val span = coverage(deckOf(100)) - coverage(deckOf(5))
        assertTrue(step < span * 0.2, "$step of $span")
    }

    @Test
    fun conditionDoesNotChangeTheDeckOfAGivenAmount() {
        val families = listOf(
            WeatherCondition.WEATHER_CONDITION_CLEAR,
            WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR,
            WeatherCondition.WEATHER_CONDITION_PARTLY,
            WeatherCondition.WEATHER_CONDITION_CLOUDS,
        )
        val tops = families.map { assertNotNull(bankDeck(it, 60, 0)).far.thrTop }
        assertEquals(1, tops.toSet().size, "$tops")
    }

    @Test
    fun clearCodeWithCloudReadingDrawsClouds() {
        val scene = sceneOf(WeatherCondition.WEATHER_CONDITION_CLEAR, cloudPct = 10)
        assertTrue(scene.showsClouds)
        assertTrue(scene.showsSun)
    }

    @Test
    fun overcastHidesTheSunAndPartialCloudKeepsIt() {
        assertTrue(sceneOf(WeatherCondition.WEATHER_CONDITION_CLOUDS, cloudPct = 80).showsSun)
        assertFalse(sceneOf(WeatherCondition.WEATHER_CONDITION_CLOUDS, cloudPct = 100).showsSun)
    }

    @Test
    fun moreLowCloudDarkensAndLowersTheDeck() {
        val decks = listOf(0, 20, 40, 60, 80).map { deckOf(80, it) }
        assertTrue(decks.zipWithNext().all { (a, b) -> b.heavy > a.heavy && b.low > a.low }, "${decks.map { it.heavy }}")
    }

    @Test
    fun lowCloudNeverExceedsTheTotal() {
        assertEquals(deckOf(40, 40).heavy, deckOf(40, 95).heavy)
    }

    @Test
    fun lowCloudDoesNotChangeCoverage() {
        assertEquals(coverage(deckOf(80, 0)), coverage(deckOf(80, 80)), 1e-9)
    }

    @Test
    fun lowCloudDarkensPrecipitationOnlyALittle() {
        val wet = listOf(
            WeatherCondition.WEATHER_CONDITION_RAIN,
            WeatherCondition.WEATHER_CONDITION_THUNDER,
            WeatherCondition.WEATHER_CONDITION_DRIZZLE,
            WeatherCondition.WEATHER_CONDITION_SNOW,
        )
        for (condition in wet) {
            val plain = assertNotNull(deckHeaviness(condition, 0.5f))
            val lows = listOf(0f, 0.5f, 1f).map { assertNotNull(deckHeaviness(condition, 0.5f, it)) }
            assertEquals(plain, lows.first(), "$condition")
            assertTrue(lows.zipWithNext().all { (a, b) -> b > a }, "$condition $lows")
            assertTrue(lows.last() - plain <= 0.2f, "$condition $lows")
        }
        assertEquals(1f, deckHeaviness(WeatherCondition.WEATHER_CONDITION_THUNDER, 1f, 1f))
        assertNull(deckHeaviness(WeatherCondition.WEATHER_CONDITION_CLOUDS, 1f, 1f))
        assertEquals(1f, sceneOf(WeatherCondition.WEATHER_CONDITION_RAIN, cloudPct = 100, cloudLowPct = 100).lowCloud)
    }
}
