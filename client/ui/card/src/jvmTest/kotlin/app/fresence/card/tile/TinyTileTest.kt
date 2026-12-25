package app.fresence.card.tile

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.builtin.assertAlike
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.uikit.LocalNow
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.AirTile
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.Place
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.time.Instant

private const val PHONE_DENSITY = 2.75f
private val Now = Instant.parse("2026-11-10T12:00:00Z")
private val Heights = listOf(0, 1, 4, 8, 12, 16, 24, 40)

@OptIn(ExperimentalTestApi::class)
class TinyTileTest {
    private fun drawnAt(widget: Widget, width: Int, height: Int) = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            CompositionLocalProvider(LocalDensity provides Density(PHONE_DENSITY), LocalNow provides mutableStateOf(Now)) {
                MaterialTheme(typography = fresenceTypography()) {
                    Box(Modifier.requiredSize(width.dp, height.dp)) {
                        WidgetTile(WidgetView(widget, WidgetState.Absent, null), null, null, dimmed = false, Modifier.requiredSize(width.dp, height.dp))
                    }
                }
            }
        }
        mainClock.advanceTimeBy(500L)
    }

    @Test
    fun aWideAirTileSqueezedToAFewDpDoesNotCrashOnANegativePadding() {
        val widget = Widget(place = Place(cols = 2, rows = 1), air = AirTile(ref = ElementRef(element = "air")))
        Heights.forEach { drawnAt(widget, 420, it) }
    }

    @Test
    fun aWideWeatherTileSqueezedToAFewDpDoesNotCrashOnANegativePadding() {
        val widget = Widget(place = Place(cols = 2, rows = 1), forms = listOf(Form.FORM_TEMP), weather = WeatherTile(ref = ElementRef(element = "weather")))
        Heights.forEach { drawnAt(widget, 420, it) }
    }

    @Test
    fun theBatteryTileOfOneDeviceAndItsSceneLookAlike() = runComposeUiTest { assertAlike("battery one", tolerance = 24) }

    @Test
    fun theBatteryTileOfSeveralDevicesAndItsSceneLookAlike() = runComposeUiTest { assertAlike("battery list", tolerance = 56) }

    @Test
    fun theMusicTileAndItsSceneLookAlike() = runComposeUiTest { assertAlike("music", tolerance = 24, sizes = listOf(1 to 1, 2 to 1)) }

    @Test
    fun theRecordTileAndItsSceneLookAlike() = runComposeUiTest {
        assertAlike("record", tolerance = 52, sizes = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1))
    }

    @Test
    fun aRingMeterSqueezedToNoDiameterDoesNotCrashOnAZeroWavelength() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            MaterialTheme {
                RingMeter({ 0.5f }, wavy = false, diameter = 0.dp, strokeWidth = 4.dp)
            }
        }
        mainClock.advanceTimeBy(500L)
    }
}
