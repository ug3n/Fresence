package app.fresence.card.tile

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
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
import app.fresence.uikit.LocalZone
import app.fresence.uikit.runComposeUiTest
import fresence.content.v1.Card
import fresence.content.v1.ClockTile
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Fallback
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.TimeZone
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.datetime.TimeZone as ViewerZone

@OptIn(ExperimentalTestApi::class)
class ClockTileViewTest {
    private val now = Instant.parse("2026-11-08T12:00:00Z")
    private val laptop = DeviceId("laptop".encodeUtf8())
    private val tokyoOffsetS = 9 * 3600

    private val clock = Widget(place = Place(cols = 4, rows = 1), forms = listOf(Form.FORM_CLOCK), clock = ClockTile(ref = ElementRef(element = "time_zone")))
    private val card = Card(
        devices = listOf(Device(device_id = laptop.bytes, name = "Laptop", kind = DeviceKind.DEVICE_KIND_LAPTOP)),
        layout = Layout(row = listOf(clock)),
    )

    private fun wire(at: Instant) = com.squareup.wire.Instant.ofEpochSecond(at.epochSeconds, 0)

    private fun zone(observed: Instant) = Element(
        id = "time_zone",
        observed_at = wire(observed),
        valid_for = com.squareup.wire.Duration.ofSeconds(3600, 0),
        time_zone = TimeZone(utc_offset_s = tokyoOffsetS),
    )

    private fun view(elements: Map<ElementId, Element>) = resolveCard(card, setOf(laptop), mapOf(laptop to elements), now).row.single()

    private fun show(view: WidgetView) = runComposeUiTest {
        setContent {
            TileTime(now) {
                CompositionLocalProvider(LocalZone provides ViewerZone.UTC) {
                    MaterialTheme { BoxWithConstraints(Modifier.size(280.dp, 64.dp)) { ClockTile(view, Color.Transparent) } }
                }
            }
        }
        onNodeWithText("21:00").assertExists()
        onNodeWithText("Tokyo", substring = true).assertDoesNotExist()
    }

    @Test
    fun aFreshZoneShowsTheirTime() {
        val fresh = view(mapOf(ElementId("time_zone") to zone(now)))

        assertTrue(!assertIs<WidgetState.Shown>(fresh.state).offline)
        show(fresh)
    }

    @Test
    fun aStaleZoneKeepsTheLastTimeOffline() {
        val stale = view(mapOf(ElementId("time_zone") to zone(now - kotlin.time.Duration.parse("2h"))))

        assertTrue(assertIs<WidgetState.Shown>(stale.state).offline)
        show(stale)
    }

    @Test
    fun theDigitClockShowsTheirTimeOnlyAtEverySizeWhenTheViewerZoneDiffers() {
        val sizes = listOf(1 to 1, 2 to 1, 2 to 2, 4 to 1, 4 to 2)
        for ((cols, rows) in sizes) {
            val widget = clock.copy(place = Place(cols = cols, rows = rows))
            val shaped = Card(devices = card.devices, layout = Layout(row = listOf(widget), detail = listOf(widget)))
            val resolved = resolveCard(shaped, setOf(laptop), mapOf(laptop to mapOf(ElementId("time_zone") to zone(now))), now)
            val view = (resolved.row + resolved.detail).first()
            runComposeUiTest {
                setContent {
                    TileTime(now) {
                        CompositionLocalProvider(LocalZone provides ViewerZone.UTC) {
                            MaterialTheme { BoxWithConstraints(Modifier.size(80.dp * cols, 80.dp * rows)) { ClockTile(view, Color.Transparent) } }
                        }
                    }
                }
                onNodeWithText("21:00").assertExists()
                onAllNodes(hasText("+9", substring = true) or hasContentDescription("+9", substring = true)).assertCountEquals(0)
            }
        }
    }

    @Test
    fun aClockTileSqueezedToNothingByTheOpeningRoomDoesNotCrash() {
        val shapes = listOf(1 to 1, 1 to 2, 2 to 2, 3 to 2, 4 to 1, 2 to 1)
        val sizes = listOf(0.dp to 0.dp, 120.dp to 0.dp, 120.dp to 1.dp, 0.dp to 120.dp, 1.dp to 1.dp, 120.dp to 4.dp)
        for ((cols, rows) in shapes) {
            for ((width, height) in sizes) {
                val widget = clock.copy(place = Place(cols = cols, rows = rows))
                val shaped = Card(devices = card.devices, layout = Layout(row = listOf(widget), detail = listOf(widget)))
                val resolved = resolveCard(shaped, setOf(laptop), mapOf(laptop to mapOf(ElementId("time_zone") to zone(now))), now)
                val view = (resolved.row + resolved.detail).first()
                runComposeUiTest {
                    setContent {
                        TileTime(now) {
                            CompositionLocalProvider(LocalZone provides ViewerZone.UTC) {
                                MaterialTheme { BoxWithConstraints(Modifier.size(width, height)) { ClockTile(view, Color.Transparent) } }
                            }
                        }
                    }
                    waitForIdle()
                }
            }
        }
    }

    @Test
    fun anAbsentZoneShowsTheNameNextToAnEmptyDial() = runComposeUiTest {
        val absent = view(emptyMap())

        assertEquals(WidgetState.Absent, absent.state)
        setContent {
            TileTime(now) {
                MaterialTheme { BoxWithConstraints(Modifier.size(280.dp, 64.dp)) { ClockTile(absent, Color.Transparent) } }
            }
        }
        onNodeWithText("-").assertDoesNotExist()
        onAllNodes(hasText("Clock") or hasText("Часы")).assertCountEquals(1)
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
