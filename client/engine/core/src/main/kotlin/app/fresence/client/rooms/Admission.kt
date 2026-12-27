package app.fresence.client.rooms

import app.fresence.client.rpc.Session
import app.fresence.client.rpc.unlessMissing
import app.fresence.client.runtime.Logger
import app.fresence.client.store.RowWrite
import app.fresence.mls.Leaf
import app.fresence.mls.Processed
import app.fresence.model.AccountId
import fresence.local.v1.CommitTag
import fresence.local.v1.InviteRow
import fresence.rooms.v1.JoinRequest
import fresence.rooms.v1.RefuseJoinRequest
import fresence.rooms.v1.RoomServiceClient
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Instant

// Whom an invite of this device admits to its room, what an admission uses up, and the refusal of one that never will.
internal fun mayAdd(policy: RoomPolicy, me: AccountId): Boolean = when (policy.role(me.bytes)) {
    Role.ADMIN -> true
    Role.MEMBER -> policy.invitePolicy == InvitePolicy.MEMBERS
    null -> false
}

private fun barred(joiner: ByteString, invite: InviteRow, policy: RoomPolicy, me: AccountId): Boolean =
    joiner in policy.bans || policy.kickedAfter(joiner, invite.epoch) || !mayAdd(policy, me)

// An account with a leaf in the group is not refused: a sibling's Welcome may still bring this device in.
internal fun neverAdmitted(request: JoinRequest, invite: InviteRow, policy: RoomPolicy, members: List<Leaf>, me: AccountId): Boolean =
    request.request_id !in invite.answered && members.none { it.account.toByteString() == request.joiner_account_id } &&
        barred(request.joiner_account_id, invite, policy, me)

// The leaves the joiner's device already holds, which the Add replaces; null when the invite, the policy or the
// readers' rule for a Remove refuses it: a commit they refuse breaks the room on every device.
internal fun replacedByAdmitting(request: JoinRequest, invite: InviteRow, policy: RoomPolicy, members: List<Leaf>, me: AccountId, now: Instant): List<Leaf>? {
    val joiner = request.joiner_account_id
    val live = invite.usable(now) && request.request_id !in invite.answered
    val replaced = members.filter { it.account.toByteString() == joiner && it.key.toByteString() == request.joiner_device_id }
    val newcomer = policy.role(joiner) == null && members.none { it.account.toByteString() == joiner }
    val replaceable = replaced.isNotEmpty() && (joiner == me.bytes || RoomRules.mayRemoveOther(policy.role(me.bytes), joiner, members - replaced.toSet()))
    return replaced.takeIf { live && !barred(joiner, invite, policy, me) && (newcomer || replaceable) }
}

internal fun inviteUseRows(event: LogEvent, invites: () -> List<InviteRow>): List<RowWrite> {
    val tag = (event.processed as? Processed.OwnCommitMerged)?.tag?.takeIf { it.isNotEmpty() } ?: return emptyList()
    val intent = CommitTag.ADAPTER.decode(tag)
    if (intent.kind != ANSWER) return emptyList()
    val invite = invites().firstOrNull { it.invite_id == intent.invite_id } ?: return emptyList()
    val counted = invite.copy(uses = invite.uses + 1, answered = invite.answered + intent.request_id)
    return listOf(RowWrite(INVITE, invite.invite_id, InviteRow.ADAPTER.encodeByteString(counted)))
}

// On a server without the RPC the request stays until it expires, and the other requests go on.
internal suspend fun Session.refuseJoin(rooms: RoomServiceClient, request: JoinRequest, log: Logger) = call {
    val served = unlessMissing { rooms.RefuseJoin().execute(RefuseJoinRequest(request.group_id, request.invite_id, request.request_id)) }
    if (!served) log.info("rooms_join_refuse_unsupported")
}
