package app.fresence.card.tile

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.fresence.card.sky.at
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.toWire
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.content.v1.Place
import fresence.content.v1.TimeMode
import fresence.content.v1.Widget
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.atStartOfDayIn
import java.util.Locale
import kotlin.test.Test
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class DateTileTest {
    private val zone = TimeZone.of("America/New_York")
    private val noon = Instant.parse("2026-02-20T17:00:00Z")
    private val probation = "Until the end of the probation period"

    private fun shows(date: LocalDate, mode: TimeMode, text: String, label: String = "", rows: Int = 1, present: Boolean = true) = runComposeUiTest {
        val widget = Widget(
            place = Place(cols = 2, rows = rows),
            forms = listOf(Form.FORM_TIMER),
            label = label,
            measure = MeasureTile(at = date.atStartOfDayIn(zone).toWire(), time_mode = mode),
        )
        setContent {
            CompositionLocalProvider(LocalNow provides mutableStateOf(noon), LocalZone provides zone) {
                MaterialTheme {
                    BoxWithConstraints(Modifier.size(180.dp, 84.dp * rows)) { ValueTile(WidgetView(widget, WidgetState.Absent, null), Color.LightGray) }
                }
            }
        }
        if (present) onNodeWithText(text).assertExists() else onNodeWithText(text).assertDoesNotExist()
    }

    @Test
    fun aDateThirtyCalendarDaysAwayReadsThirtyAtNoonAcrossTheClockChange() = shows(LocalDate(2026, 3, 22), TimeMode.TIME_MODE_UNTIL, "30")

    @Test
    fun tomorrowReadsOneAtNoon() = shows(LocalDate(2026, 2, 21), TimeMode.TIME_MODE_UNTIL, "1")

    @Test
    fun aPassedDateInUntilModeCountsTheDaysSince() = shows(LocalDate(2026, 2, 17), TimeMode.TIME_MODE_UNTIL, "3")

    @Test
    fun theDateItselfReadsToday() = shows(LocalDate(2026, 2, 20), TimeMode.TIME_MODE_UNTIL, "Today")

    @Test
    fun aDateAheadSaysTheDaysAreLeftOnATallTile() = shows(LocalDate(2026, 3, 22), TimeMode.TIME_MODE_UNTIL, "days left", rows = 2)

    @Test
    fun aDateAheadSaysDaysOnARow() = shows(LocalDate(2026, 3, 22), TimeMode.TIME_MODE_UNTIL, "days")

    @Test
    fun aPassedSinceDateNamesItsStart() = shows(LocalDate(2026, 2, 17), TimeMode.TIME_MODE_SINCE, "since 17 Feb")

    @Test
    fun aPassedDateSaysTheDaysAreAgo() = shows(LocalDate(2026, 2, 17), TimeMode.TIME_MODE_UNTIL, "days ago")

    @Test
    fun aLongNameDropsOffASmallTileInsteadOfBeingCut() {
        shows(LocalDate(2026, 3, 22), TimeMode.TIME_MODE_UNTIL, probation, label = probation, present = false)
        shows(LocalDate(2026, 3, 22), TimeMode.TIME_MODE_UNTIL, "30", label = probation)
    }

    @Test
    fun aDateOfAnotherYearNamesTheYearInTheOrderOfTheLanguage() {
        val previous = Locale.getDefault()
        try {
            Locale.setDefault(Locale.ENGLISH)
            shows(LocalDate(2027, 3, 2), TimeMode.TIME_MODE_UNTIL, "until 2\u00A0Mar\u00A02027")
            Locale.setDefault(Locale.forLanguageTag("ru"))
            shows(LocalDate(2027, 3, 2), TimeMode.TIME_MODE_UNTIL, "до 2\u00A0мар\u00A02027")
        } finally {
            Locale.setDefault(previous)
        }
    }

    @Test
    fun aCountdownOfOneDayAndOneHourNamesThemInTheSingular() = runComposeUiTest {
        val widget = Widget(
            place = Place(cols = 2, rows = 2),
            forms = listOf(Form.FORM_CLOCK),
            measure = MeasureTile(time_mode = TimeMode.TIME_MODE_UNTIL),
        )
        setContent {
            CompositionLocalProvider(LocalNow provides mutableStateOf(noon), LocalZone provides zone) {
                MaterialTheme {
                    BoxWithConstraints(Modifier.size(360.dp, 360.dp)) { HeartCount(widget, noon + 25.hours + 2.minutes) }
                }
            }
        }
        onNodeWithText("day").assertExists()
        onNodeWithText("hour").assertExists()
    }

    @Test
    fun anUnnamedDateTileSaysUntilItsDate() = shows(LocalDate(2026, 3, 22), TimeMode.TIME_MODE_UNTIL, "until 22 Mar")
}
