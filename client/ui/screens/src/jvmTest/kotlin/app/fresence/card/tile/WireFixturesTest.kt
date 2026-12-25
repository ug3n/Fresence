package app.fresence.card.tile

import app.fresence.card.geometry.Place
import app.fresence.model.WidgetState
import fresence.content.v1.Form
import fresence.content.v1.TextTile
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class WireFixturesTest {
    @Test
    fun everyBuiltKindReadsBackAsItself() {
        val kinds = WidgetKind.entries - setOf(WidgetKind.CLIPS, WidgetKind.SCENE, WidgetKind.UNKNOWN)
        kinds.forEach { assertEquals(it, tile(it).kind) }
    }

    @Test
    fun tileKeepsPlaceFormAndSource() {
        val widget = tile(WidgetKind.MEASURE, Place(col = 1, cols = 2, row = 3, rows = 2), form = Form.FORM_RING, source = "battery")
        assertEquals(Place(col = 1, cols = 2, row = 3, rows = 2), widget.gridPlace)
        assertEquals(listOf(Form.FORM_RING), widget.forms)
        assertEquals("battery", widget.source)
    }

    @Test
    fun textTileHasNoOtherKind() {
        assertEquals(TextTile(), tile(WidgetKind.TEXT).text)
        assertEquals(null, tile(WidgetKind.TEXT).measure)
    }

    @Test
    fun elementsAreKeyedById() {
        val built = elements {
            fraction("cpu", "23%", 0.23)
            timeZone(3_600)
        }
        assertEquals(setOf("cpu", TIME_ZONE_ELEMENT), built.keys)
        assertEquals(3_600, built.getValue(TIME_ZONE_ELEMENT).time_zone?.utc_offset_s)
    }

    @Test
    fun shownViewHoldsTheElements() {
        val view = shown(tile(WidgetKind.MEASURE, source = "cpu"), elements { fraction("cpu", "23%", 0.23) })
        val state = view.state as WidgetState.Shown
        assertTrue("cpu" in state.elements)
    }
}
