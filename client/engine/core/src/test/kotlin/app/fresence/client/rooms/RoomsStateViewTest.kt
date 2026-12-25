package app.fresence.client.rooms

import app.fresence.model.AccountId
import app.fresence.model.RoomId
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

class RoomsStateViewTest {
    @Test
    fun `a member view is admin exactly when the policy role is admin`() {
        val admin = ByteArray(32) { 1 }.toByteString()
        val member = ByteArray(32) { 2 }.toByteString()
        val policy = RoomPolicy(
            name = "room",
            members = listOf(PolicyMember(admin, Role.ADMIN, 0), PolicyMember(member, Role.MEMBER, 1)),
            invitePolicy = InvitePolicy.ADMINS,
            bans = emptyList(),
        )
        val id = RoomId(ByteArray(32) { 9 }.toByteString())
        val state = RoomsState(mapOf(id to RoomEntry(policy, broken = null, joining = false)))

        val views = state.toViews(AccountId(admin), emptyMap(), emptySet(), Instant.fromEpochSeconds(0)).single().members

        assertEquals(listOf(true, false), views.map { it.admin })
    }

    @Test
    fun `a member may invite only where the policy of the room lets members`() {
        val admin = ByteArray(32) { 1 }.toByteString()
        val member = ByteArray(32) { 2 }.toByteString()
        val people = listOf(PolicyMember(admin, Role.ADMIN, 0), PolicyMember(member, Role.MEMBER, 1))
        fun mayInvite(who: ByteString, invites: InvitePolicy): Boolean {
            val entry = RoomEntry(RoomPolicy("room", people, invites, emptyList()), broken = null, joining = false)
            return RoomsState(mapOf(RoomId(admin) to entry)).toViews(AccountId(who), emptyMap(), emptySet(), Instant.fromEpochSeconds(0)).single().mayInvite
        }

        assertEquals(listOf(true, false), listOf(admin, member).map { mayInvite(it, InvitePolicy.ADMINS) })
        assertEquals(listOf(true, true), listOf(admin, member).map { mayInvite(it, InvitePolicy.MEMBERS) })
    }
}
