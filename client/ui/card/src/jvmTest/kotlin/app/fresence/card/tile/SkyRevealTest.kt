package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalLivePaused
import app.fresence.card.sky.CloudSprites
import app.fresence.card.sky.LocalCloudSprites
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.bakeSprite
import app.fresence.uikit.LocalNow
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Form
import fresence.content.v1.Place
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private val Now = Instant.parse("2026-09-30T09:00:00Z")
private val Cloudy = WeatherNow("London", WeatherCondition.WEATHER_CONDITION_CLOUDS, 12.0, cloudPct = 90, sunrise = Now - 4.hours, sunset = Now + 8.hours)
private const val SETTLE_MS = 2_000L
private const val FLAT_CHANNEL_SPREAD = 3
private const val BAKE_TIMEOUT_MS = 5_000L
private const val SLOW_BAKE_MS = 1_500L
private const val SECOND_READING_MS = 500L
private const val FADE_FRAMES = 60
private const val ROUNDING_STEP = 6

@OptIn(ExperimentalTestApi::class)
class SkyRevealTest {
    private fun ComposeUiTest.showSky(weather: MutableState<WeatherNow?>, sprites: CloudSprites, still: Boolean = false) {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalCloudSprites provides sprites, LocalNow provides mutableStateOf(Now), LocalLivePaused provides { still }) {
                MaterialTheme {
                    Box(Modifier.size(176.dp)) { WeatherSky(weather.value, wide = false) }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    private fun ComposeUiTest.isFlat(): Boolean {
        val map = onRoot().captureToImage().toPixelMap()
        val pixels = IntArray(map.width * map.height) { map[it % map.width, it / map.width].toArgb() }
        return listOf(16, 8, 0).all { shift ->
            val channel = pixels.map { (it shr shift) and 0xFF }
            abs(channel.max() - channel.min()) <= FLAT_CHANNEL_SPREAD
        }
    }

    private fun ComposeUiTest.pixels(): IntArray {
        val map = onRoot().captureToImage().toPixelMap()
        return IntArray(map.width * map.height) { map[it % map.width, it / map.width].toArgb() }
    }

    private fun distance(one: IntArray, other: IntArray): Long = one.indices.sumOf { i ->
        listOf(16, 8, 0).sumOf { shift -> abs(((one[i] shr shift) and 0xFF) - ((other[i] shr shift) and 0xFF)).toLong() }
    }

    private fun largestStep(one: IntArray, other: IntArray): Int = one.indices.maxOf { i ->
        listOf(16, 8, 0).maxOf { shift -> abs(((one[i] shr shift) and 0xFF) - ((other[i] shr shift) and 0xFF)) }
    }

    private fun ComposeUiTest.awaitBakes(done: () -> Boolean) {
        waitUntil(timeoutMillis = BAKE_TIMEOUT_MS) {
            mainClock.advanceTimeBy(16)
            done()
        }
    }

    @Test
    fun aSkyWithoutReadingsDrawsNeutralCloudsInsteadOfABlankPlate() = runComposeUiTest {
        showSky(mutableStateOf(null), CloudSprites(inline = true))
        assertFalse(isFlat(), "a sky with no readings is a blank plate")
    }

    @Test
    fun cloudsWithoutReadingsStayWhenTheirTileIsMountedAnew() = runComposeUiTest {
        val baked = AtomicInteger()
        val bakes = AtomicInteger()
        val sprites = CloudSprites(inline = false) { key ->
            bakes.incrementAndGet()
            bakeSprite(key).also { baked.incrementAndGet() }
        }
        val remounted = mutableStateOf(false)
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalCloudSprites provides sprites, LocalNow provides mutableStateOf(Now)) {
                MaterialTheme {
                    key(remounted.value) { Box(Modifier.size(176.dp)) { WeatherSky(null, wide = false) } }
                }
            }
        }
        awaitBakes { bakes.get() > 0 && baked.get() == bakes.get() }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertFalse(isFlat(), "the clouds never show")
        remounted.value = true
        mainClock.advanceTimeByFrame()
        assertFalse(isFlat(), "the clouds vanish when the tile is mounted anew")
    }

    @Test
    fun aSkyOfAnotherSizeFadesInItsCloudsInsteadOfPoppingThemIn() = runComposeUiTest {
        val gate = CompletableDeferred<Unit>()
        val wide = mutableStateOf(false)
        val baked = AtomicInteger()
        val bakes = AtomicInteger()
        val sprites = CloudSprites(inline = false) { key ->
            bakes.incrementAndGet()
            if (wide.value) gate.await()
            bakeSprite(key).also { baked.incrementAndGet() }
        }
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalCloudSprites provides sprites, LocalNow provides mutableStateOf(Now)) {
                MaterialTheme {
                    val size = if (wide.value) Modifier.size(352.dp, 80.dp) else Modifier.size(176.dp)
                    key(wide.value) { Box(size) { WeatherSky(null, wide = wide.value) } }
                }
            }
        }
        awaitBakes { bakes.get() > 0 && baked.get() == bakes.get() }
        mainClock.advanceTimeBy(SETTLE_MS)
        val square = bakes.get()
        wide.value = true
        awaitBakes { bakes.get() > square }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertTrue(isFlat(), "a sky of another size shows before its clouds are baked")
        gate.complete(Unit)
        awaitBakes { baked.get() == bakes.get() }
        assertTrue(isFlat(), "the clouds of another size pop in")
        mainClock.advanceTimeBy(SETTLE_MS)
        assertFalse(isFlat(), "the clouds of another size never show")
    }

    private class HeldBakes {
        private val gate = CompletableDeferred<Unit>()
        private val asked = AtomicInteger()
        private val done = MutableStateFlow(0)
        private val holding = AtomicBoolean()
        val sprites = CloudSprites(inline = false) { key ->
            asked.incrementAndGet()
            if (holding.get()) gate.await()
            bakeSprite(key).also { done.update { it + 1 } }
        }
        val count: Int get() = asked.get()
        val idle: Boolean get() = asked.get() > 0 && done.value == asked.get()

        fun hold() = holding.set(true)

        fun releaseAndAwait() {
            gate.complete(Unit)
            runBlocking { withTimeout(BAKE_TIMEOUT_MS) { done.first { it >= asked.get() } } }
        }
    }

    private fun ComposeUiTest.settledSky(weather: MutableState<WeatherNow?>, bakes: HeldBakes): IntArray {
        showSky(weather, bakes.sprites, still = true)
        awaitBakes { bakes.idle }
        mainClock.advanceTimeBy(SETTLE_MS)
        return pixels()
    }

    private fun ComposeUiTest.assertFadesInFrom(before: IntArray) {
        val frames = List(FADE_FRAMES) {
            mainClock.advanceTimeByFrame()
            pixels()
        }
        val whole = distance(before, frames.last())
        assertTrue(whole > 0, "the sky of the new reading never shows")
        val steepest = (listOf(before) + frames).zipWithNext().maxOf { (one, next) -> distance(one, next) }
        assertTrue(steepest < whole / 2, "the sky of the new reading jumps in: $steepest of $whole in one frame")
    }

    @Test
    fun aNewReadingOfTheSameWeatherKeepsTheCloudsUntilItsOwnAreBakedThenFadesToThem() = runComposeUiTest {
        val bakes = HeldBakes()
        val weather = mutableStateOf<WeatherNow?>(Cloudy)
        val before = settledSky(weather, bakes)
        val first = bakes.count
        bakes.hold()
        weather.value = Cloudy.copy(windKmh = 45.0, windDirDeg = 270.0)
        awaitBakes { bakes.count > first }
        mainClock.advanceTimeBy(SLOW_BAKE_MS)
        assertEquals(0L, distance(before, pixels()), "the sky changes before the clouds of the new reading are baked")
        bakes.releaseAndAwait()
        assertFadesInFrom(before)
    }

    @Test
    fun aSecondReadingDuringTheWaitKeepsTheCloudsUntilItsOwnAreBaked() = runComposeUiTest {
        val bakes = HeldBakes()
        val weather = mutableStateOf<WeatherNow?>(Cloudy)
        val before = settledSky(weather, bakes)
        val first = bakes.count
        bakes.hold()
        weather.value = Cloudy.copy(windKmh = 45.0, windDirDeg = 270.0)
        awaitBakes { bakes.count > first }
        mainClock.advanceTimeBy(SECOND_READING_MS)
        weather.value = Cloudy.copy(windKmh = 70.0, windDirDeg = 270.0)
        mainClock.advanceTimeBy(SLOW_BAKE_MS)
        assertEquals(0L, distance(before, pixels()), "the sky changes before the clouds of the second reading are baked")
        bakes.releaseAndAwait()
        assertFadesInFrom(before)
    }

    @Test
    fun aTemperatureThatChangesTheToneFadesTheSkyToIt() = runComposeUiTest {
        val weather = mutableStateOf<WeatherNow?>(Cloudy)
        showSky(weather, CloudSprites(inline = true), still = true)
        val before = pixels()
        weather.value = Cloudy.copy(tempC = 30.0)
        assertFadesInFrom(before)
    }

    @Test
    fun aCloudShareThatBarelyMovesBakesNothingNew() = runComposeUiTest {
        val bakes = HeldBakes()
        val weather = mutableStateOf<WeatherNow?>(Cloudy.copy(cloudPct = 41))
        settledSky(weather, bakes)
        val first = bakes.count
        weather.value = Cloudy.copy(cloudPct = 42)
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(first, bakes.count, "one more percent of cloud bakes new sprites")
    }

    @Test
    fun aNewReadingThatDrawsTheSameDoesNotPulseTheSky() = runComposeUiTest {
        val hot = Cloudy.copy(tempC = 35.0)
        val weather = mutableStateOf<WeatherNow?>(hot)
        showSky(weather, CloudSprites(inline = true), still = true)
        val before = pixels()
        weather.value = hot.copy(tempC = 38.0, visibilityHm = 500)
        repeat(FADE_FRAMES) {
            mainClock.advanceTimeByFrame()
            val step = largestStep(before, pixels())
            assertTrue(step <= ROUNDING_STEP, "frame $it of the fade is off the unchanged sky by $step")
        }
    }

    @Test
    fun aFirstSkyWithAReadingWaitsForEveryCloudLayer() = runComposeUiTest {
        val gate = CompletableDeferred<Unit>()
        val bakes = AtomicInteger()
        val sprites = CloudSprites(inline = false) { key ->
            if (bakes.getAndIncrement() > 0) gate.await()
            bakeSprite(key)
        }
        showSky(mutableStateOf(Cloudy), sprites)
        awaitBakes { bakes.get() > 1 }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertTrue(isFlat(), "a first sky with a reading shows a cloud layer before the rest")
        gate.complete(Unit)
    }

    @Test
    fun aWeatherTileWithoutReadingsSaysItsNameInsteadOfAnInvisibleDash() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalCloudSprites provides CloudSprites(inline = true), LocalNow provides mutableStateOf(Now)) {
                MaterialTheme {
                    BoxWithConstraints(Modifier.size(176.dp)) {
                        SkyTile(Widget(place = Place(cols = 2, rows = 2), forms = listOf(Form.FORM_SKY), weather = WeatherTile()), null, null, 0)
                    }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("Weather").assertExists()
    }

    @Test
    fun cloudsAppearTogetherInsteadOfOneLayerAtATimeAsTheyBake() = runComposeUiTest {
        val gate = CompletableDeferred<Unit>()
        val bakes = AtomicInteger()
        val baked = AtomicInteger()
        val sprites = CloudSprites(inline = false) { key ->
            if (bakes.getAndIncrement() > 0) gate.await()
            bakeSprite(key).also { baked.incrementAndGet() }
        }
        val weather = mutableStateOf<WeatherNow?>(null)
        showSky(weather, sprites)
        weather.value = Cloudy
        awaitBakes { baked.get() > 0 }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertTrue(bakes.get() > 1, "the cloudy sky has a single cloud layer, the test needs several")
        assertTrue(isFlat(), "the first baked cloud layer shows before the rest")
        gate.complete(Unit)
        awaitBakes { baked.get() == bakes.get() }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertFalse(isFlat(), "the clouds never show once every layer is baked")
    }
}
