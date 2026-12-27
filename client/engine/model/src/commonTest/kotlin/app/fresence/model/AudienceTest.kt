package app.fresence.model

import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Widget
import fresence.local.v1.Config
import okio.ByteString.Companion.of
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class AudienceTest {
    private val rooms = listOf(RoomId(of(1)), RoomId(of(2)))
    private val device = DeviceId(of(9))
    private val laptop = DeviceId(of(8))

    private fun reached(config: Config, content: AccountContent = AccountContent()) = audience(content, rooms, device, config)

    private fun card(vararg widgets: Widget) = AccountContent(main_card = Card(layout = Layout(row = widgets.toList())))

    @Test
    fun aFreshConfigSendsDndToEveryRoom() {
        assertEquals(rooms.toSet(), reached(Config()).getValue(DND))
    }

    @Test
    fun dndSetOffStaysOffAndSetOnReachesEveryRoom() {
        assertFalse(DND in reached(Config(detect_dnd = false)))
        assertEquals(rooms.toSet(), reached(Config(detect_dnd = true)).getValue(DND))
    }

    @Test
    fun onlyTilesOfThisDeviceOrOfNoneReachTheRooms() {
        val content = card(
            Widget(battery = BatteryTile(devices = listOf(device.bytes))),
            Widget(measure = MeasureTile(ref = ElementRef(element = "steps"))),
            Widget(measure = MeasureTile(ref = ElementRef(element = "cpu", device = laptop.bytes))),
        )

        assertEquals(setOf("battery", "steps"), reached(Config(detect_dnd = false), content).keys)
    }
}
