package app.fresence.ui.feedback

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.resolveCard
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.layer.OverlayLayers
import app.fresence.ui.platform.AccelerometerSample
import app.fresence.ui.platform.ShakeToReport
import app.fresence.ui.platform.ShakeTrigger
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.Notices
import fresence.content.v1.Card
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SeasonKind
import fresence.content.v1.SeasonTile
import fresence.content.v1.Widget
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.time.Instant

private val Christmas = Instant.parse("2026-12-25T12:00:00Z")
private val OFF_SCREEN = 2_000.dp
private const val VISIBILITY_MS = 2_000L
private const val SAMPLE_MS = 20L
private const val SHAKE_SAMPLES = 50
private const val SHAKE_ACCELERATION = 30f

@OptIn(ExperimentalTestApi::class)
class ShakeOverGlobeTest : MainClockTest() {
    private val accelerometer = MutableSharedFlow<AccelerometerSample>(extraBufferCapacity = SHAKE_SAMPLES)
    private val scrolledAway = mutableStateOf(false)
    private var shakenAtMs = 0L

    private val platform = object : BarePlatform() {
        override val shakeToReport = object : ShakeToReport {
            override val enabled = MutableStateFlow(true)
            override val trigger = ShakeTrigger.Device { accelerometer }

            override fun set(enabled: Boolean) = Unit
        }
    }

    private fun ComposeUiTest.showGlobe(): FeedbackState {
        val feedback = FeedbackState(SampleAgent(DemoClock()), null, "test")
        val globe = Widget(
            season = SeasonTile(SeasonKind.SEASON_KIND_NEW_YEAR, 2027),
            forms = listOf(Form.FORM_GLOBE),
            place = Place(col = 0, row = 0, cols = 2, rows = 2),
        )
        val view = resolveCard(Card(layout = Layout(detail = listOf(globe))), emptySet(), emptyMap(), Christmas).detail
        mainClock.autoAdvance = false
        setContent {
            DisposableEffect(feedback) { onDispose { feedback.close() } }
            val notices = remember { Notices() }
            WithRunner {
                CompositionLocalProvider(LocalNow provides mutableStateOf(Christmas), LocalZone provides TimeZone.UTC) {
                    MaterialTheme {
                        ReportLayer(feedback, platform, onReports = {}, overlays = OverlayLayers(notices)) {
                            Box(Modifier.offset(y = if (scrolledAway.value) OFF_SCREEN else 0.dp).width(360.dp)) {
                                CardGrid(view, GridKind.DETAIL, null, null)
                            }
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(VISIBILITY_MS)
        return feedback
    }

    private fun ComposeUiTest.shakePhone() {
        repeat(SHAKE_SAMPLES) {
            shakenAtMs += SAMPLE_MS
            val x = if (it % 2 == 0) SHAKE_ACCELERATION else -SHAKE_ACCELERATION
            accelerometer.tryEmit(AccelerometerSample(shakenAtMs, x, 0f, 0f))
            mainClock.advanceTimeBy(SAMPLE_MS)
        }
        mainClock.advanceTimeBy(VISIBILITY_MS)
    }

    @Test
    fun shakingTheSnowGlobeDoesNotOpenTheReport() = runOnMainClock {
        val feedback = showGlobe()

        shakePhone()

        assertNull(feedback.ui.value.request)
    }

    @Test
    fun aShakeWithTheGlobeScrolledAwayOpensTheReport() = runOnMainClock {
        val feedback = showGlobe()
        scrolledAway.value = true
        mainClock.advanceTimeBy(VISIBILITY_MS)

        shakePhone()

        assertNotNull(feedback.ui.value.request)
    }
}
