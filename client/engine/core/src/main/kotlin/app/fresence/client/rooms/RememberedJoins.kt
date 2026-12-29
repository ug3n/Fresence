package app.fresence.client.rooms

import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireOf
import app.fresence.client.rpc.IN_DOUBT_REASONS
import app.fresence.client.rpc.OutboxLoop
import app.fresence.client.rpc.REASON_CONFLICT
import app.fresence.client.rpc.SendOutcome
import app.fresence.client.rpc.provesNotStored
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.store.OutboxStore
import app.fresence.client.store.errorOf
import app.fresence.client.store.refusalOf
import app.fresence.model.ClientError
import app.fresence.model.JoinResult
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.parseInviteLink
import fresence.local.v1.RememberedJoin
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

// Joins by invite link the server has not answered. Each is queued in the outbox before its first send, so a kill or a
// cancelled caller loses none, and key exchange, room refresh and posts do not see it until the join went through. A send
// without an answer may have arrived, so only the person takes its open request back, and that only as withdrawn.
class RememberedJoins(
    private val env: CoreEnv,
    private val outbox: OutboxStore,
    private val rooms: Rooms,
    reconnect: Reconnect,
    private val joined: suspend (RoomId) -> Unit,
) {
    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])
    private val online = MutableStateFlow(false)
    private val sending = MutableStateFlow<Map<String, Deferred<Result<RoomId>>>>(emptyMap())
    private val asking = MutableStateFlow<List<String>>(emptyList())
    private val queue = OutboxLoop(
        name = "remembered_joins",
        log = env.log,
        pace = env.pace,
        reconnect = reconnect,
        first = RETRY_FIRST,
        cap = RETRY_CAP,
        next = { if (online.value) listOfNotNull(outbox.state.value.joins.firstOrNull { !it.cancelled && it.refused == null }) else emptyList() },
        send = ::attempt,
        classify = ::failed,
    )

    val state: StateFlow<List<PendingWrite>> = outbox.state.map { viewsOf(it.joins) }
        .stateIn(env.scope, SharingStarted.Eagerly, viewsOf(outbox.state.value.joins))

    fun start(online: Flow<Boolean>) {
        env.scope.launch(jobs + env.dispatchers.default) { queue.run() }
        env.scope.launch(jobs + env.dispatchers.default) { takeBackCancelled() }
        env.scope.launch(jobs + env.dispatchers.default) {
            rooms.state.map { it.heldRooms() }.distinctUntilChanged().collect(::settle)
        }
        env.scope.launch(jobs + env.dispatchers.default) {
            online.collect {
                this@RememberedJoins.online.value = it
                if (it) queue.retryNow()
            }
        }
    }

    fun close() {
        jobs.cancel()
    }

    // A link that has not answered within joinAnswerWait lets its caller go; the send goes on without it.
    suspend fun join(link: String): JoinResult {
        keep(link)
        asking.update { it + link }
        try {
            return answerTo(link) ?: leftQueued(link)
        } finally {
            asking.update { it - link }
            queue.retryNow()
        }
    }

    // Null when the join stays queued without an answer.
    private suspend fun answerTo(link: String): JoinResult? {
        val sent = send(link, ownAsks = 1) ?: return null
        withTimeoutOrNull(env.joinAnswerWait) { sent.join() }
        if (!sent.isCompleted || sent.isCancelled) return null
        return sent.await().fold({ JoinResult.Joined(it) }) { e ->
            if (e is ClientError && unanswered(e)) return@fold null
            refusedInTheSheet(link, e)
            throw e
        }
    }

    private suspend fun refusedInTheSheet(link: String, e: Throwable) {
        val queued = outbox.state.value.joins.firstOrNull { it.link == link } ?: return
        when {
            !rooms.mayBeHeld(RoomId(queued.room_id), JoinRequestId(queued.request_id)) -> drop(link)
            e is ClientError && refuses(e) -> markRefused(queued, e)
        }
    }

    // The cancel is written first: taking the request back waits for the rooms section, and a kill leaves it to the next start.
    suspend fun cancel(link: String) {
        outbox.edit { box -> box.copy(joins = box.joins.map { if (it.link == link) it.copy(cancelled = true) else it }) }
        env.scope.async(jobs + env.dispatchers.default) { takeBack(link) }.await()
    }

    private suspend fun takeBack(link: String) {
        val cancelled = outbox.state.value.joins.firstOrNull { it.link == link && it.cancelled } ?: return
        stopSending(link)
        rooms.withdrawJoin(RoomId(cancelled.room_id), JoinRequestId(cancelled.request_id)) { isCancelled(link) }
        outbox.edit { box -> box.copy(joins = box.joins.filterNot { it.link == link && it.cancelled }) }
    }

    private suspend fun takeBackCancelled() = outbox.state.value.joins.filter { it.cancelled }.forEach { join ->
        catchNonCancel({ e -> env.log.warn("rooms_join_cancel_failed", "room_id" to join.room_id.hex(), cause = e) }) {
            takeBack(join.link)
        }
    }

    private suspend fun drop(link: String) {
        outbox.edit { it.copy(joins = it.joins.filterNot { join -> join.link == link }) }
        stopSending(link)
    }

    private suspend fun stopSending(link: String) {
        sending.getAndUpdate { it - link }[link]?.cancelAndJoin()
    }

    // A waiting join is sent again and not dropped: a device removed while offline still lists the room it asks back into.
    private suspend fun settle(held: Set<RoomId>) {
        val (refused, waiting) = outbox.state.value.joins.filter { !it.cancelled && RoomId(it.room_id) in held }.partition { it.refused != null }
        if (refused.isNotEmpty()) outbox.edit { box -> box.copy(joins = box.joins.filterNot { it in refused }) }
        if (waiting.isNotEmpty()) queue.retryNow()
    }

    // A join still unanswered was asked before this leave, so sending it again would ask back into the room.
    internal suspend fun left(room: RoomId) = outbox.state.value.joins.filter { it.room_id == room.bytes && !it.cancelled }.forEach { drop(it.link) }

    suspend fun retry(link: String) {
        outbox.edit { box -> box.copy(joins = box.joins.map { if (it.link == link) it.copy(refused = null) else it }) }
        queue.retryNow()
    }

    private suspend fun forget(room: RoomId) {
        outbox.edit { it.copy(joins = it.joins.filterNot { join -> join.room_id == room.bytes && !join.cancelled }) }
    }

    internal suspend fun remember(link: String) {
        keep(link)
        leftQueued(link)
    }

    private suspend fun keep(link: String) {
        val room = parseInviteLink(link).group_id
        val name = rooms.preview(link).roomName.value
        outbox.edit { box ->
            if (box.joins.any { it.link == link }) {
                box.copy(joins = box.joins.map { if (it.link == link) it.copy(refused = null, cancelled = false) else it })
            } else {
                val new = RememberedJoin(
                    link = link,
                    room_id = room,
                    room_name = name,
                    asked_at = wireOf(env.clock.now()),
                    request_id = rooms.newRequestId().bytes,
                )
                box.copy(joins = box.joins + new)
            }
        }
    }

    private fun leftQueued(link: String): JoinResult {
        env.log.info("rooms_join_remembered", "room_id" to parseInviteLink(link).group_id.hex())
        queue.retryNow()
        return JoinResult.Remembered
    }

    // One send per link at a time, shared by the caller and the queue, and not replaced while a caller has yet to read its
    // answer: the caller drops the join by that answer. Null when the join is no longer queued. The row is read after the
    // send is listed, so a drop either finds the send or the send finds no row.
    private fun send(link: String, ownAsks: Int = 0): Deferred<Result<RoomId>>? {
        if (queuedJoin(link) == null) return null
        val new = env.scope.async(jobs + env.dispatchers.default, CoroutineStart.LAZY) {
            val queued = queuedJoin(link) ?: throw CancellationException("join dropped")
            catchNonCancel({ Result.failure(it) }) {
                val room = rooms.join(link, JoinRequestId(queued.request_id), ::forget)
                joined(room)
                Result.success(room)
            }
        }
        val listed = sending.updateAndGet { sends ->
            val stands = sends[link]?.let { !it.isCompleted || !it.isCancelled && asking.value.count(link::equals) > ownAsks } == true
            if (stands) sends else sends + (link to new)
        }.getValue(link)
        if (listed !== new) new.cancel()
        listed.start()
        return listed
    }

    private fun isCancelled(link: String): Boolean = outbox.state.value.joins.any { it.link == link && it.cancelled }

    private fun queuedJoin(link: String): RememberedJoin? = outbox.state.value.joins.firstOrNull { it.link == link && !it.cancelled }

    private suspend fun attempt(join: RememberedJoin) {
        val sent = send(join.link) ?: return
        sent.join()
        if (sent.isCancelled) return
        env.log.info("rooms_remembered_join_done", "room_id" to sent.await().getOrThrow().bytes.hex())
    }

    private suspend fun failed(join: RememberedJoin, e: Exception): SendOutcome {
        if (e !is ClientError) throw e
        if (!refuses(e)) {
            env.log.info("rooms_remembered_join_waits", "room_id" to join.room_id.hex(), cause = e)
            return SendOutcome.Retry((e as? ClientError.Limit)?.retryAfter)
        }
        markRefused(join, e)
        return SendOutcome.Done
    }

    private suspend fun markRefused(join: RememberedJoin, e: ClientError) {
        val refusal = refusalOf(e)
        outbox.edit { box -> box.copy(joins = box.joins.map { if (it.link == join.link) it.copy(refused = refusal) else it }) }
        env.log.info("rooms_remembered_join_refused", "room_id" to join.room_id.hex(), "kind" to refusal.kind, "reason" to refusal.reason)
    }
}

private val RETRY_FIRST = 2.seconds
private val RETRY_CAP = 5.minutes
private val TRANSIENT = IN_DOUBT_REASONS + REASON_CONFLICT

// Every other answer to the person's own tap is theirs to read, and leaves nothing queued.
private fun unanswered(e: ClientError): Boolean = !e.provesNotStored() || e == ClientError.NotSent || e is ClientError.Limit && e.retryAfter != null

private fun refuses(e: ClientError): Boolean = when (e) {
    ClientError.Offline, ClientError.NotSent, is ClientError.Gone, is ClientError.UpgradeRequired -> false
    is ClientError.Limit -> e.retryAfter == null
    is ClientError.Failed -> e.reason !in TRANSIENT
    else -> true
}

private fun RoomsState.heldRooms(): Set<RoomId> = rooms.filterValues { !it.joining && it.broken == null }.keys

// A joining room with a queued join is that join's row, not a room of its own.
internal fun RoomsState.withoutQueued(joins: List<PendingWrite>): RoomsState {
    val queued = joins.mapNotNull { (it.target as? PendingTarget.Join)?.room }.toSet()
    return copy(rooms = rooms.filterNot { (id, entry) -> entry.joining && id in queued })
}

private fun viewsOf(joins: List<RememberedJoin>): List<PendingWrite> = joins.filterNot { it.cancelled }.map(::viewOf)

private fun viewOf(join: RememberedJoin) = PendingWrite(
    PendingKind.Join,
    PendingTarget.Join(join.link, RoomId(join.room_id), RoomName(join.room_name), instantOf(checkNotNull(join.asked_at))),
    join.refused?.let { PendingState.Failed(errorOf(it)) } ?: PendingState.Waiting,
)
