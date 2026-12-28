package app.fresence.card.tile

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import app.fresence.model.DeviceId
import app.fresence.model.ElementId
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.ui.app.TileTime
import app.fresence.ui.editor.height
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Battery
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.ComputerTile
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Fallback
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Load
import fresence.content.v1.OnMissing
import fresence.content.v1.Place
import fresence.content.v1.SceneTile
import fresence.content.v1.Storage
import fresence.content.v1.TextTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

@OptIn(ExperimentalTestApi::class)
class DeviceTilesViewTest {
    private val now = Instant.parse("2026-11-08T12:00:00Z")
    private val pc = DeviceId("pc".encodeUtf8())
    private val stand = Fallback(label = "Stand-in", text = "Stand-in text")
    private val noLegendOrFallback = listOf("Stand-in", "Stand-in text", "Computer", "PC")

    private fun element(id: String, body: Element) = body.copy(
        id = id,
        observed_at = com.squareup.wire.Instant.ofEpochSecond(now.epochSeconds, 0),
        valid_for = com.squareup.wire.Duration.ofSeconds(3600, 0),
    )

    private fun view(widget: Widget, elements: Map<ElementId, Element> = emptyMap()): WidgetView {
        val card = Card(
            devices = listOf(Device(device_id = pc.bytes, name = "PC", kind = DeviceKind.DEVICE_KIND_DESKTOP)),
            layout = Layout(row = listOf(widget.copy(fallback = stand))),
        )
        return resolveCard(card, setOf(pc), mapOf(pc to elements), now).row.single()
    }

    private fun show(view: WidgetView, width: Int, height: Int, present: List<String>, absent: List<String> = listOf("Stand-in", "Stand-in text")) =
        runComposeUiTest {
            setContent { TileTime(now) { MaterialTheme { WidgetTile(view, null, null, false, Modifier.size(width.dp, height.dp)) } } }
            present.forEach { onNodeWithText(it).assertExists() }
            absent.forEach { onNodeWithText(it).assertDoesNotExist() }
        }

    @Test
    fun aBatteryWidgetDrawsTheChargeNotItsFallback() {
        val widget = Widget(place = Place(cols = 2, rows = 1), battery = BatteryTile(devices = listOf(pc.bytes)))
        show(view(widget, mapOf(ElementId("battery") to element("battery", Element(battery = Battery(level = 0.81f))))), 160, 72, listOf("81%"))
    }

    @Test
    fun aSquareBatteryKeepsItsGlyphAndPercentWithoutAName() {
        val widget = Widget(place = Place(cols = 1, rows = 1), battery = BatteryTile(devices = listOf(pc.bytes)))
        show(view(widget, mapOf(ElementId("battery") to element("battery", Element(battery = Battery(level = 0.81f))))), 80, 80, listOf("81%"), listOf("PC"))
    }

    @Test
    fun anUnnamedBatteryRowShowsItsKind() {
        val widget = Widget(place = Place(cols = 2, rows = 1), battery = BatteryTile(devices = listOf(pc.bytes)))
        val shown = view(widget, mapOf(ElementId("battery") to element("battery", Element(battery = Battery(level = 0.81f)))))
        val row = shown.batteries.single()
        show(
            shown.copy(batteries = listOf(row.copy(device = row.device.copy(kind = DeviceKind.DEVICE_KIND_TABLET, name = null)))),
            160,
            80,
            listOf("81%", "Tablet"),
        )
    }

    @Test
    fun anOfflineBatteryKeepsThePercentAndShowsItsSeenTimeAfterTheName() {
        val widget = Widget(place = Place(cols = 2, rows = 1), battery = BatteryTile(devices = listOf(pc.bytes)))
        val shown = view(widget, mapOf(ElementId("battery") to element("battery", Element(battery = Battery(level = 0.81f)))))
        val row = shown.batteries.single().let { it.copy(element = it.element?.copy(observedAt = now - 3.hours, stale = true)) }
        show(shown.copy(batteries = listOf(row)), 160, 80, listOf("81%", "PC · 3h"))
    }

    @Test
    fun aChargingBatteryPlacesItsBoltRightBeforeThePercent() = runComposeUiTest {
        val widget = Widget(place = Place(cols = 2, rows = 1), battery = BatteryTile(devices = listOf(pc.bytes)))
        val shown = view(widget, mapOf(ElementId("battery") to element("battery", Element(battery = Battery(level = 0.72f, charging = true)))))
        setContent { TileTime(now) { MaterialTheme { WidgetTile(shown, null, null, false, Modifier.size(160.dp, 80.dp)) } } }
        fun slot(id: String) = onNode(SemanticsMatcher.expectValue(TileSlot, id), useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
        val value = slot("first_value")
        val bolt = slot("first_bolt")
        assertTrue(bolt.right <= value.left + 1f && value.left - bolt.right < 4f && bolt.top < value.bottom && bolt.bottom > value.top)
    }

    @Test
    fun aTextWidgetDrawsItsTextAndLabel() {
        val text = TextTile(text = "Back at six", subtext = "Calls until then")
        val widget = Widget(place = Place(cols = 2, rows = 1), label = "Status", forms = listOf(Form.FORM_TEXT), text = text)
        show(view(widget), 160, 72, listOf("Status", "Back at six"))
    }

    @Test
    fun aComputerWidgetDrawsItsTilesWithoutALegendOrItsFallback() {
        val widget = Widget(place = Place(cols = 2, rows = 1), computer = ComputerTile(device = pc.bytes, elements = listOf("cpu", "memory")))
        val elements = mapOf(
            ElementId("cpu") to element("cpu", Element(load = Load(fraction = 0.23f))),
            ElementId("memory") to element("memory", Element(storage = Storage(used_bytes = 8_000_000_000, total_bytes = 16_000_000_000))),
        )
        show(view(widget, elements), 168, 80, listOf("23%"), noLegendOrFallback)
    }

    @Test
    fun aComputerWidgetWithoutItsElementsDoesNotFallBack() {
        val widget = Widget(place = Place(cols = 2, rows = 1), computer = ComputerTile(device = pc.bytes, elements = listOf("cpu", "memory")))
        show(view(widget), 168, 80, emptyList(), noLegendOrFallback)
    }

    @Test
    fun oneOfTwoComputersNamesItselfOnTap() = runComposeUiTest {
        val widget = Widget(place = Place(cols = 2, rows = 1), computer = ComputerTile(device = pc.bytes, elements = listOf("cpu", "memory")))
        val load = mapOf(ElementId("cpu") to element("cpu", Element(load = Load(fraction = 0.23f))))
        val shown = view(widget, load)
        var tapped: WidgetView? = null
        val groups = ComputerGroups(listOf(pc.bytes, "other".encodeUtf8()), null) { tapped = it }
        setContent {
            TileTime(now) {
                MaterialTheme {
                    WidgetTile(shown, null, null, false, Modifier.size(168.dp, 80.dp), computers = groups)
                }
            }
        }
        onNodeWithText("23%").performClick()
        assertEquals(shown, tapped)
    }

    @Test
    fun aCustomTileWhoseReadingNeverCameShowsItsNameAndNotAHole() {
        val tile = Widget(
            place = Place(cols = 2, rows = 1),
            on_missing = OnMissing.ON_MISSING_DIM,
            scene = SceneTile(ref = ElementRef(element = TILE_PREFIX + "weather")),
        )
        val ofFriend = view(tile)
        val own = ofFriend.copy(widget = ofFriend.widget.copy(fallback = null))

        listOf(own, ofFriend).forEach { undrawn ->
            show(undrawn, 152, 72, listOf("Custom tile"))
            show(undrawn.copy(widget = undrawn.widget.copy(label = "Weather")), 152, 72, listOf("Weather"), listOf("Custom tile"))
        }
    }
}
