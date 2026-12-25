package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.ui.editor.PanelActions
import app.fresence.ui.editor.PanelContent
import app.fresence.ui.editor.widgetPanel
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.content.v1.Place
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 760
private const val SCALE = 2f
private const val SLOWDOWN = 3
private const val DURATION_MS = 4400
private const val RING_MS = 600
private const val CLOCK_MS = 2600

class LookFieldsMotionMockups {
    private val widget = mutableStateOf(measure(Form.FORM_CLOCK))

    private fun measure(form: Form) = Widget(measure = MeasureTile(), forms = listOf(form), place = Place(cols = 2, rows = 2))

    private fun scene() = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
        CompositionLocalProvider(
            LocalNow provides remember { mutableStateOf(DEMO_START) },
            LocalZone provides TimeZone.UTC,
            LocalRunner provides rememberRunner(rememberCoroutineScope()),
            LocalContentColor provides scheme.onSurface,
        ) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                Box(Modifier.fillMaxSize().background(scheme.surfaceContainerLow)) {
                    LazyColumn {
                        widgetPanel(
                            widget = widget.value,
                            content = PanelContent(),
                            actions = PanelActions(onChange = { widget.value = it }),
                            tile = "tile",
                        )
                    }
                }
            }
        }
    }

    private fun at(ms: Int) = measure(if (ms in RING_MS until CLOCK_MS) Form.FORM_RING else Form.FORM_CLOCK)

    private fun record(name: String, slowdown: Int) = scene().use { scene ->
        widget.value = measure(Form.FORM_CLOCK)
        scene.settle(waitMs = 500).close()
        saveVideo("look-fields/$name", scene, DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms -> widget.value = at(ms) }
    }

    @Test
    fun flow() {
        record("look", 1)
        record("look-slow", SLOWDOWN)
    }
}
