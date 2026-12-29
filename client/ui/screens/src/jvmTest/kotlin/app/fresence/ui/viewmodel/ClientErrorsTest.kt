package app.fresence.ui.viewmodel

import app.fresence.model.ClientError
import app.fresence.model.REASON_EXCHANGE_GONE
import app.fresence.model.REASON_EXCHANGE_UNSUPPORTED
import app.fresence.model.REASON_ROOM_NOT_FOUND
import kotlin.test.Test
import kotlin.test.assertEquals

class ClientErrorsTest {
    @Test
    fun aMissingRoomIsToldApartFromOtherMissingThings() {
        assertEquals(Refusal.RoomGone, ClientError.NotFound(REASON_ROOM_NOT_FOUND).refusal())
        assertEquals(Refusal.Other, ClientError.NotFound("post").refusal())
    }

    @Test
    fun aRefusedExchangeSaysWhatStoppedIt() {
        assertEquals(Refusal.StickerGone, ClientError.NotFound("sticker").refusal())
        assertEquals(Refusal.StickerGone, ClientError.Failed(REASON_EXCHANGE_GONE).refusal())
        assertEquals(Refusal.ServerTooOld, ClientError.Failed(REASON_EXCHANGE_UNSUPPORTED).refusal())
        assertEquals(Refusal.NoCamera, ClientError.Failed(REASON_NO_CAMERA).refusal())
    }
}
