package app.fresence.client.rooms

import app.fresence.client.crypto.ChainState
import app.fresence.client.crypto.instantOf
import app.fresence.model.AccountId
import app.fresence.model.AccountName
import app.fresence.model.InviteSeq
import app.fresence.model.InviteView
import app.fresence.model.InviterView
import app.fresence.model.MemberView
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.RoomView
import fresence.local.v1.GroupRow
import fresence.local.v1.InviteRow
import fresence.local.v1.OpenJoin
import okio.ByteString
import kotlin.time.Instant

// policy: the one of the last processed commit; null while a joiner waits for its Welcome. broken: the stored refusal name
// of a group this device cannot continue. diverged: the stored name of the epoch tag refusal of a group that still works but
// whose members did not process the same history.
data class RoomEntry(
    val policy: RoomPolicy?,
    val broken: String?,
    val joining: Boolean,
    val invites: List<InviteRow> = emptyList(),
    val leaving: Boolean = false,
    val knownName: String = "",
    val diverged: String? = null,
    val refused: Boolean = false,
    val lastAddSeq: Long = 0,
    val inviter: InviterView? = null,
    val refusalSeen: Boolean = false,
    val forwardsOwed: ForwardsOwed? = null,
)

// An Add by this device whose leaves were not yet sent the objects written before it.
data class ForwardsOwed(val addSeq: Long, val added: Set<ByteString>)

private fun GroupRow.forwardsOwed(): ForwardsOwed? = ForwardsOwed(own_add_seq, own_add_accounts.toSet()).takeIf { own_add_seq > forwarded_add_seq }

internal fun GroupRow.toEntry(policy: RoomPolicy?, broken: String?, invites: List<InviteRow>) = RoomEntry(
    policy,
    broken,
    joining = false,
    invites = invites,
    leaving = leaving,
    knownName = name,
    diverged = diverged.takeIf { it.isNotEmpty() },
    lastAddSeq = last_add_seq,
    forwardsOwed = forwardsOwed(),
    inviter = inviterOf(inviter_account, inviter_name),
)

internal fun OpenJoin.toEntry() = RoomEntry(
    null,
    null,
    joining = true,
    knownName = room_name,
    refused = refused,
    inviter = inviterOf(inviter_account, inviter_name),
    refusalSeen = refusal_seen,
)

private fun inviterOf(account: ByteString, name: String) = InviterView(AccountId(account), AccountName(name)).takeIf { account.size > 0 }

// removed: the rooms an admin took this account out of, by name, until the person has been told.
data class RoomsState(val rooms: Map<RoomId, RoomEntry> = emptyMap(), val accountGroupAddSeq: Long = 0, val removed: Map<RoomId, String> = emptyMap())

internal fun RoomsState.toViews(me: AccountId, chains: Map<AccountId, ChainState>, forks: Set<AccountId>, now: Instant): List<RoomView> =
    rooms.map { (id, entry) -> entry.toView(id, me, chains, forks, now) }.sortedWith(compareBy({ it.name.value }, { it.id.bytes }))

private fun RoomEntry.toView(id: RoomId, me: AccountId, chains: Map<AccountId, ChainState>, forks: Set<AccountId>, now: Instant): RoomView {
    val members = policy?.members.orEmpty().sortedWith(compareBy({ it.sinceEpoch }, { it.account }))
        .map {
            val account = AccountId(it.account)
            MemberView(account, chains[account]?.gone == true, it.sinceEpoch, it.role == Role.ADMIN, account in forks)
        }
    val live = invites.filter { instantOf(checkNotNull(it.expires_at)) > now }.sortedBy { it.seq }.map {
        InviteView(InviteSeq(it.seq), instantOf(checkNotNull(it.expires_at)), it.max_uses, it.uses, it.revoked, AccountId(it.author))
    }
    return RoomView(
        id = id,
        name = RoomName(policy?.name ?: knownName),
        members = members,
        invites = live,
        updateNeeded = false,
        joining = joining,
        broken = broken,
        refused = refused,
        diverged = diverged,
        inviter = inviter,
        refusalSeen = refusalSeen,
        mayInvite = policy?.let { mayAdd(it, me) } == true,
    )
}

internal fun InviteRow.usable(now: Instant): Boolean = !revoked && uses < max_uses && instantOf(checkNotNull(expires_at)) > now

internal fun ByteString.accountId(): AccountId = AccountId(this)
