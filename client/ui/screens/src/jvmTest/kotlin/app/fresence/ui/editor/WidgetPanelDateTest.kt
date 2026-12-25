package app.fresence.ui.editor

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import app.fresence.model.toInstant
import app.fresence.model.toWire
import app.fresence.ui.app.TileTime
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.content.v1.TimeMode
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class WidgetPanelDateTest {
    @Test
    fun pickingADayStoresLocalMidnightAndKeepsTheLabelAndTimeMode() = runComposeUiTest {
        val zone = TimeZone.currentSystemDefault()
        val initial = LocalDate(2026, 10, 15).atStartOfDayIn(zone)
        val widget = mutableStateOf(
            WireWidget(
                measure = MeasureTile(at = initial.toWire(), time_mode = TimeMode.TIME_MODE_UNTIL),
                forms = listOf(Form.FORM_TIMER),
                label = "Holiday",
            ).at(0, 0, 2, 1),
        )
        setContent {
            val runner = rememberRunner(rememberCoroutineScope())
            TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner, zone = zone) {
                MaterialTheme {
                    LazyColumn { widgetPanel(widget.value, PanelContent(), PanelActions(onChange = { widget.value = it }), tile = "tile") }
                }
            }
        }
        onNodeWithText("Until").assertExists()
        onNodeWithText("Since").assertExists()
        onNodeWithText("15 Oct 2026").performClick()
        onNodeWithContentDescription("Switch to text input mode").performClick()
        onNode(hasSetTextAction() and hasText("Date")).performTextReplacement("10202026")
        onNodeWithText("Done").performClick()
        assertEquals(LocalDate(2026, 10, 20).atStartOfDayIn(zone), widget.value.measure?.at?.toInstant())
        assertEquals("Holiday", widget.value.label)
        assertEquals(TimeMode.TIME_MODE_UNTIL, widget.value.measure?.time_mode)
        onNode(hasSetTextAction() and hasText("Holiday")).performTextReplacement("")
        assertEquals("", widget.value.label)
        onNode(hasSetTextAction() and hasText("")).performTextReplacement("Our long holiday label")
        assertEquals("Our long holiday label", widget.value.label)
    }

    @Test
    fun aDatePanelHasNoAutoModeNoMissingDataChoiceAndNoSeparateIconRow() = runComposeUiTest {
        val widget = mutableStateOf(
            WireWidget(
                measure = MeasureTile(at = Instant.parse("2026-10-15T00:00:00Z").toWire()),
                forms = listOf(Form.FORM_TIMER),
            ).at(0, 0, 2, 1),
        )
        setContent {
            val runner = rememberRunner(rememberCoroutineScope())
            TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner, zone = TimeZone.UTC) {
                MaterialTheme { LazyColumn { widgetPanel(widget.value, PanelContent(), PanelActions(onChange = { widget.value = it }), tile = "tile") } }
            }
        }
        onNodeWithText("Until").assertIsOn()
        onNodeWithText("Auto").assertDoesNotExist()
        onNodeWithText("Time").assertDoesNotExist()
        onNodeWithText("When there is no data").assertDoesNotExist()
        onNodeWithText("Icon").assertDoesNotExist()
        onNodeWithContentDescription("Icon").assertExists()
        onNodeWithText("Since").performClick()
        assertEquals(TimeMode.TIME_MODE_SINCE, widget.value.measure?.time_mode)
    }
}
