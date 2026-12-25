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
import app.fresence.card.sky.CloudSprites
import app.fresence.card.sky.LocalCloudSprites
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.WeatherSky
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
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private val Now = Instant.parse("2026-09-30T09:00:00Z")
private val Cloudy = WeatherNow("London", WeatherCondition.WEATHER_CONDITION_CLOUDS, 12.0, cloudPct = 90, sunrise = Now - 4.hours, sunset = Now + 8.hours)
private const val SETTLE_MS = 2_000L
private const val FLAT_CHANNEL_SPREAD = 3
private const val BAKE_TIMEOUT_MS = 5_000L

@OptIn(ExperimentalTestApi::class)
class SkyRevealTest {
    private fun ComposeUiTest.showSky(weather: MutableState<WeatherNow?>, sprites: CloudSprites) {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalCloudSprites provides sprites, LocalNow provides mutableStateOf(Now)) {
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
