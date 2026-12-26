package app.fresence.ui.viewmodel

import app.fresence.model.ClientError
import app.fresence.model.REASON_ROOM_NOT_FOUND
import kotlin.test.Test
import kotlin.test.assertEquals

class ClientErrorsTest {
    @Test
    fun aMissingRoomIsToldApartFromOtherMissingThings() {
        assertEquals(Refusal.RoomGone, ClientError.NotFound(REASON_ROOM_NOT_FOUND).refusal())
        assertEquals(Refusal.Other, ClientError.NotFound("sticker").refusal())
    }
}
