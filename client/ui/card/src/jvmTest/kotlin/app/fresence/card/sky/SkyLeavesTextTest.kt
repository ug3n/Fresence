package app.fresence.card.sky

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.SkyTile
import app.fresence.card.tile.cols
import app.fresence.card.tile.forms
import app.fresence.card.tile.rows
import app.fresence.uikit.LocalNow
import app.fresence.uikit.captureToImage
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Form
import fresence.content.v1.Place
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val FRAME_MS = 67L
private const val SAMPLES = 45
private const val SAMPLE_EVERY = 8
private const val TEXT_PX = 2f

@OptIn(ExperimentalTestApi::class)
class SkyLeavesTextTest {
    private fun weatherAt(now: Instant) = WeatherNow(
        place = "London", condition = WeatherCondition.WEATHER_CONDITION_PARTLY, tempC = 12.0, windKmh = 30.0, windDirDeg = 270.0, gustKmh = 80.0,
        cloudPct = 60, cloudLowPct = 30, sunrise = now - 4.hours, sunset = now + 7.hours,
    )

    private fun textPixels(now: Instant): List<List<Int>> {
        val frames = ArrayList<List<Int>>()
        runComposeUiTest(testTimeout = 10.minutes) {
            mainClock.autoAdvance = false
            setContent {
                CompositionLocalProvider(
                    LocalCloudSprites provides CloudSprites(inline = true),
                    LocalNow provides mutableStateOf(now),
                    androidx.compose.ui.platform.LocalDensity provides Density(TEXT_PX),
                    LocalContentColor provides lightColorScheme().onSurface,
                ) {
                    MaterialTheme(colorScheme = lightColorScheme()) {
                        Column(Modifier.background(lightColorScheme().surfaceContainerHigh), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf(1, 2).forEach { rows ->
                                BoxWithConstraints(Modifier.size(360.dp, if (rows == 1) 88.dp else 176.dp)) {
                                    val widget = Widget(place = Place(cols = 4, rows = rows), forms = listOf(Form.FORM_SKY), weather = WeatherTile())
                                    SkyTile(widget, weatherAt(now), null, 0)
                                }
                            }
                        }
                    }
                }
            }
            mainClock.advanceTimeBy(2_000L)
            val boxes = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map { it.boundsInRoot }
            repeat(SAMPLES) {
                mainClock.advanceTimeBy(FRAME_MS * SAMPLE_EVERY)
                val shot: ImageBitmap = onRoot().captureToImage()
                frames += boxes.flatMap { r ->
                    val buf = IntArray(r.width.toInt() * r.height.toInt())
                    shot.readPixels(buf, r.left.toInt(), r.top.toInt(), r.width.toInt(), r.height.toInt())
                    buf.toList()
                }
            }
        }
        return frames
    }

    @Test
    fun noLeafShowsBehindTheTextOfAWeatherTileAt4x1And4x2() {
        val autumn = textPixels(Instant.parse("2026-10-15T10:00:00Z"))
        val summer = textPixels(Instant.parse("2026-07-15T10:00:00Z"))
        val behind = autumn.indices.filter { autumn[it] != summer[it] }
        assertEquals(emptyList(), behind, "frames with leaf ink inside the text boxes, every ${FRAME_MS * SAMPLE_EVERY} ms")
    }
}
