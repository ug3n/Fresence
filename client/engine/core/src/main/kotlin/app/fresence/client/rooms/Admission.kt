package app.fresence.client.rooms

import app.fresence.client.crypto.equalInConstantTime
import app.fresence.client.identity.Claimed
import app.fresence.client.identity.Identity
import app.fresence.client.identity.requireReady
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.namedWait
import app.fresence.client.rpc.tellingLost
import app.fresence.client.rpc.unlessMissing
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Logger
import app.fresence.client.store.RowWrite
import app.fresence.mls.Leaf
import app.fresence.mls.MlsException
import app.fresence.mls.Processed
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import fresence.local.v1.CommitTag
import fresence.local.v1.InviteRow
import fresence.rooms.v1.JoinRequest
import fresence.rooms.v1.ListJoinRequestsRequest
import fresence.rooms.v1.RefuseJoinRequest
import fresence.rooms.v1.RevokeInviteRequest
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

// `standing` is the members without a pending leave. A leaf the joiner still has there may be about to leave all the same,
// unless the joiner says its copy is broken: that one never does.
// Without a leaf of its own the device is not refused while a sibling is in, whose Welcome may still bring it.
internal fun neverAdmitted(request: JoinRequest, invite: InviteRow, policy: RoomPolicy, standing: List<Leaf>, me: AccountId): Boolean {
    val joiner = request.joiner_account_id
    val barred = barred(joiner, invite, policy, me)
    val own = standing.filter(request::isOf)
    val shutOut = when {
        own.isNotEmpty() -> request.copy_broken && (barred || !mayReplace(own, policy, standing, me))
        else -> barred && standing.none { it.account.toByteString() == joiner }
    }
    return request.request_id !in invite.answered && shutOut
}

private fun JoinRequest.isOf(leaf: Leaf): Boolean = leaf.account.toByteString() == joiner_account_id && leaf.key.toByteString() == joiner_device_id

private fun mayReplace(own: List<Leaf>, policy: RoomPolicy, members: List<Leaf>, me: AccountId): Boolean {
    val joiner = own.firstOrNull()?.account?.toByteString() ?: return false
    return joiner == me.bytes || RoomRules.mayRemoveOther(policy.role(me.bytes), joiner, members - own.toSet())
}

// The leaves the joiner's device already holds, which the Add replaces; null when the invite, the policy or the
// readers' rule for a Remove refuses it: a commit they refuse breaks the room on every device.
internal fun replacedByAdmitting(request: JoinRequest, invite: InviteRow, policy: RoomPolicy, members: List<Leaf>, me: AccountId, now: Instant): List<Leaf>? {
    val joiner = request.joiner_account_id
    val live = invite.usable(now) && request.request_id !in invite.answered
    val replaced = members.filter(request::isOf)
    val newcomer = policy.role(joiner) == null && members.none { it.account.toByteString() == joiner }
    val replaceable = mayReplace(replaced, policy, members, me)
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

internal class Admission(
    private val env: CoreEnv,
    private val rooms: RoomServiceClient,
    private val session: Session,
    private val identity: Identity,
    private val invites: () -> List<InviteRow>,
    private val holdsGroup: (ByteString) -> Boolean,
    private val leaving: suspend (ByteArray) -> List<UInt>,
    private val commit: suspend (id: ByteString, build: suspend (RoomPolicy, List<Leaf>) -> Plan?) -> Unit,
) {
    // A request the server fails does not hold the others back. Its failure is returned, not thrown: only here is it known
    // to be an answer. One refused with a named wait is returned too, or nothing would answer it again.
    suspend fun answerJoinRequests(): ClientError? {
        val requests = session.call { rooms.ListJoinRequests().execute(ListJoinRequestsRequest()).requests }
        var unanswered: ClientError? = null
        for (request in requests) {
            try {
                tellingLost({ e, lost ->
                    if (lost || e !is ClientError.Offline) throw e
                    env.log.info("rooms_join_answer_failed", cause = e)
                    unanswered = e
                }) { answer(request) }
            } catch (e: ClientError.Offline) {
                throw e
            } catch (e: ClientError) {
                env.log.info("rooms_join_answer_failed", cause = e)
                if (e.namedWait() != null) unanswered = e
            } catch (e: MlsException) {
                env.log.info("rooms_join_answer_failed", cause = e)
            }
        }
        return unanswered
    }

    // The server holds no use count: it refuses the next request only once the invite is gone there.
    suspend fun retire(invite: InviteRow) {
        session.call { rooms.RevokeInvite().execute(RevokeInviteRequest(group_id = invite.group_id, invite_id = invite.invite_id)) }
    }

    private suspend fun answer(request: JoinRequest) {
        val invite = invites().firstOrNull { it.invite_id == request.invite_id && it.group_id == request.group_id } ?: return
        if (!invite.usable(env.clock.now())) return retire(invite)
        if (!equalInConstantTime(request.macBy(invite.secret), request.mac.toByteArray())) {
            env.log.warn("rooms_join_request_mac_refused", "group_id" to request.group_id.hex())
            return
        }
        val me = identity.state.value.requireReady().account
        if (!admit(request, me)) return session.refuseJoin(rooms, request, env.log)
        invites().firstOrNull { it.invite_id == invite.invite_id && !it.usable(env.clock.now()) }?.let { retire(it) }
    }

    // False when the invite will never admit this request. The group may leave this device before the commit or while the
    // commit reads the log, or be broken: such an invite admits nobody. The others refuse an account the room has no place for.
    private suspend fun admit(request: JoinRequest, me: AccountId): Boolean {
        var claimed: List<Claimed>? = null
        var refused = false
        if (holdsGroup(request.group_id)) {
            try {
                commit(request.group_id) { policy, members ->
                    val current = invites().firstOrNull { it.invite_id == request.invite_id } ?: return@commit null
                    val gone = leaving(request.group_id.toByteArray())
                    refused = neverAdmitted(request, current, policy, members.filter { it.index !in gone }, me)
                    val replaced = replacedByAdmitting(request, current, policy, members, me, env.clock.now()) ?: return@commit null
                    val joiner = listOf(DeviceId(request.joiner_device_id))
                    val keyPackages = claimed
                        ?: identity.upkeep.claim(request.group_id.toByteArray(), AccountId(request.joiner_account_id), joiner).also { claimed = it }
                    val tag = CommitTag(kind = ANSWER, invite_id = request.invite_id, request_id = request.request_id)
                    if (keyPackages.isEmpty()) null else Plan(add = keyPackages, remove = replaced.map { it.index }, tag = tag)
                }
            } catch (e: ClientError.NotFound) {
                if (holdsGroup(request.group_id)) throw e
            } catch (e: ClientError.Failed) {
                if (e.reason != RoomReason.BROKEN && e.reason != RoomReason.COMMIT_REFUSED) throw e
                refused = true
            }
        }
        return !refused && holdsGroup(request.group_id)
    }
}
