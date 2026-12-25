package app.fresence.desktop.snapshot

import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.card.geometry.Place
import app.fresence.card.tile.WidgetKind
import app.fresence.desktop.audit.flightEntry
import app.fresence.desktop.audit.tile
import app.fresence.ui.editor.FlightLookup
import app.fresence.ui.editor.PanelActions
import app.fresence.ui.editor.PanelContent
import app.fresence.ui.editor.widgetPanel
import fresence.content.v1.FlightTile
import kotlinx.datetime.LocalDate
import org.junit.Rule
import kotlin.test.Test

private const val PHONE_WIDTH = 360
private const val FORM_HEIGHT = 620

private val Airports = setOf("SVO", "LED", "JFK")

private val Lookup = FlightLookup(
    callsign = { number -> number.takeIf { it.startsWith("SU") }?.let { "AFL" + it.drop(2) } },
    airport = { it in Airports },
)

@OptIn(ExperimentalTestApi::class)
class FlightFormSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    @Test
    @Snapshot("flight-tile#flight-entry")
    fun emptyForm() = form(flightEntry())

    @Test
    @Snapshot("flight-tile#flight-entry/known-airline")
    fun filledForm() = form(flightEntry("SU1234", "AFL1234", LocalDate(2026, 11, 12), "SVO", "LED"))

    @Test
    @Snapshot("flight-tile#flight-entry/unknown-airline")
    fun unknownAirline() = form(flightEntry("XX99", "", LocalDate(2026, 11, 12), "SVO", "LED"))

    @Test
    @Snapshot("flight-tile#flight-entry")
    fun unknownAirport() = form(flightEntry("SU1234", "AFL1234", LocalDate(2026, 11, 12), "SVO", "QQQ"))

    private fun form(entry: FlightTile) = rule.screen(
        PHONE_WIDTH,
        FORM_HEIGHT,
        dark = true,
        make = { entry },
        check = TextsLaidOut,
    ) { start ->
        var widget by remember { mutableStateOf(tile(WidgetKind.FLIGHT, Place(col = 0, row = 0, cols = 2, rows = 1), flight = start)) }
        LazyColumn {
            widgetPanel(
                widget = widget,
                content = PanelContent(flights = Lookup),
                actions = PanelActions(onChange = { widget = it }),
                tile = "tile",
            )
        }
    }
}
