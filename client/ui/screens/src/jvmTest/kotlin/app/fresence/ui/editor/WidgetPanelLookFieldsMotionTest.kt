package app.fresence.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.unit.dp
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.assertEases
import app.fresence.ui.app.heightsAfter
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.content.v1.WeatherTile
import kotlin.test.Test
import kotlin.time.Instant

private const val PANEL = "widget_panel"

@OptIn(ExperimentalTestApi::class)
class WidgetPanelLookFieldsMotionTest {
    private val widget = mutableStateOf(measureTile(Form.FORM_CLOCK))

    private fun measureTile(form: Form): WireWidget = WireWidget(measure = MeasureTile(), forms = listOf(form)).at(0, 0, 2, 2)

    private fun weatherTile(form: Form): WireWidget = WireWidget(weather = WeatherTile(), forms = listOf(form)).at(0, 0, 2, 2)

    private fun ComposeUiTest.panel() {
        setContent {
            val runner = rememberRunner(rememberCoroutineScope())
            TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                MaterialTheme {
                    Box(Modifier.width(360.dp).testTag(PANEL)) {
                        LazyColumn { widgetPanel(widget.value, PanelContent(), PanelActions(onChange = { widget.value = it }), tile = "tile") }
                    }
                }
            }
        }
    }

    @Test
    fun aLookChangeFoldsAndGrowsTheFieldsInsteadOfJumping() = runComposeUiTest {
        widget.value = weatherTile(Form.FORM_SKY)
        panel()
        onNodeWithContentDescription("Music").assertDoesNotExist()
        assertEases(heightsAfter(PANEL) { widget.value = weatherTile(Form.FORM_TEMP) })
        waitForIdle()
        onNodeWithContentDescription("Music").assertExists()
        assertEases(heightsAfter(PANEL) { widget.value = weatherTile(Form.FORM_SKY) })
        waitForIdle()
        onNodeWithContentDescription("Music").assertDoesNotExist()
    }
}
