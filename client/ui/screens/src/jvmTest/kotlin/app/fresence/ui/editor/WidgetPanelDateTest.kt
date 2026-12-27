package app.fresence.ui.editor

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextReplacement
import app.fresence.model.toInstant
import app.fresence.ui.app.TileTime
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.content.v1.TimeMode
import fresence.content.v1.Widget
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val Now = Instant.parse("2026-09-30T09:00:00Z")

@OptIn(ExperimentalTestApi::class)
class WidgetPanelDateTest {
    private val zone = TimeZone.currentSystemDefault()

    @Test
    fun pickingADayStoresTheDayAndKeepsTheLabel() = runComposeUiTest {
        val widget = datePanel(MeasureTile(day = LocalDate(2026, 10, 15).toString(), time_mode = TimeMode.TIME_MODE_UNTIL))
        pickDay("15 Oct 2026", "10202026")
        assertEquals("2026-10-20", widget.value.measure?.day)
        assertEquals("Holiday", widget.value.label)
        assertEquals(TimeMode.TIME_MODE_UNSPECIFIED, widget.value.measure?.time_mode)
        onNode(hasSetTextAction() and hasText("Holiday")).performTextReplacement("")
        assertEquals("", widget.value.label)
        onNode(hasSetTextAction() and hasText("")).performTextReplacement("Our long holiday label")
        assertEquals("Our long holiday label", widget.value.label)
    }

    @Test
    fun aTileCannotCountSinceADayThatHasNotCome() = runComposeUiTest {
        val widget = datePanel(MeasureTile(day = LocalDate(2026, 9, 10).toString(), time_mode = TimeMode.TIME_MODE_SINCE))
        onNodeWithText("Until").assertDoesNotExist()
        onNodeWithText("Since").assertDoesNotExist()
        pickDay("10 Sep 2026", "10202026")
        assertEquals(TimeMode.TIME_MODE_UNSPECIFIED, widget.value.measure?.time_mode)
        pickDay("20 Oct 2026", "09012026")
        assertEquals(TimeMode.TIME_MODE_UNSPECIFIED, widget.value.measure?.time_mode)
    }

    @Test
    fun aTimeIsAddedKeptThroughAnotherDayAndRemoved() = runComposeUiTest {
        val widget = datePanel(MeasureTile(day = LocalDate(2026, 10, 15).toString(), time_mode = TimeMode.TIME_MODE_UNTIL))
        onNodeWithText("Add time").performClick()
        onNodeWithText("Remove").assertDoesNotExist()
        onNodeWithText("Done").performClick()
        assertEquals(LocalDate(2026, 10, 15).atTime(12, 0).toInstant(zone), widget.value.measure?.at?.toInstant())
        pickDay("15 Oct 2026", "10202026")
        assertEquals(LocalDate(2026, 10, 20).atTime(12, 0).toInstant(zone), widget.value.measure?.at?.toInstant())
        onNodeWithText("12:00").performClick()
        onNodeWithText("Remove").performClick()
        assertEquals("2026-10-20", widget.value.measure?.day)
        onNodeWithText("Add time").assertExists()
    }

    @Test
    fun aDatePanelHasNoAutoModeNoMissingDataChoiceAndNoSeparateIconRow() = runComposeUiTest {
        datePanel(MeasureTile(day = LocalDate(2026, 10, 15).toString()))
        onNodeWithText("Auto").assertDoesNotExist()
        onNodeWithText("Time").assertDoesNotExist()
        onNodeWithText("When there is no data").assertDoesNotExist()
        onNodeWithText("Icon").assertDoesNotExist()
        onNodeWithContentDescription("Icon").assertExists()
    }

    private fun ComposeUiTest.datePanel(measure: MeasureTile): MutableState<Widget> {
        val widget = mutableStateOf(WireWidget(measure = measure, forms = listOf(Form.FORM_TIMER), label = "Holiday").at(0, 0, 2, 1))
        setContent {
            val runner = rememberRunner(rememberCoroutineScope())
            TileTime(Now, LocalRunner provides runner, zone = zone) {
                MaterialTheme { LazyColumn { widgetPanel(widget.value, PanelContent(), PanelActions(onChange = { widget.value = it }), tile = "tile") } }
            }
        }
        return widget
    }

    private fun ComposeUiTest.pickDay(shown: String, typed: String) {
        onNodeWithText(shown).performClick()
        onNodeWithContentDescription("Switch to text input mode").performClick()
        onNode(hasSetTextAction() and hasText("Date")).performTextReplacement(typed)
        onNodeWithText("Done").performClick()
    }
}
