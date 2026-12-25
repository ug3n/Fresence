package app.fresence.card.tile

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Battery
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Fallback
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Load
import fresence.content.v1.MeasureTile
import fresence.content.v1.Place
import fresence.content.v1.Steps
import fresence.content.v1.TextValue
import fresence.content.v1.Uptime
import fresence.content.v1.Value
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class ValueTileViewTest {
    private val now = Instant.parse("2026-11-08T12:00:00Z")
    private val laptop = DeviceId("laptop".encodeUtf8())

    private fun wire(at: Instant) = com.squareup.wire.Instant.ofEpochSecond(at.epochSeconds, 0)

    private fun element(id: String, observed: Instant, body: Element) =
        body.copy(id = id, observed_at = wire(observed), valid_for = com.squareup.wire.Duration.ofSeconds(3600, 0))

    private fun view(source: String, form: Form, cols: Int, rows: Int, elements: Map<ElementId, Element>, label: String = "", icon: String = ""): WidgetView {
        val widget = Widget(
            place = Place(cols = cols, rows = rows),
            forms = listOf(form),
            measure = MeasureTile(ref = ElementRef(element = source)),
            label = label,
            icon = icon,
        )
        val card = Card(
            devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
            layout = Layout(detail = listOf(widget)),
        )
        return resolveCard(card, setOf(laptop), mapOf(laptop to elements), now).detail.single()
    }

    private fun show(view: WidgetView, width: Int, height: Int, text: String, substring: Boolean = false) = runComposeUiTest {
        setContent {
            TileTime(now) {
                MaterialTheme { BoxWithConstraints(Modifier.size(width.dp, height.dp)) { ValueTile(view, Color.Transparent) } }
            }
        }
        onNodeWithText(text, substring = substring).assertExists()
    }

    private fun battery(observed: Instant) = mapOf(ElementId("battery") to element("battery", observed, Element(battery = Battery(level = 0.81f))))

    private fun cpu(observed: Instant) =
        mapOf(ElementId("cpu") to element("cpu", observed, Element(load = Load(fraction = 0.23f, per_core = listOf(0.1f, 0.4f, 0.2f, 0.2f)))))

    private fun steps(observed: Instant) = mapOf(
        ElementId("steps") to element("steps", observed, Element(steps = Steps(count = 6240, goal = 10_000, per_hour = listOf(0, 0, 120, 900, 2000, 3220)))),
    )

    private fun command(observed: Instant) = mapOf(
        ElementId("cmd_ping") to element("cmd_ping", observed, Element(value_ = Value(text = TextValue(text = "42 ms")))),
    )

    private fun uptime(since: Instant) = mapOf(
        ElementId("uptime") to element("uptime", now, Element(uptime = Uptime(since = wire(since)))),
    )

    @Test
    fun anUptimeTextTileReadsHoursAndMinutesSinceBoot() {
        show(view("uptime", Form.FORM_TEXT, 2, 1, uptime(now - 5.hours - 12.minutes)), 140, 64, "5\u00A0h 12\u00A0m", substring = true)
    }

    @Test
    fun anUptimeTextTileReadsDaysOnceItPassesADay() {
        show(view("uptime", Form.FORM_TEXT, 2, 1, uptime(now - 3.days - 4.hours)), 140, 64, "3\u00A0d 4\u00A0h", substring = true)
    }

    @Test
    fun aFreshBatteryShowsItsPercent() {
        val fresh = view("battery", Form.FORM_NUMBER, 2, 1, battery(now))

        assertFalse(assertIs<WidgetState.Shown>(fresh.state).offline)
        show(fresh, 140, 64, "81%")
    }

    @Test
    fun aStaleBatteryKeepsTheLastLevelOffline() {
        val stale = view("battery", Form.FORM_NUMBER, 2, 1, battery(now - 2.hours))

        assertTrue(assertIs<WidgetState.Shown>(stale.state).offline)
        show(stale, 140, 64, "81%")
    }

    @Test
    fun aFreshLoadShowsItsPercentAndCores() {
        val fresh = view("cpu", Form.FORM_RING, 2, 1, cpu(now))

        assertFalse(assertIs<WidgetState.Shown>(fresh.state).offline)
        show(fresh, 140, 64, "23%")
        show(fresh, 140, 64, "4 cores")
    }

    @Test
    fun aStaleLoadKeepsTheLastReadingOffline() {
        val stale = view("cpu", Form.FORM_RING, 2, 1, cpu(now - 2.hours))

        assertTrue(assertIs<WidgetState.Shown>(stale.state).offline)
        show(stale, 140, 64, "23%")
    }

    @Test
    fun aFreshStepsCountShowsWithThousands() {
        val fresh = view("steps", Form.FORM_RING, 2, 2, steps(now))

        assertFalse(assertIs<WidgetState.Shown>(fresh.state).offline)
        show(fresh, 140, 140, "6,240")
    }

    @Test
    fun aStaleStepsCountKeepsTheLastCountOffline() {
        val stale = view("steps", Form.FORM_RING, 2, 2, steps(now - 2.hours))

        assertTrue(assertIs<WidgetState.Shown>(stale.state).offline)
        show(stale, 140, 140, "6,240")
    }

    @Test
    fun aCommandValueShowsItsText() {
        val fresh = view("cmd_ping", Form.FORM_TEXT, 2, 1, command(now))

        assertFalse(assertIs<WidgetState.Shown>(fresh.state).offline)
        show(fresh, 140, 64, "42 ms")
    }

    @Test
    fun aStaleCommandValueKeepsTheLastTextOffline() {
        val stale = view("cmd_ping", Form.FORM_TEXT, 2, 1, command(now - 2.hours))

        assertTrue(assertIs<WidgetState.Shown>(stale.state).offline)
        show(stale, 140, 64, "42 ms")
    }

    @Test
    fun anAbsentStepsTileShowsItsNameInsteadOfTheMissingMark() = runComposeUiTest {
        val absent = view("steps", Form.FORM_RING, 1, 1, emptyMap())

        assertEquals(WidgetState.Absent, absent.state)
        setContent {
            TileTime(now) {
                MaterialTheme { BoxWithConstraints(Modifier.size(70.dp, 70.dp)) { ValueTile(absent, Color.Transparent) } }
            }
        }
        onNodeWithText("-").assertDoesNotExist()
        onAllNodes(hasText("Steps") or hasText("Шаги")).assertCountEquals(1)
    }

    @Test
    fun anAbsentElementShowsTheMissingMark() {
        for ((source, form) in listOf("battery" to Form.FORM_NUMBER, "cpu" to Form.FORM_RING, "cmd_ping" to Form.FORM_TEXT)) {
            val absent = view(source, form, 2, 1, emptyMap())

            assertEquals(WidgetState.Absent, absent.state, source)
            show(absent, 140, 64, "-")
        }
    }

    @Test
    fun aKindThisClientDoesNotKnowShowsItsFallbackText() = runComposeUiTest {
        val unknown = Widget(place = Place(cols = 4, rows = 1), fallback = Fallback(label = "Pulse", text = "72 bpm"))
        val card = Card(
            devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
            layout = Layout(detail = listOf(unknown)),
        )
        val view = resolveCard(card, setOf(laptop), emptyMap(), now).detail.single()
        assertIs<WidgetState.Unknown>(view.state)
        setContent { TileTime(now) { MaterialTheme { WidgetTile(view, null, null, false, Modifier.size(280.dp, 64.dp)) } } }
        onNodeWithText("72 bpm").assertExists()
        onNodeWithText("Pulse").assertExists()
    }

    @Test
    fun aLongTileNameGivesWayToTheSourceNameInsteadOfAnEllipsis() = runComposeUiTest {
        val long = "Long name ".repeat(22).trim()
        val named = view("cmd_ping", Form.FORM_TEXT, 2, 1, command(now), label = long, icon = "speed")
        setContent {
            TileTime(now) {
                MaterialTheme { BoxWithConstraints(Modifier.size(140.dp, 64.dp)) { ValueTile(named, Color.Transparent) } }
            }
        }
        onNodeWithText("cmd_ping").assertExists()
        onNodeWithText("42 ms").assertExists()
        onAllNodes(hasText("Long name", substring = true)).assertCountEquals(0)
    }
}
