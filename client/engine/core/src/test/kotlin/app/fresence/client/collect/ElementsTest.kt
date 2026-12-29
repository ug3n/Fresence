package app.fresence.client.collect

import app.fresence.model.DeviceId
import app.fresence.model.scene.TileSize
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals

class ElementsTest {
    private val laptop = "laptop".encodeUtf8()
    private val phone = "phone".encodeUtf8()

    @Test
    fun aLookIsDrawnInTheSizeOfItsTileOnItsOwnDeviceOnly() {
        val look = SceneTile(ref = ElementRef(element = "tile_rows", device = laptop))
        val tile = Widget(place = Place(cols = 2, rows = 2), battery = BatteryTile(devices = listOf(phone)), drawn = look)
        val card = Card(layout = Layout(detail = listOf(tile)))

        assertEquals(mapOf("tile_rows" to setOf(TileSize(2, 2))), Elements.sceneSizes(card, DeviceId(laptop)))
        assertEquals(emptyMap(), Elements.sceneSizes(card, DeviceId(phone)))
    }
}
