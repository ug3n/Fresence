package app.fresence.model

import fresence.rooms.v1.InviteLink
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class InviteLinksTest {
    private val whole = InviteLink(
        server = "https://fresence.example",
        group_id = ByteArray(32) { 1 }.toByteString(),
        invite_id = ByteArray(16) { 2 }.toByteString(),
        secret = ByteArray(32) { 3 }.toByteString(),
        inviter_account_id = ByteArray(32) { 4 }.toByteString(),
    )

    @Test
    fun aWholeLinkWithoutNamesIsAnInvite() {
        assertEquals(whole, parseInviteLink(whole.toText()))
    }

    @Test
    fun aLinkThatEndsAtTheHashIsNotAnInvite() {
        assertFailsWith<ClientError.InvalidCode> { parseInviteLink("https://fresence.example/join#") }
    }

    @Test
    fun aLinkCutBetweenFieldsIsNotAnInvite() {
        val cuts = listOf(
            InviteLink(server = whole.server),
            InviteLink(server = whole.server, group_id = whole.group_id),
            InviteLink(server = whole.server, group_id = whole.group_id, invite_id = whole.invite_id),
            InviteLink(server = whole.server, group_id = whole.group_id, invite_id = whole.invite_id, secret = whole.secret),
        )
        cuts.forEach { cut -> assertFailsWith<ClientError.InvalidCode>(cut.toString()) { parseInviteLink(cut.toText()) } }
    }
}
