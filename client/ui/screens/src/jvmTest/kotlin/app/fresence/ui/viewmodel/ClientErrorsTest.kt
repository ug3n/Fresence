package app.fresence.ui.viewmodel

import app.fresence.model.ClientError
import app.fresence.model.REASON_EXCHANGE_GONE
import app.fresence.model.REASON_EXCHANGE_UNSUPPORTED
import app.fresence.model.REASON_POST_LIMIT
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.ui.connection.reasonText
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.capture_full
import kotlin.test.Test
import kotlin.test.assertEquals

class ClientErrorsTest {
    @Test
    fun aMissingRoomIsToldApartFromOtherMissingThings() {
        assertEquals(Refusal.RoomGone, ClientError.NotFound(REASON_ROOM_NOT_FOUND).refusal())
        assertEquals(Refusal.Other, ClientError.NotFound("post").refusal())
    }

    @Test
    fun aRetryRefusedAtThePostLimitSaysThePostsAreFull() {
        assertEquals(Refusal.PostsFull, ClientError.Limit(REASON_POST_LIMIT, null).refusal())
        assertEquals(Res.string.capture_full, ClientError.Limit(REASON_POST_LIMIT, null).reasonText())
    }

    @Test
    fun aRefusedExchangeSaysWhatStoppedIt() {
        assertEquals(Refusal.StickerGone, ClientError.NotFound("sticker").refusal())
        assertEquals(Refusal.StickerGone, ClientError.Failed(REASON_EXCHANGE_GONE).refusal())
        assertEquals(Refusal.ServerTooOld, ClientError.Failed(REASON_EXCHANGE_UNSUPPORTED).refusal())
        assertEquals(Refusal.NoCamera, ClientError.Failed(REASON_NO_CAMERA).refusal())
    }
}
