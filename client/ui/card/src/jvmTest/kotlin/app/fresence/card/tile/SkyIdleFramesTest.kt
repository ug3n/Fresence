package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalAnimationLimit
import app.fresence.card.motion.LocalLivePaused
import app.fresence.card.sky.CloudSprites
import app.fresence.card.sky.LocalCloudSprites
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.WeatherSky
import app.fresence.uikit.LocalNow
import app.fresence.uikit.captureToImage
import app.fresence.uikit.framesRequested
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.WeatherCondition
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val WINDOW_MS = 3_000L
private const val VISIBILITY_MS = 2_000L
private val Now = Instant.parse("2026-09-30T09:00:00Z")
private val Limit = 15.seconds

@OptIn(ExperimentalTestApi::class)
class SkyIdleFramesTest {
    private fun ComposeUiTest.showSky(limit: Duration?, moving: () -> Boolean = { false }) {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(
                LocalCloudSprites provides CloudSprites(inline = true),
                LocalAnimationLimit provides limit,
                LocalNow provides mutableStateOf(Now),
                LocalLivePaused provides moving,
            ) {
                MaterialTheme {
                    Box(Modifier.size(176.dp)) {
                        val weather = WeatherNow("London", WeatherCondition.WEATHER_CONDITION_PARTLY, 12.0, sunrise = Now - 4.hours, sunset = Now + 8.hours)
                        WeatherSky(weather, wide = false)
                    }
                }
            }
        }
        mainClock.advanceTimeBy(VISIBILITY_MS)
    }

    @Test
    fun aSkyRequestsFramesWhileItMoves() = runComposeUiTest {
        showSky(Limit)
        assertTrue(framesRequested(WINDOW_MS) > 0, "the sky does not move")
    }

    @Test
    fun aSkyHoldsItsFrameWhileItsSurfaceMovesAndGoesOnAfter() = runComposeUiTest {
        var moving = false
        showSky(Limit, moving = { moving })
        moving = true
        mainClock.advanceTimeBy(VISIBILITY_MS)
        val held = skyPixels()
        mainClock.advanceTimeBy(WINDOW_MS)
        assertTrue(held.contentEquals(skyPixels()), "the sky moves while its surface moves")
        moving = false
        mainClock.advanceTimeBy(WINDOW_MS)
        assertFalse(held.contentEquals(skyPixels()), "the sky does not move on after its surface rests")
    }

    private fun ComposeUiTest.skyPixels(): IntArray {
        val map = onRoot().captureToImage().toPixelMap()
        return IntArray(map.width * map.height) { map[it % map.width, it / map.width].toArgb() }
    }

    @Test
    fun aSkyOfNoAreaDrawsNothingInsteadOfFailingToMakeASurface() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalNow provides mutableStateOf(Now)) {
                MaterialTheme {
                    Box(Modifier.size(0.dp)) {
                        val weather = WeatherNow("London", WeatherCondition.WEATHER_CONDITION_PARTLY, 12.0, sunrise = Now - 4.hours, sunset = Now + 8.hours)
                        WeatherSky(weather, wide = false)
                    }
                }
            }
        }
        mainClock.advanceTimeBy(VISIBILITY_MS)
    }

    @Test
    fun aSkyKeepsMovingPastTheAnimationLimit() = runComposeUiTest {
        showSky(Limit)
        mainClock.advanceTimeBy((Limit + 2.seconds).inWholeMilliseconds)
        val past = skyPixels()
        assertTrue(framesRequested(WINDOW_MS) > 0, "the sky stops after the animation limit")
        assertFalse(past.contentEquals(skyPixels()), "the sky stands still after the animation limit")
    }
}
