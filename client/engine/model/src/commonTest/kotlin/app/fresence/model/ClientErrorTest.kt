package app.fresence.model

import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals

class ClientErrorTest {
    private fun label(error: ClientError): String = when (error) {
        ClientError.Offline -> "offline"
        ClientError.NotSent -> "not_sent"
        is ClientError.UpgradeRequired -> "upgrade"
        is ClientError.Gone -> "gone"
        is ClientError.NotFound -> "not_found"
        is ClientError.NotAllowed -> "not_allowed"
        is ClientError.Limit -> "limit"
        is ClientError.InvalidCode -> "invalid_code"
        is ClientError.Failed -> "failed"
    }

    @Test
    fun `the ui branches on nine cases`() {
        val cases = listOf(
            ClientError.Offline,
            ClientError.NotSent,
            ClientError.UpgradeRequired("0.30.0"),
            ClientError.Gone(GoneReason.AccountClosed),
            ClientError.NotFound("room_not_found"),
            ClientError.NotAllowed("not_admin"),
            ClientError.Limit("section_quota", null),
            ClientError.InvalidCode("offer_used"),
            ClientError.Failed("conflict"),
        )
        assertEquals(9, cases.map(::label).toSet().size)
    }

    @Test
    fun `an id is equal by its bytes and ids of different kinds do not mix up`() {
        assertEquals(RoomId("room".encodeUtf8()), RoomId("room".encodeUtf8()))
        assertNotEquals(RoomId("room".encodeUtf8()), RoomId("other".encodeUtf8()))
        assertEquals(InviteSeq(3), InviteSeq(3))
        assertEquals(ElementId("battery"), ElementId("battery"))
    }

    @Test
    fun `a new model has no account`() {
        val model = AppModel.initial(fresence.local.v1.Config())
        assertEquals(SessionState.NoAccount, model.session)
        assertEquals(null, model.me)
        assertEquals(emptyList(), model.rooms)
    }
}
