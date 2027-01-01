package app.fresence.client.rooms

import app.fresence.client.crypto.MlsCrypto
import app.fresence.client.crypto.MlsStateLost
import app.fresence.client.crypto.RefusalNames
import app.fresence.client.crypto.Standing
import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.sha256
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.identity.Addressed
import app.fresence.client.identity.Claimed
import app.fresence.client.identity.Identity
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.LeaveGuard
import app.fresence.client.identity.REASON_COMMIT_REFUSED
import app.fresence.client.identity.accountGroupId
import app.fresence.client.identity.earlierDevices
import app.fresence.client.identity.requireReady
import app.fresence.client.identity.sendOrClear
import app.fresence.client.identity.sendStaged
import app.fresence.client.rpc.REASON_DEVICE_REMOVED
import app.fresence.client.rpc.REASON_EPOCH_MOVED
import app.fresence.client.rpc.REASON_GROUP_NOT_FOUND
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.commitRefused
import app.fresence.client.rpc.namedWait
import app.fresence.client.rpc.provesNotStored
import app.fresence.client.rpc.tellingLost
import app.fresence.client.rpc.unlessMissing
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.RandomSource
import app.fresence.client.runtime.Serial
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.store.MlsStore
import app.fresence.client.store.RowWrite
import app.fresence.mls.CommitIntent
import app.fresence.mls.GroupExtension
import app.fresence.mls.Leaf
import app.fresence.mls.MlsException
import app.fresence.mls.Processed
import app.fresence.mls.ProposalKind
import app.fresence.mls.ProposalView
import app.fresence.mls.Refusal
import app.fresence.mls.Verdict
import app.fresence.mls.WelcomeView
import app.fresence.mls.joinRequestMac
import app.fresence.model.AccountId
import app.fresence.model.AccountName
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.INVITE_ID_SIZE
import app.fresence.model.INVITE_SECRET_SIZE
import app.fresence.model.InvitePreviewView
import app.fresence.model.InviteSeq
import app.fresence.model.MAX_INVITE_DAYS
import app.fresence.model.MAX_INVITE_USES
import app.fresence.model.REASON_ROOM_NOT_FOUND
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.parseInviteLink
import app.fresence.model.toText
import app.fresence.model.wire
import fresence.errors.v1.ErrorReason
import fresence.local.v1.AskedInviter
import fresence.local.v1.CommitTag
import fresence.local.v1.GroupRow
import fresence.local.v1.InviteRow
import fresence.local.v1.OpenJoin
import fresence.rooms.v1.AckWelcomesRequest
import fresence.rooms.v1.CreateGroupRequest
import fresence.rooms.v1.DeviceRef
import fresence.rooms.v1.GetLogRequest
import fresence.rooms.v1.GetWelcomesRequest
import fresence.rooms.v1.InviteLink
import fresence.rooms.v1.JoinRequest
import fresence.rooms.v1.LeaveGroupRequest
import fresence.rooms.v1.PendingWelcome
import fresence.rooms.v1.RegisterInviteRequest
import fresence.rooms.v1.RequestJoinRequest
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant

private const val GROUP = "group"
internal const val INVITE = "invite"
private const val JOIN = "join"
internal const val ANSWER = "answer"
private const val EDIT = "edit"
private const val GROUP_ID_SIZE = 32
private const val COMMIT_TRIES = 16
private const val SEQ_UNSTATED = 0L
private const val ALL_GROUPS = "all groups"

internal object RoomReason {
    const val BROKEN = "room_broken"
    const val BUSY = "room_busy"
    const val CREATE_REFUSED = "room_create_refused"
    const val COMMIT_REFUSED = REASON_COMMIT_REFUSED
    const val NOT_FOUND = REASON_ROOM_NOT_FOUND
    const val NOT_ADMIN = "not_admin"
    const val NAME_EMPTY = "name_empty"
    const val KICK_SELF = "kick_self"
    const val RECONNECT_TARGET = "reconnect_target"
    const val OTHER_SERVER = "other_server"
    const val INVITE_NOT_ALLOWED = "invite_not_allowed"
    const val INVITE_OPTIONS = "invite_options"
    const val INVITE_MISSING = "invite_missing"
    val INVITE_GONE = ErrorReason.ERROR_REASON_INVITE_NOT_FOUND.wire
}

// The server deletes a revoked invite and only the registering device holds its row: a retry after a lost reply lands here.
private inline fun unlessGone(revoke: () -> Unit) = try {
    revoke()
} catch (e: ClientError.NotFound) {
    if (e.reason != RoomReason.INVITE_GONE) throw e else Unit
}

// A commit that takes this device's leaf can land after the log was read: the server then refuses the write of a leave.
private inline fun unlessLeafGone(gone: () -> Boolean, leave: () -> Unit): Boolean = try {
    leave()
    true
} catch (e: ClientError) {
    if (e is ClientError.Offline || e is ClientError.NotSent || !gone()) throw e
    false
}

private fun removeProposals(proposals: List<ProposalView>): List<UInt> = proposals.mapNotNull { (it.kind as? ProposalKind.Remove)?.leaf }

@JvmInline
value class JoinRequestId(val bytes: ByteString)

internal class Plan(
    val add: List<Claimed> = emptyList(),
    val remove: List<UInt> = emptyList(),
    val policy: (RoomPolicy) -> RoomPolicy = { it },
    val tag: CommitTag = CommitTag(kind = EDIT),
)

// The server refuses a removed device only past its removal, and a broken group's cursor never gets there.
private suspend fun Session.removedFromLog(rooms: RoomServiceClient, group: ByteString, after: Long = Long.MAX_VALUE): Boolean = try {
    call { rooms.GetLog().execute(GetLogRequest(group_id = group, after_seq = after)) }
    false
} catch (e: ClientError.NotAllowed) {
    if (e.reason != REASON_DEVICE_REMOVED) throw e
    true
}

// The Welcome of a cancelled ask gives this device a new leaf, which then leaves: a request sent before it is read would
// call that leaf stuck.
private suspend fun MlsCrypto.mayHaveNewLeafUnread(earlier: OpenJoin?): Boolean =
    earlier != null && earlier.withdrawn && (earlier.copy_broken || broken(earlier.group_id.toByteArray()) != null)

// Whether this device's leaf is stuck in the room. The broken copy is deleted once a request is sent, so after that the
// earlier ask tells; a copy held since then is a whole one.
private suspend fun Session.inWithBrokenCopy(
    rooms: RoomServiceClient,
    crypto: MlsCrypto,
    group: ByteString,
    earlier: OpenJoin?,
    holdsGroup: Boolean,
    onRemoved: suspend () -> Unit,
): Boolean {
    if (crypto.broken(group.toByteArray()) == null) return !holdsGroup && earlier?.copy_broken == true
    if (!removedFromLog(rooms, group)) return true
    onRemoved()
    return false
}

private suspend fun Session.outOnServer(rooms: RoomServiceClient, group: ByteString): Boolean = try {
    removedFromLog(rooms, group)
} catch (e: ClientError.NotFound) {
    if (e.reason != REASON_GROUP_NOT_FOUND) throw e
    true
}

private fun GroupRow.sentLeaveIn(epoch: ULong) = leave_sent == epoch.toLong() + 1

private suspend fun MlsCrypto.owesLeave(row: GroupRow, id: ByteString): Boolean {
    val group = id.toByteArray()
    return row.leaving && broken(group) == null && !row.sentLeaveIn(epoch(group))
}

// The library queues a proposal before it is sent, so only the server's answer says that it has one. False when the epoch
// moved first.
private suspend fun Session.sendLeave(
    rooms: RoomServiceClient,
    crypto: MlsCrypto,
    store: MlsStore,
    id: ByteString,
    guard: LeaveGuard? = null,
    mayBeStored: suspend () -> Unit = {},
): Boolean {
    val group = id.toByteArray()
    fun row() = store.row(GROUP, id)?.let { GroupRow.ADAPTER.decode(it) }
    if (row()?.sentLeaveIn(crypto.epoch(group)) != false) return true
    val out = crypto.proposeLeave(group)
    var inDoubt = false
    try {
        underGuard(guard, { inDoubt = true }) {
            rooms.SendMessage().execute(SendMessageRequest(group_id = id, epoch = out.epoch, message = out.wire.toByteString()))
        }
    } catch (e: ClientError) {
        if (inDoubt || !e.provesNotStored()) mayBeStored()
        if (e is ClientError.Failed && e.reason == REASON_EPOCH_MOVED) return false
        throw e
    }
    mayBeStored()
    row()?.let { store.writeRows(listOf(rowOf(id, it.copy(leave_sent = out.epoch + 1)))) }
    return true
}

private suspend fun Session.underGuard(guard: LeaveGuard?, doubted: () -> Unit, send: suspend () -> Unit) = if (guard == null) {
    call(send)
} else {
    guard.leavingRoom { inDoubt ->
        callOrNotSent({
            inDoubt()
            doubted()
        }, send)
    }
}

// A server that lacks the call or refuses it keeps the account's routes: the room still goes from this device.
private suspend fun Session.leaveOnServer(rooms: RoomServiceClient, id: ByteString, log: Logger, guard: LeaveGuard? = null, forget: suspend () -> Unit) {
    suspend fun send() {
        val served = unlessMissing { rooms.LeaveGroup().execute(LeaveGroupRequest(id)) }
        if (!served) log.info("rooms_leave_unsupported")
    }
    suspend fun leave(inDoubt: () -> Unit = {}) = try {
        if (guard == null) call(::send) else callOrNotSent(inDoubt, ::send)
    } catch (e: ClientError) {
        if (!e.commitRefused()) throw e
        log.info("rooms_leave_refused", cause = e)
    }
    guard?.pass()
    if (guard == null) leave() else guard.leavingRoom(::leave)
    forget()
}

internal fun JoinRequest.macBy(secret: ByteString): ByteArray = joinRequestMac(
    secret.toByteArray(),
    group_id.toByteArray(),
    invite_id.toByteArray(),
    request_id.toByteArray(),
    joiner_account_id.toByteArray(),
    joiner_device_id.toByteArray(),
)

private suspend fun Session.requestJoin(rooms: RoomServiceClient, link: InviteLink, id: JoinRequestId, me: IdentityState.Ready, copyBroken: Boolean) {
    val asked = JoinRequest(
        group_id = link.group_id,
        invite_id = link.invite_id,
        request_id = id.bytes,
        joiner_account_id = me.account.bytes,
        joiner_device_id = me.device.bytes,
    )
    val mac = asked.macBy(link.secret).toByteString()
    write { rooms.RequestJoin().execute(RequestJoinRequest(link.group_id, link.invite_id, id.bytes, me.account.bytes, me.device.bytes, mac, copyBroken)) }
}

private fun openJoinOf(link: InviteLink, requestId: JoinRequestId, askedAt: com.squareup.wire.Instant, copyBroken: Boolean) = OpenJoin(
    link.group_id,
    link.invite_id,
    requestId.bytes,
    link.inviter_account_id,
    link.room_name,
    link.inviter_name,
    askedAt,
    copy_broken = copyBroken,
)

private fun MlsStore.waitingJoins(): Set<ByteString> = rows(JOIN).filterValues { !OpenJoin.ADAPTER.decode(it).withdrawn }.keys

// The server refuses what still waits on an invite within an hour of its end and keeps the refusal for LogRetention. A
// request older than any invite, with neither a Welcome nor a refusal there, has lost its answer.
private val JOIN_LIVES = MAX_INVITE_DAYS.days + 1.days

private fun MlsStore.expiredJoins(now: Instant): Map<ByteString, OpenJoin> = rows(JOIN).mapValues { OpenJoin.ADAPTER.decode(it.value) }
    .filterValues { !it.refused && !it.withdrawn && instantOf(checkNotNull(it.asked_at)) + JOIN_LIVES < now }

private fun joinedRow(open: OpenJoin?, asked: List<AskedInviter>, welcome: WelcomeView?, me: ByteString, leaveGoesOn: Boolean): GroupRow {
    val signer = signerOf(welcome)
    val answered = asked.firstOrNull { it.account == signer && signer != me }
    val withdrawn = !leaveGoesOn && (answered?.ended ?: (open?.withdrawn == true))
    return GroupRow(
        leaving = leaveGoesOn || withdrawn,
        withdrawn = withdrawn,
        inviter_account = answered?.account ?: open?.inviter_account ?: ByteString.EMPTY,
        inviter_name = answered?.name ?: open?.inviter_name.orEmpty(),
        adder_account = signer ?: ByteString.EMPTY,
    )
}

private fun signerOf(welcome: WelcomeView?): ByteString? = welcome?.signer?.account?.toByteString()

private fun stampRows(group: ByteString, row: GroupRow?, event: LogEvent, now: Instant): List<RowWrite> {
    val stamped = row?.after(event, now)?.takeIf { it != row } ?: return emptyList()
    return listOf(RowWrite(GROUP, group, GroupRow.ADAPTER.encodeByteString(stamped)))
}

// Records the ask; the result takes it back, for a request proven never stored.
private fun keepAsk(store: MlsStore, asked: AskedInviters, open: OpenJoin, replaced: OpenJoin?): () -> Unit {
    val earlier = listOf(RowWrite(JOIN, open.group_id, store.row(JOIN, open.group_id)), asked.restored(open.group_id, asked.row(open.group_id)))
    store.writeRows(listOf(RowWrite(JOIN, open.group_id, OpenJoin.ADAPTER.encodeByteString(open)), asked.asking(open.group_id, open, replaced)))
    return { store.writeRows(earlier) }
}

private fun rowOf(group: ByteString, row: GroupRow) = RowWrite(GROUP, group, GroupRow.ADAPTER.encodeByteString(row))

internal fun MlsStore.addedBy(group: ByteString): AccountId? =
    row(GROUP, group)?.let { GroupRow.ADAPTER.decode(it).adder_account }?.takeIf { it.size > 0 }?.let(::AccountId)

internal fun MlsStore.lastAddSeq(group: ByteString): Long = row(GROUP, group)?.let { GroupRow.ADAPTER.decode(it).last_add_seq } ?: 0

// An ended ask's Welcome is taken only to leave, so it does not answer a newer ask still open.
private fun joinedRows(group: ByteString, row: GroupRow, open: OpenJoin?): List<RowWrite> {
    val stillOpen = row.withdrawn && open?.withdrawn == false
    return listOfNotNull(rowOf(group, row), RowWrite(JOIN, group, null).takeUnless { stillOpen })
}

internal fun policyIn(extensions: List<GroupExtension>, leaves: List<Leaf>): RoomPolicy? =
    extensions.firstOrNull { it.kind == ROOM_POLICY_KIND }?.let { RoomPolicy.decode(it.data, leaves.map { leaf -> leaf.account.toByteString() }) }

private suspend fun LogSink.markRefused(store: MlsStore, group: ByteString, open: OpenJoin) = endJoin(store, group, open.copy(refused = true))

private fun MlsStore.groupRows(): Map<ByteString, GroupRow> = rows(GROUP).mapValues { GroupRow.ADAPTER.decode(it.value) }

private fun MlsStore.invites(): List<InviteRow> = rows(INVITE).values.map { InviteRow.ADAPTER.decode(it) }

private fun MlsStore.openJoin(group: ByteString): OpenJoin? = row(JOIN, group)?.let { OpenJoin.ADAPTER.decode(it) }

private suspend fun LogSink.markWithdrawn(store: MlsStore, group: ByteString, open: OpenJoin) = endJoin(store, group, open.copy(withdrawn = true))

private suspend fun LogSink.withdrawOpen(store: MlsStore, group: ByteString) {
    store.openJoin(group)?.takeIf { !it.withdrawn }?.let { markWithdrawn(store, group, it) }
}

private suspend fun LogSink.endJoin(store: MlsStore, group: ByteString, ended: OpenJoin) {
    val membership = store.row(GROUP, group)?.let { GroupRow.ADAPTER.decode(it) }
    val outside = membership?.withdrawn != false
    if (outside) left(group.toByteArray())
    val rows = if (outside && ended.withdrawn) listOf(store.endedAsks(group)) else emptyList()
    store.writeRows(listOf(RowWrite(JOIN, group, OpenJoin.ADAPTER.encodeByteString(ended))) + rows)
}

// What the server answered to a leave it did not take, null after one it took. A lost connection is thrown on.
private suspend fun refusalOf(leave: suspend () -> Unit): ClientError? = tellingLost({ failure, lost ->
    if (failure == ClientError.NotSent) throw ClientError.Offline
    if (lost || failure !is ClientError) throw failure
    failure
}) {
    leave()
    null
}

// Rooms are MLS groups. Everything MLS knows of a group (epoch, members, extensions, cursor, broken reason, pending proposals
// and the tag of a pending commit) is read from MlsCrypto. The rows of MlsStore only mark the groups this device holds and
// keep what MLS cannot: leaving, invites and open join requests. Every use case first brings the group to the head of its
// log, builds its intent from that state, and a commit that lost the epoch race is built again.
class Rooms(
    private val env: CoreEnv,
    private val rooms: GatedRoomService,
    private val session: Session,
    private val identity: Identity,
    private val store: MlsStore,
    private val random: RandomSource,
    private val origin: String,
    private val inviterName: () -> String,
    private val sink: LogSink = LogSink.None,
) {
    private val serial = Serial()
    private val removals = Removals(store)
    private val replacedLeaves = ReplacedLeaves(store)

    // Rooms whose log or server took this device's leaf and put none in its place, since the last leave began here.
    private val removed = mutableSetOf<ByteString>()
    private val asked = AskedInviters(store, env.clock)
    private val mutableState = MutableStateFlow(RoomsState())
    private var publishing: Job? = null

    val state: StateFlow<RoomsState> = mutableState.asStateFlow()

    private val mutableSynced = MutableStateFlow(false)

    val synced: StateFlow<Boolean> = mutableSynced.asStateFlow()

    private val mutableLoaded = MutableStateFlow(false)

    internal val loaded: StateFlow<Boolean> = mutableLoaded.asStateFlow()

    private val mutableStale = MutableStateFlow(emptyMap<ByteString, Duration?>())

    // The groups whose last catch-up failed or stopped at a missing chain, or whose Welcome could not be checked yet, for a
    // reason of their own, each with the wait that failure named.
    internal val stale: StateFlow<Map<ByteString, Duration?>> = mutableStale.asStateFlow()

    private val crypto: MlsCrypto get() = identity.crypto

    private val logs = RoomLogs(env, rooms, session, identity, ::markDiverged)

    private val admission = Admission(env, rooms, session, identity, store::invites, { groupRow(it) != null }, ::proposedLeaves, ::commit)

    val transport = RoomCommits(rooms, session, store)

    fun start() {
        publishing = env.scope.launch(env.dispatchers.default) {
            RoomsPublishing(env, identity).run(
                publish = { section(ALL_GROUPS) {} },
                reopened = { store.groupRows().keys.forEach { sink.reopened(it.toByteArray()) } },
            )
        }
    }

    fun close() {
        publishing?.cancel()
    }

    suspend fun create(name: String): RoomId {
        if (name.isBlank()) throw ClientError.Failed(RoomReason.NAME_EMPTY)
        val group = random.bytes(GROUP_ID_SIZE)
        val id = group.toByteString()
        return section(id.hex()) {
            val me = identity.state.value.requireReady().account
            val policy = RoomPolicy(name, listOf(PolicyMember(me.bytes, Role.ADMIN, 0)), InvitePolicy.MEMBERS, emptyList())
            val extensions = roomGroupExtensions(policy)
            val own = Leaf(0u, me.bytes.toByteArray(), identity.state.value.requireReady().device.bytes.toByteArray())
            if (RoomRules.created(extensions, listOf(own), 0) != Verdict.Accept) throw ClientError.Failed(RoomReason.CREATE_REFUSED)
            session.call { rooms.CreateGroup().execute(CreateGroupRequest(group_id = id)) }
            crypto.createGroup(group, extensions, listOf(heldRow(group)))
            RoomId(id)
        }
    }

    suspend fun invite(room: RoomId, maxUses: Int, ttl: Duration): String = section(room.bytes.hex()) {
        if (maxUses !in 1..MAX_INVITE_USES || ttl <= Duration.ZERO || ttl > MAX_INVITE_DAYS.days) throw ClientError.Failed(RoomReason.INVITE_OPTIONS)
        val me = identity.state.value.requireReady().account
        syncGroup(room.bytes)
        requireLive(room.bytes)
        val policy = policyOf(room.bytes.toByteArray()) ?: throw ClientError.Failed(RoomReason.BROKEN)
        if (!mayAdd(policy, me)) throw ClientError.NotAllowed(RoomReason.INVITE_NOT_ALLOWED)
        val inviteId = random.bytes(INVITE_ID_SIZE).toByteString()
        val secret = random.bytes(INVITE_SECRET_SIZE).toByteString()
        val expected = env.clock.now() + ttl
        val seq = (store.invites().maxOfOrNull { it.seq } ?: 0L) + 1
        val epoch = crypto.epoch(room.bytes.toByteArray()).toLong()
        val invite = InviteRow(inviteId, room.bytes, secret, maxUses, wireOf(expected), 0, emptyList(), seq, false, me.bytes, epoch)
        store.putRow(INVITE, inviteId, InviteRow.ADAPTER.encodeByteString(invite))
        try {
            val request = RegisterInviteRequest(group_id = room.bytes, invite_id = inviteId, lifetime = wireDuration(ttl))
            val registered = session.call { rooms.RegisterInvite().execute(request) }
            val expires = registered.expires_at ?: throw ClientError.Failed(RoomReason.INVITE_OPTIONS)
            store.putRow(INVITE, inviteId, InviteRow.ADAPTER.encodeByteString(invite.copy(expires_at = expires)))
        } catch (e: ClientError) {
            store.removeRow(INVITE, inviteId)
            throw e
        }
        InviteLink(origin, room.bytes, inviteId, secret, me.bytes, policy.name, inviterName()).toText()
    }

    suspend fun revokeInvite(room: RoomId, invite: InviteSeq) = section(room.bytes.hex()) {
        val row = store.invites().firstOrNull { it.group_id == room.bytes && it.seq == invite.value } ?: throw ClientError.Failed(RoomReason.INVITE_MISSING)
        unlessGone { admission.retire(row) }
        store.putRow(INVITE, row.invite_id, InviteRow.ADAPTER.encodeByteString(row.copy(revoked = true)))
    }

    suspend fun dismissRemoval(room: RoomId) = section(room.bytes.hex()) { removals.dismiss(room.bytes) }

    suspend fun dismissRefusal(room: RoomId) = section(room.bytes.hex()) {
        val open = store.openJoin(room.bytes)?.takeIf { it.refused } ?: return@section
        store.putRow(JOIN, room.bytes, OpenJoin.ADAPTER.encodeByteString(open.copy(refusal_seen = true)))
    }

    internal suspend fun forwarded(room: RoomId, addSeq: Long) = section("forwarded") {
        updateGroup(room.bytes) { it.copy(forwarded_add_seq = maxOf(it.forwarded_add_seq, addSeq)) }
    }

    fun preview(link: String): InvitePreviewView {
        val parsed = parseInviteLink(link)
        return InvitePreviewView(parsed.server, RoomName(parsed.room_name), AccountName(parsed.inviter_name))
    }

    fun newRequestId(): JoinRequestId = JoinRequestId(random.bytes(INVITE_ID_SIZE).toByteString())

    // Sends the join request and keeps it open; the room shows as joining until the inviter's Welcome is accepted.
    suspend fun join(link: String, requestId: JoinRequestId, sent: suspend (RoomId) -> Unit): RoomId {
        val parsed = parseInviteLink(link)
        if (parsed.server.trimEnd('/') != origin.trimEnd('/')) throw ClientError.InvalidCode(RoomReason.OTHER_SERVER)
        return section(parsed.group_id.hex()) {
            val me = identity.state.value.requireReady()
            if (crypto.mayHaveNewLeafUnread(store.openJoin(parsed.group_id))) acceptWelcomes()
            if (groupRow(parsed.group_id) != null && crypto.broken(parsed.group_id.toByteArray()) == null && stillHeld(parsed.group_id)) {
                return@section RoomId(parsed.group_id).also { sent(it) }
            }
            val earlier = store.openJoin(parsed.group_id)
            val copyBroken = session.inWithBrokenCopy(rooms, crypto, parsed.group_id, earlier, holdsGroup = groupRow(parsed.group_id) != null) {
                sink.left(parsed.group_id.toByteArray())
                store.writeRows(listOf(asked.ended(parsed.group_id)))
            }
            val open = openJoinOf(parsed, requestId, wireOf(env.clock.now()), copyBroken)
            val takeBack = keepAsk(store, asked, open, earlier)
            try {
                session.requestJoin(rooms, parsed, requestId, me, open.copy_broken)
            } catch (e: ClientError) {
                if (!e.provesNotStored()) throw e
                takeBack()
                if (!admittedByEarlierRequest(parsed.group_id)) throw e
                return@section RoomId(parsed.group_id).also { sent(it) }
            }
            val kept = groupRow(parsed.group_id)
            if (kept != null && !crypto.owesLeave(kept, parsed.group_id)) forget(parsed.group_id, left = false)
            RoomId(parsed.group_id).also { sent(it) }
        }
    }

    // The Welcome for an earlier request may wait already, so a refusal is believed only after the Welcomes are read.
    private suspend fun admittedByEarlierRequest(group: ByteString): Boolean {
        if (store.openJoin(group)?.takeIf { !it.refused && !it.withdrawn } == null) return false
        acceptWelcomes()
        return held(group) && groupRow(group)?.leaving == false
    }

    fun mayBeHeld(room: RoomId, requestId: JoinRequestId): Boolean = store.openJoin(room.bytes)?.takeIf { !it.refused }?.request_id == requestId.bytes

    // The request may have reached the server: the row stays, so that the Welcome is taken and the own leaf leaves.
    suspend fun withdrawJoin(room: RoomId, requestId: JoinRequestId, stillCancelled: () -> Boolean) = section(room.bytes.hex()) {
        store.openJoin(room.bytes)?.takeIf { it.request_id == requestId.bytes && stillCancelled() }?.let { sink.markWithdrawn(store, room.bytes, it) }
    }

    // Own siblings leave inline first, then the own leaf is proposed; every epoch proposes it again until a commit removes it.
    // The last account in the group tells the server and deletes its state.
    suspend fun leave(room: RoomId) = section(room.bytes.hex()) { leaveLocked(room.bytes) }

    // Taking back a request to join is only local, so a guarded leave, which can be called off, keeps it until the server may have
    // taken the room away. `dropJoins` runs under the section and must not enter it.
    suspend fun leaveAll(guard: LeaveGuard?, dropJoins: suspend (RoomId) -> Unit = {}) = section(ALL_GROUPS) {
        val accountGroup = accountGroupId(identity.state.value.requireReady().account).toByteString()
        val requested = if (guard == null) store.waitingJoins() else emptySet()
        var failing = false
        for (id in store.groupRows().keys + requested - accountGroup) {
            val taking = guard?.let(::RoomGuard)
            if (taking == null) dropJoins(RoomId(id))
            val drop = suspend { sink.withdrawOpen(store, id).also { dropJoins(RoomId(id)) } }
            val refusal = refusalOf { taking.dropping(drop) { leaveLocked(id, taking) } } ?: continue
            if (refusal == ClientError.Offline && guard == null) throw refusal
            if (refusal == ClientError.Offline && guard?.leavesBehind(id) == false) failing = true else env.log.info("rooms_leave_failed", cause = refusal)
        }
        if (failing) throw ClientError.Offline
    }

    suspend fun kick(room: RoomId, account: AccountId) = admin(room) { _, members ->
        if (account == identity.state.value.requireReady().account) throw ClientError.Failed(RoomReason.KICK_SELF)
        val gone = members.filter { it.account.toByteString() == account.bytes }.map { it.index }
        val epoch = crypto.epoch(room.bytes.toByteArray()).toLong() + 1
        if (gone.isEmpty()) null else Plan(remove = gone, policy = { it.kicking(account.bytes, epoch) })
    }

    suspend fun removeOwnDevice(room: RoomId, device: DeviceId) = section(room.bytes.hex()) {
        val me = identity.state.value.requireReady().account
        commit(room.bytes) { _, members ->
            val own = crypto.ownLeaf(room.bytes.toByteArray())
            val leaves = members.filter { it.account.toByteString() == me.bytes && it.key.toByteString() == device.bytes && it.index != own }.map { it.index }
            Plan(remove = leaves).takeIf { leaves.isNotEmpty() }
        }
        tend(room.bytes)
    }

    suspend fun setRole(room: RoomId, account: AccountId, role: Role) = admin(room) { policy, _ ->
        if (policy.role(account.bytes) == null || policy.role(account.bytes) == role) {
            null
        } else {
            Plan(policy = { p -> p.copy(members = p.members.map { if (it.account == account.bytes) it.copy(role = role) else it }) })
        }
    }

    // Takes the device out of the account group and adds it back with a fresh Welcome. A failure after the removal leaves the
    // device out until the next try or the next pass over the group; both add it.
    suspend fun readdToAccountGroup(device: DeviceId) {
        val group = accountGroupId(identity.state.value.requireReady().account)
        val id = group.toByteString()
        section(id.hex()) {
            if (!identity.upkeep.isOtherOwnDevice(device)) throw ClientError.Failed(RoomReason.RECONNECT_TARGET)
            var removed = false
            repeat(COMMIT_TRIES) {
                syncGroup(id)
                requireLive(id)
                removed = removed || identity.upkeep.removeLeafOf(group, device)
                if (removed) {
                    tend(id)
                    if (identity.upkeep.holdsLeafOf(group, device)) return@section
                }
            }
            throw ClientError.Failed(RoomReason.BUSY)
        }
    }

    suspend fun setName(room: RoomId, name: String) {
        if (name.isBlank()) throw ClientError.Failed(RoomReason.NAME_EMPTY)
        admin(room) { policy, _ -> if (policy.name == name) null else Plan(policy = { it.copy(name = name) }) }
    }

    // The row of a group this device creates, written in the same write as the group's MLS state.
    internal fun heldRow(group: ByteArray): RowWrite = RowWrite(GROUP, group.toByteString(), GroupRow.ADAPTER.encodeByteString(renewedRow(env.clock.now())))

    // Every commit of a group runs inside committing; transport.send and syncCommitted are reached only from there.
    // No publish on exit: identity upkeep gets here before start(). readLog publishes the one field read from the account group.
    internal suspend fun <T> committing(group: ByteArray, block: suspend () -> T): T = serial.run(group.toByteString().hex()) { block() }

    internal suspend fun syncCommitted(group: ByteArray) {
        readLog(group.toByteString())
    }

    // The full pass, on a stream open: the logs of the held groups first, then the Welcomes, so a Welcome that re-adds this
    // device finds the old state gone. A group that throws is logged and the others go on.
    internal suspend fun refresh(): ClientError? {
        val unanswered = section(ALL_GROUPS) {
            for (id in store.groupRows().keys) tendGroup(id)
            acceptWelcomes()
            admission.answerJoinRequests()
        }
        mutableSynced.value = true
        return unanswered
    }

    // The logs of the groups a writer touched, without the full pass.
    // Returns the groups whose log holds nothing this device has not read; one it cannot read any more is among them.
    internal suspend fun catchUp(groups: Collection<ByteString>): Set<ByteString> = section(ALL_GROUPS) {
        buildSet { for (id in groups) tendGroup(id, onRead = { add(id) }) }
    }

    // A log notice of one group. A held one is tended even with the cursor already at seq: whoever read the log that far may
    // have left a proposal uncommitted. A group not held after that, broken or just removed, may have a Welcome waiting.
    internal suspend fun onGroupLog(group: ByteArray, seq: Long) = section(group.toByteString().hex()) {
        val id = group.toByteString()
        if (groupRow(id) != null) tendGroup(id, fetch = id in stale.value || seq == SEQ_UNSTATED || seq > (crypto.cursor(group) ?: 0L))
        if (groupRow(id) == null || !held(id)) acceptWelcomes()
    }

    internal suspend fun retend(id: ByteString) = section(id.hex()) {
        val failure = tendGroup(id)
        if (failure == null && !held(id)) acceptWelcomes()
        if (failure != null) throw failure
        if (id in stale.value) throw ClientError.Offline
    }

    internal suspend fun onJoinRequest(): ClientError? = section(ALL_GROUPS) { admission.answerJoinRequests() }

    private suspend fun tendGroup(id: ByteString, fetch: Boolean = true, onRead: () -> Unit = {}): Exception? = contained(id) {
        val ending = if (fetch) syncGroup(id) else null
        if (ending == LogEnding.Done) onRead()
        tend(id)
        ending == LogEnding.Stalled
    }

    // A lost connection and a lost MLS state are not the group's own failures, so they reach the caller.
    private suspend fun contained(id: ByteString, stalls: suspend () -> Boolean): Exception? = tellingLost({ e, lost ->
        groupFailed(id, e, lost)
        e
    }) {
        val stalled = stalls()
        mutableStale.update { if (stalled) it + (id to null) else it - id }
        null
    }

    private fun groupFailed(id: ByteString, e: Exception, lost: Boolean) {
        if (lost || e is CancellationException || e is MlsStateLost) throw e
        env.log.warn("rooms_group_failed", "group" to id.hex(), cause = e)
        mutableStale.update { it + (id to e.namedWait()) }
    }

    private suspend fun admin(room: RoomId, build: suspend (RoomPolicy, List<Leaf>) -> Plan?) = section(room.bytes.hex()) {
        val me = identity.state.value.requireReady().account
        commit(room.bytes) { policy, members ->
            if (policy.role(me.bytes) != Role.ADMIN) throw ClientError.NotAllowed(RoomReason.NOT_ADMIN)
            build(policy, members)
        }
    }

    private suspend fun leaveLocked(id: ByteString, guard: LeaveGuard? = null) {
        val me = identity.state.value.requireReady().account
        val open = store.openJoin(id)?.takeIf { !it.withdrawn }
        if (open != null && guard == null) sink.markWithdrawn(store, id, open)
        if (groupRow(id) == null) {
            if (open == null) throw ClientError.NotFound(RoomReason.NOT_FOUND)
            return
        }
        removed -= id
        repeat(COMMIT_TRIES) {
            syncGroup(id)
            if (groupRow(id) != null && leaveByLeaf(id, me, guard) || takenOut(id)) return
        }
        throw ClientError.Failed(RoomReason.BUSY)
    }

    // False when the rules refuse a commit of this device.
    private suspend fun removeSiblings(id: ByteString, me: AccountId, guard: LeaveGuard?): Boolean {
        val own = crypto.ownLeaf(id.toByteArray())
        fun siblingsIn(members: List<Leaf>) = members.filter { it.account.toByteString() == me.bytes && it.index != own }.map { it.index }
        if (siblingsIn(crypto.members(id.toByteArray())).isEmpty()) return true
        var staged = false
        return try {
            commit(id) { _, members ->
                guard?.pass()
                Plan(remove = siblingsIn(members)).also { staged = true }
            }
            true
        } catch (e: ClientError.NotSent) {
            // Not a commit staged earlier: the server may have that one.
            if (guard != null && staged) crypto.clearPendingCommit(id.toByteArray(), transport.unstage(id.toByteArray()))
            throw e
        } catch (e: ClientError.Failed) {
            if (e.reason != RoomReason.COMMIT_REFUSED) throw e
            false
        }
    }

    // False when the log moved, or took this device's leaf, before the leave was done. A guarded leave can still be called
    // off, so it is stored only once the server may have it. Any other is stored before the first commit: a device that
    // stopped after its siblings were out would stay in and add them back.
    private suspend fun leaveByLeaf(id: ByteString, me: AccountId, guard: LeaveGuard?): Boolean {
        if (crypto.broken(id.toByteArray()) != null) {
            session.leaveOnServer(rooms, id, env.log, guard) { forget(id, ended = true) }
            return true
        }
        return unlessLeafGone({ readLog(id).let { groupRow(id) == null } }) {
            if (guard == null && crypto.members(id.toByteArray()).size > 1) storeLeave(id)
            if (!leaveWithSiblings(id, me, guard, ended = true)) return false
        }
    }

    private suspend fun storeLeave(id: ByteString) {
        val row = groupRow(id) ?: return
        sink.left(id.toByteArray())
        store.writeRows(listOf(rowOf(id, row.copy(leaving = true)), asked.ended(id)))
        publish()
    }

    // `ended` closes the asks too; a leave resumed later leaves them alone, one may be newer than the leave.
    private suspend fun leaveWithSiblings(id: ByteString, me: AccountId, guard: LeaveGuard?, ended: Boolean): Boolean {
        val mayCommit = removeSiblings(id, me, guard)
        if (groupRow(id) == null) return false
        val alone = crypto.members(id.toByteArray()).all { it.account.toByteString() == me.bytes }
        if (alone || !mayCommit) {
            session.leaveOnServer(rooms, id, env.log, guard) { forget(id, ended = ended) }
            return true
        }
        if (guard == null) {
            if (held(id)) session.sendLeave(rooms, crypto, store, id)
            return true
        }
        guard.pass()
        return held(id) && session.sendLeave(rooms, crypto, store, id, guard) { storeLeave(id) }
    }

    // A late admission replaces this device's leaf: the person is still in, by a Welcome that waits. False when it is taken
    // and the leave goes on from the new leaf. A leave that cannot go on ends the asks, or that Welcome would undo it.
    private suspend fun takenOut(id: ByteString): Boolean {
        try {
            if (id in removed || session.outOnServer(rooms, id)) return true
            acceptWelcomes()
            if (groupRow(id) == null && !session.outOnServer(rooms, id)) throw ClientError.Failed(RoomReason.BUSY)
            return groupRow(id) == null
        } finally {
            if (groupRow(id) == null) store.writeRows(listOf(asked.ended(id)))
        }
    }

    // Until the own leave is sent the siblings may still be in. Once out, no other account admits one while this leaf is there
    // (RoomRules.mayRemoveOther, replacedByAdmitting). A join taken back is the wait of this device alone.
    private suspend fun goOnLeaving(id: ByteString, row: GroupRow) {
        if (row.leave_sent == 0L && !row.withdrawn) {
            leaveWithSiblings(id, identity.state.value.requireReady().account, guard = null, ended = false)
        } else {
            session.sendLeave(rooms, crypto, store, id)
        }
    }

    private suspend fun tend(id: ByteString) {
        val row = groupRow(id) ?: return
        val group = id.toByteArray()
        if (!held(id)) return
        val proposed = proposedLeaves(group)
        when {
            row.leaving && crypto.members(group).all { it.index in proposed } -> {
                session.leaveOnServer(rooms, id, env.log) { forget(id) }
                return
            }
            row.leaving -> goOnLeaving(id, row)
            proposed.isNotEmpty() -> commit(id) { _, _ -> Plan() }
        }
        removeGone(id)
        if (!held(id) || row.leaving) return
        if (accountGroupId(identity.state.value.requireReady().account).contentEquals(group)) {
            identity.upkeep.addMissingOwnDevices(group)
            if (leafDue(id)) identity.upkeep.renewLeaf(group)
        } else {
            val claimed = identity.upkeep.missingOwnDevices(group)
            if (claimed.isNotEmpty() || leafDue(id)) identity.upkeep.aloneOnRefusal(claimed) { batch -> commit(id) { _, _ -> Plan(add = batch) } }
        }
    }

    // Read after the other commits of the pass: any of them that merged has renewed the leaf already.
    private suspend fun leafDue(id: ByteString): Boolean {
        val row = groupRow(id) ?: return false
        return held(id) && row.leafDue(env.clock.now(), crypto.epochSends(id.toByteArray()), env.sendsPerLeaf)
    }

    // The groups no notice or reconnect has tended since their leaf fell due.
    internal suspend fun renewDueLeaves() = section(ALL_GROUPS) {
        for (id in store.groupRows().keys.filter { leafDue(it) }) tendGroup(id)
    }

    private suspend fun removeGone(id: ByteString) {
        val group = id.toByteArray()
        if (!held(id)) return
        val ownIndex = crypto.ownLeaf(group)
        val gone = crypto.members(group).filter { it.index != ownIndex && leftTheChain(it) }.map { it.index }
        if (gone.isEmpty()) return
        commit(id) { _, members ->
            val leaves = members.filter { it.index in gone && leftTheChain(it) }.map { it.index }
            Plan(remove = leaves).takeIf { leaves.isNotEmpty() }
        }
    }

    private fun leftTheChain(leaf: Leaf): Boolean = identity.upkeep.leftTheChain(leaf)

    // The leaves with a pending by-reference Remove in the current epoch; a leave proposal is the Remove of its own leaf.
    private suspend fun proposedLeaves(group: ByteArray): List<UInt> = removeProposals(crypto.pendingProposals(group))

    // The intent is derived from the group at the head of its log; a commit the DS refused as stale is built again.
    private suspend fun commit(id: ByteString, build: suspend (RoomPolicy, List<Leaf>) -> Plan?) {
        val group = id.toByteArray()
        repeat(COMMIT_TRIES) {
            syncGroup(id)
            requireLive(id)
            val view = crypto.view(group)
            val held = view.extensions
            val policy = policyIn(held, view.members) ?: throw ClientError.Failed(RoomReason.BROKEN)
            val members = view.members
            val plan = build(policy, members) ?: return
            val own = view.ownLeaf
            val byReference = removeProposals(view.proposals).filter { it != own && members.any { m -> m.index == it } }
            val remove = (plan.remove + byReference).distinct()
            val inline = plan.remove.filter { it !in byReference }
            val added = plan.add.map { it.leaf }
            val after = plan.policy(
                derivedPolicy(
                    policy,
                    (members.filter { it.index !in remove } + added).map { it.account.toByteString() }.toSet(),
                    added.map { it.account.toByteString() },
                    view.epoch + 1,
                ),
            )
            val extensions = held.filter { it.kind != ROOM_POLICY_KIND } + GroupExtension(ROOM_POLICY_KIND, after.encode())
            val addressed = plan.add.map { Addressed(it.device, it.leaf.account, sha256(it.keyPackage)) }
            val dropped = members.filter { it.index in remove }
            val sent = identity.upkeep.adding(group, plan.add) {
                logs.stageAccepted(group, held) { rules ->
                    crypto.commit(
                        group,
                        CommitIntent(plan.add.map { it.keyPackage }, inline, extensions, true),
                        CommitTag.ADAPTER.encode(plan.tag),
                        rules,
                        transport.stage(group, addressed, dropped.map { DeviceRef(it.account.toByteString(), it.key.toByteString()) }),
                    )
                }
                transport.sendOrClear(crypto, group)
            }
            if (sent) {
                readLog(id)
                return
            }
        }
        throw ClientError.Failed(RoomReason.BUSY)
    }

    private suspend fun syncGroup(id: ByteString): LogEnding? {
        if (groupRow(id) == null) return LogEnding.Done
        val group = id.toByteArray()
        if (crypto.broken(group) != null) {
            dropQueue(id)
            return LogEnding.Done
        }
        if (crypto.commitTag(group) != null) transport.sendStaged(crypto, group, env.log)
        val ending = readLog(id)
        return if (id in removed || crypto.broken(group) != null) LogEnding.Done else ending
    }

    // Null when there was no log to read.
    private suspend fun readLog(id: ByteString): LogEnding? {
        if (groupRow(id) == null) return null
        val group = id.toByteArray()
        if (crypto.broken(group) != null) return null
        val cursor = crypto.cursor(group)
        if (cursor == null) {
            forget(id)
            return null
        }
        val run = try {
            val fetched = logs.fetch(id, cursor)
            logs.of(group).run(group, fetched.entries, countingSink, fetched.expiredSeq)
        } catch (e: ClientError.NotAllowed) {
            if (e.reason != REASON_DEVICE_REMOVED) throw e
            forgetRemoved(id)
            return null
        }
        sink.applied(group, run.events)
        if (run.ending is LogEnding.Removed) {
            if (!run.ending.replaced) removed += id
            forget(id)
        }
        if (run.ending is LogEnding.Broken) dropQueue(id)
        publish()
        return run.ending
    }

    private suspend fun forgetRemoved(id: ByteString) {
        removed += id
        forget(id, ended = groupRow(id)?.leaving == false)
        publish()
    }

    private suspend fun stillHeld(id: ByteString): Boolean {
        readLog(id)
        if (groupRow(id)?.leaving != false) return false
        val cursor = crypto.cursor(id.toByteArray()) ?: return false
        val gone = session.removedFromLog(rooms, id, cursor)
        if (gone) forgetRemoved(id)
        return !gone
    }

    // A group leaves the device here: queued writes and content first, then the MLS state and the rows in one write. A
    // broken group keeps its row; dropQueue clears what was queued for it.
    private suspend fun forget(id: ByteString, left: Boolean = true, ended: Boolean = false) {
        val group = id.toByteArray()
        if (left) sink.left(group)
        sink.gone(group) {
            logs.drop(id)
            val asks = if (ended) listOf(asked.ended(id)) else emptyList()
            crypto.deleteGroup(group, rows = listOf(RowWrite(GROUP, id, null), rooms.joins.forgotten(id)) + transport.unstage(group) + asks)
        }
    }

    // outbox.pb is a file of its own, so the queue cannot go in the write that breaks the group. Once only: what the person
    // writes into a broken account group later is shown from the queue.
    private suspend fun dropQueue(id: ByteString) {
        if (groupRow(id)?.drop_queue != true) return
        sink.gone(id.toByteArray())
        updateGroup(id) { it.copy(drop_queue = false) }
    }

    private fun unstageRows(group: ByteArray, event: LogEvent): List<RowWrite> =
        if (event.processed is Processed.Commit || event.processed is Processed.OwnCommitMerged) transport.unstage(group) else emptyList()

    private val countingSink = object : LogSink by sink {
        override fun rows(group: ByteArray, event: LogEvent): List<RowWrite> {
            val id = group.toByteString()
            val failed = { e: Exception -> env.log.error("rooms_rows_failed", "group" to id.hex(), "seq" to event.seq, cause = e) }
            return rowsOrNone(failed) { sink.rows(group, event) } +
                rowsOrNone(failed) { inviteUseRows(event, store::invites) } +
                rowsOrNone(failed) { unstageRows(group, event) } +
                rowsOrNone(failed) { stampRows(group.toByteString(), groupRow(group.toByteString()), event, env.clock.now()) } +
                rowsOrNone(failed) { removals.rows(id, groupRow(id), event) + replacedLeaves.rows(id, groupRow(id), event) } +
                rowsOrNone(failed) { asked.rows(id, groupRow(id), event) }
        }

        override suspend fun broken(group: ByteArray): List<RowWrite> {
            val id = group.toByteString()
            val name = policyOf(group)?.name.orEmpty()
            val row = groupRow(id)?.copy(name = name, drop_queue = true)
            return transport.unstage(group) + listOfNotNull(row?.let { RowWrite(GROUP, id, GroupRow.ADAPTER.encodeByteString(it)) })
        }
    }

    private suspend fun acceptWelcomes() {
        val pending = session.call { rooms.GetWelcomes().execute(GetWelcomesRequest()) }
        val outcomes = pending.welcomes.associate { it.id to accept(it) }
        val unread = pending.welcomes.filter { outcomes[it.id] == Outcome.RETRY }.map { it.group_id }
        mutableStale.update { it + (unread - it.keys).associateWith { null } }
        val joined = outcomes.filterValues { it == Outcome.HELD }.keys.toList()
        val rejected = outcomes.filterValues { it == Outcome.REJECTED }.keys.toList()
        if (joined.isNotEmpty() || rejected.isNotEmpty()) ack(joined, rejected)
        for (refusal in pending.refusals) {
            store.openJoin(refusal.group_id)?.takeIf { it.request_id == refusal.request_id }?.let { sink.markRefused(store, refusal.group_id, it) }
        }
        val welcomed = pending.welcomes.mapTo(mutableSetOf()) { it.group_id }
        for ((group, open) in store.expiredJoins(env.clock.now()) - welcomed) sink.markRefused(store, group, open)
    }

    private suspend fun ack(joined: List<Long>, rejected: List<Long>) {
        session.call { rooms.AckWelcomes().execute(AckWelcomesRequest(joined_ids = joined, rejected_ids = rejected)) }
        rooms.joins.acked(joined + rejected)
    }

    // ACKED: joined and reported before the first write, because the server refuses a write of a device it has not
    // confirmed. HELD: the group was already held. RETRY stays unreported and pending on the server, and its group is stale.
    private enum class Outcome { ACKED, HELD, REJECTED, RETRY }

    // A Welcome is accepted only for a group this device holds no state of, from the inviter of an open request or from an
    // active device of its own account; anything else is refused and its KeyPackage key goes with the refused join.
    private suspend fun accept(welcome: PendingWelcome): Outcome {
        val me = identity.state.value.requireReady()
        if (held(welcome.group_id)) {
            // The held state may end at a removal not read yet, and this Welcome is the way back in: only the whole log
            // tells. It is read and not tended: the server refuses the commits of a device it has not confirmed.
            val current = tellingLost({ e, lost ->
                groupFailed(welcome.group_id, e, lost)
                null
            }) { readLog(welcome.group_id) } == LogEnding.Done
            if (held(welcome.group_id)) return if (current) Outcome.HELD else Outcome.RETRY
        }
        val open = store.openJoin(welcome.group_id)
        val asks = asked.of(welcome.group_id, open)
        // A broken room never reads its removal, so an ask older than the break may be one the person has ended since.
        val counted = if (crypto.broken(welcome.group_id.toByteArray()) == null) asks else asks.filter { it.account == open?.inviter_account }
        val own = Leaf(0u, me.account.bytes.toByteArray(), me.device.bytes.toByteArray())
        var seen: WelcomeView? = null
        for (fresh in listOf(false, true)) {
            val leafFacts = logs.factsOf(fresh)
            val rules = groupRules(
                onCommit = { Verdict.Refuse(Refusal.GROUP_KIND_MISMATCH) },
                onWelcome = { view ->
                    seen = view
                    logs.welcomeVerdict(view, own, counted.mapTo(mutableSetOf()) { it.account }, fresh, leafFacts)
                },
            )
            try {
                crypto.join(welcome.welcome.toByteArray(), 0L, rules) {
                    val row = joinedRow(open, counted, seen, me.account.bytes, replacedLeaves.goesOn(welcome.group_id, seen, open))
                    joinedRows(welcome.group_id, row, open) + asked.joined(welcome.group_id, asks, wanted = !row.leaving) +
                        rooms.joins.joined(welcome.group_id, welcome.id) + replacedLeaves.cleared(welcome.group_id) +
                        listOfNotNull(removals.cleared(welcome.group_id).takeUnless { row.withdrawn }) + earlierDevices(welcome.group_id, seen, me)
                }
                ack(listOf(welcome.id), emptyList())
                tendGroup(welcome.group_id)
                return Outcome.ACKED
            } catch (e: MlsException.GroupExists) {
                putGroup(welcome.group_id, groupRow(welcome.group_id) ?: joinedRow(open, counted, seen, me.account.bytes, leaveGoesOn = false))
                return Outcome.HELD
            } catch (e: MlsException.Retry) {
                val signer = signerOf(seen)?.let { AccountId(it) }
                if (!fresh && !logs.refreshChains(leafFacts.missed() + setOfNotNull(signer))) return Outcome.RETRY
            } catch (e: MlsException) {
                open?.let { sink.markRefused(store, welcome.group_id, it) }
                env.log.warn("rooms_welcome_refused", cause = e)
                return Outcome.REJECTED
            }
        }
        return Outcome.RETRY
    }

    private suspend fun requireLive(id: ByteString) {
        if (groupRow(id) == null) throw ClientError.NotFound(RoomReason.NOT_FOUND)
        if (crypto.broken(id.toByteArray()) != null) throw ClientError.Failed(RoomReason.BROKEN)
    }

    private suspend fun held(id: ByteString): Boolean = crypto.held(id.toByteArray())

    private suspend fun policyOf(group: ByteArray): RoomPolicy? = crypto.standing(group).policy()

    private fun Standing.policy(): RoomPolicy? = policyIn(extensions, members)

    private suspend fun policyOf(id: ByteString): RoomPolicy? = policyOf(id.toByteArray())

    private fun groupRow(id: ByteString): GroupRow? = store.row(GROUP, id)?.let { GroupRow.ADAPTER.decode(it) }

    private fun markDiverged(id: ByteString, name: String) {
        updateGroup(id) { it.copy(diverged = name) }
    }

    private fun putGroup(id: ByteString, row: GroupRow) = store.putRow(GROUP, id, GroupRow.ADAPTER.encodeByteString(row))

    // A held row is changed only here: one read before a suspension is stale, the log run stamps it.
    private fun updateGroup(id: ByteString, change: (GroupRow) -> GroupRow) {
        val row = groupRow(id) ?: return
        val changed = change(row)
        if (changed != row) putGroup(id, changed)
    }

    // What a section wrote is published on every way out of it, so a mutation of the listed rooms runs here and not in serial.
    private suspend fun <T> section(label: String, block: suspend () -> T): T = serial.run(label) {
        var done = false
        try {
            block().also { done = true }
        } finally {
            withContext(NonCancellable) { if (done) publish() else publishAfterFailure() }
        }
    }

    private suspend fun publishAfterFailure() = catchNonCancel({ e -> env.log.warn("rooms_publish_failed", cause = e) }) { publish() }

    private suspend fun publish() {
        val byGroup = store.invites().groupBy { it.group_id }
        val ready = identity.state.value as? IdentityState.Ready
        val accountGroup = ready?.let { accountGroupId(it.account).toByteString() }
        val groups = store.groupRows()
        val open = store.rows(JOIN).filterKeys { groups[it]?.withdrawn != false }.mapValues { OpenJoin.ADAPTER.decode(it.value) }
        val held = if (ready != null) {
            groups.filter { (id, row) -> !row.withdrawn && id != accountGroup }.map { (id, row) ->
                val standing = crypto.standing(id.toByteArray())
                RoomId(id) to row.toEntry(standing.policy(), standing.broken?.let(RefusalNames::of), byGroup[id].orEmpty())
            }
        } else {
            emptyList()
        }
        val waiting = open.filterValues { !it.withdrawn }.map { (id, join) -> RoomId(id) to join.toEntry() }
        val accountGroupAddSeq = groups[accountGroup]?.last_add_seq ?: 0
        val published = RoomsState((held + waiting).toMap(), accountGroupAddSeq, removals.shown(groups.filterValues { !it.withdrawn }.keys))
        mutableState.value = published
        if (ready != null) mutableLoaded.value = true
    }
}
