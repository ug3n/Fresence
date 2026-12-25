package app.fresence.ui.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.uikit.runDesktopComposeUiTest
import fresence.content.v1.ElementRef
import fresence.content.v1.Place
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val WINDOW_WIDTH = 1100
private const val SHORT_WINDOW_HEIGHT = 400
private const val DESKTOP_WINDOW_HEIGHT = 700
private const val SETTLE_MS = 1000L
private const val HELD_MS = 10_000L
private const val DEBUG_ROW = 52

@OptIn(ExperimentalTestApi::class)
class WeatherDemoSheetTest {
    private val now = Instant.parse("2026-11-08T12:30:00Z")
    private val widget = Widget(place = Place(cols = 2, rows = 2), weather = WeatherTile(ref = ElementRef(element = "weather")))

    private fun tileAndStepsFit(height: Int) = runDesktopComposeUiTest(WINDOW_WIDTH, height) {
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                WithRunner {
                    TileTime(remember { mutableStateOf(now) }) { WeatherDemoSheet(widget, onDismiss = {}) }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        val steps = onNode(hasTestTag(WEATHER_DEMO_STEPS_TAG)).fetchSemanticsNode().boundsInRoot
        assertTrue(steps.bottom <= height, "the step buttons end at ${steps.bottom} in a window $height px high")
        val tile = onNode(hasTestTag(WEATHER_DEMO_TILE_TAG)).fetchSemanticsNode().size
        assertEquals(tile.width, tile.height, "the 2x2 demo tile is ${tile.width} x ${tile.height} px in a window $height px high")
    }

    @Test
    fun aHeldDemoStaysOnTheRowItOpenedOn() = runDesktopComposeUiTest(WINDOW_WIDTH, DESKTOP_WINDOW_HEIGHT) {
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                WithRunner {
                    TileTime(remember { mutableStateOf(now) }) {
                        WeatherDemoSheet(widget, onDismiss = {}, start = WeatherDemoStart(DEBUG_ROW, hold = true))
                    }
                }
            }
        }
        mainClock.advanceTimeBy(HELD_MS)
        onNode(hasText("$DEBUG_ROW/", substring = true)).assertExists()
    }

    @Test
    fun theDemoTileKeepsItsShapeInADesktopWindow() = tileAndStepsFit(DESKTOP_WINDOW_HEIGHT)

    @Test
    fun theDemoTileKeepsItsShapeInAShortWindow() = tileAndStepsFit(SHORT_WINDOW_HEIGHT)
}
