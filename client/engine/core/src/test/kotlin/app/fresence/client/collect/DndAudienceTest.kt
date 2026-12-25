package app.fresence.client.collect

import app.fresence.model.AccountContent
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import fresence.local.v1.Config
import okio.ByteString.Companion.of
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class DndAudienceTest {
    private val rooms = listOf(RoomId(of(1)), RoomId(of(2)))
    private val device = DeviceId(of(9))

    private fun audience(config: Config) = Elements.audience(AccountContent(), rooms, device, config)

    @Test
    fun aFreshConfigSendsDndToEveryRoom() {
        assertEquals(rooms.toSet(), audience(Config()).getValue(DND))
    }

    @Test
    fun dndSetOffStaysOffAndSetOnReachesEveryRoom() {
        assertFalse(DND in audience(Config(detect_dnd = false)))
        assertEquals(rooms.toSet(), audience(Config(detect_dnd = true)).getValue(DND))
    }
}
