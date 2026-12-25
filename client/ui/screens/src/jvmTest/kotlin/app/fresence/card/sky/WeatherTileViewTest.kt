package app.fresence.card.sky

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.WeatherTile
import app.fresence.card.tile.WidgetTile
import app.fresence.card.tile.cols
import app.fresence.card.tile.elements
import app.fresence.card.tile.forms
import app.fresence.card.tile.kind
import app.fresence.card.tile.label
import app.fresence.card.tile.rows
import app.fresence.card.tile.wire
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.ui.app.TileTime
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Fallback
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherHour
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class WeatherTileViewTest {
    private val now = Instant.parse("2026-11-08T12:30:00Z")
    private val laptop = DeviceId("laptop".encodeUtf8())

    private fun card(forms: List<Form>) = Card(
        devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
        layout = Layout(row = listOf(Widget(place = Place(cols = 2, rows = 1), forms = forms, weather = WeatherTile(ref = ElementRef(element = "weather"))))),
    )

    private fun wire(at: Instant) = com.squareup.wire.Instant.ofEpochSecond(at.epochSeconds, 0)

    private fun forecast(observed: Instant) = Element(
        id = "weather",
        observed_at = wire(observed),
        valid_for = com.squareup.wire.Duration.ofSeconds(3600, 0),
        weather = Weather(
            place = "Oslo",
            hours = listOf(
                WeatherHour(at = wire(now - 90.minutes), temp_c = 3f, condition = WeatherCondition.WEATHER_CONDITION_CLOUDS),
                WeatherHour(at = wire(now - 30.minutes), temp_c = 7f, condition = WeatherCondition.WEATHER_CONDITION_RAIN),
                WeatherHour(at = wire(now + 30.minutes), temp_c = 9f, condition = WeatherCondition.WEATHER_CONDITION_CLEAR),
            ),
        ),
    )

    private fun view(forms: List<Form>, elements: Map<ElementId, Element>) =
        resolveCard(card(forms), setOf(laptop), mapOf(laptop to elements), now).row.single()

    private fun show(view: WidgetView, check: androidx.compose.ui.test.ComposeUiTest.() -> Unit) = runComposeUiTest {
        setContent {
            TileTime(now) { MaterialTheme { BoxWithConstraints(Modifier.size(160.dp, 64.dp)) { WeatherTile(view, MaterialTheme.colorScheme.surface) } } }
        }
        check()
    }

    @Test
    fun aFreshForecastShowsTheHourMatchingTheClock() {
        val fresh = view(emptyList(), mapOf(ElementId("weather") to forecast(now)))

        assertTrue(!assertIs<WidgetState.Shown>(fresh.state).offline)
        show(fresh) {
            onNodeWithText("7°").assertExists()
            onNodeWithText("Oslo").assertExists()
        }
    }

    @Test
    fun aStaleForecastKeepsTheLastValuesOffline() {
        val stale = view(emptyList(), mapOf(ElementId("weather") to forecast(now - 3.hours)))

        assertTrue(assertIs<WidgetState.Shown>(stale.state).offline)
        show(stale) { onNodeWithText("7°").assertExists() }
    }

    @Test
    fun anAbsentForecastShowsTheTileNameAndNoMissingMark() {
        val absent = view(emptyList(), emptyMap())

        assertEquals(WidgetState.Absent, absent.state)
        show(absent) {
            onNodeWithText("Weather").assertExists()
            onNodeWithText("-").assertDoesNotExist()
        }
    }

    @Test
    fun theMoonFormNeedsNoForecast() {
        val moon = view(listOf(Form.FORM_MOON), emptyMap())

        show(moon) { onNodeWithText("-").assertDoesNotExist() }
    }

    @Test
    fun aKindThisClientDoesNotKnowShowsItsFallbackText() = runComposeUiTest {
        val unknown = Widget(place = Place(cols = 4, rows = 1), fallback = Fallback(label = "Pulse", text = "72 bpm"))
        val card = Card(
            devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
            layout = Layout(row = listOf(unknown)),
        )
        val view = resolveCard(card, setOf(laptop), emptyMap(), now).row.single()
        assertIs<WidgetState.Unknown>(view.state)
        setContent { TileTime(now) { MaterialTheme { WidgetTile(view, null, null, false, Modifier.size(280.dp, 64.dp)) } } }
        onNodeWithText("72 bpm").assertExists()
        onNodeWithText("Pulse").assertExists()
    }
}
