package app.fresence.client.delivery

import app.fresence.client.crypto.MlsCrypto
import app.fresence.client.delivery.publish.liveAt
import app.fresence.client.rooms.RoomPolicy
import app.fresence.client.rooms.RoomReason
import app.fresence.client.rooms.Rooms
import app.fresence.client.rooms.RoomsState
import app.fresence.client.rooms.policyIn
import app.fresence.client.rpc.OutboxLoop
import app.fresence.client.rpc.SendOutcome
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.UNREACHABLE_CAP
import app.fresence.client.runtime.launchOwned
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import fresence.content.v1.Content
import fresence.content.v1.Forwarded
import fresence.content.v1.Forwards
import fresence.local.v1.ContentWrite
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private val RETRY_FIRST = 1.seconds

// The server refuses a message over 320 KiB after MLS sealed it; the difference is room for the framing.
internal const val FORWARD_BYTES = 316 * 1024

private const val ITEM_TAG = 1

internal class ForwardBatches(val messages: List<Forwards>, val tooBig: List<Forwarded>)

internal fun batched(items: List<Forwarded>): ForwardBatches {
    val (fitting, tooBig) = items.partition { it.wireBytes() <= FORWARD_BYTES }
    val batches = mutableListOf<MutableList<Forwarded>>()
    var bytes = 0
    for (item in fitting) {
        val size = item.wireBytes()
        val open = batches.lastOrNull()?.takeIf { it.size < MAX_FORWARDS && bytes + size <= FORWARD_BYTES }
        if (open == null) batches += mutableListOf(item) else open += item
        bytes = if (open == null) size else bytes + size
    }
    return ForwardBatches(batches.map { Forwards(it) }, tooBig)
}

private fun Forwarded.wireBytes(): Int = Forwarded.ADAPTER.encodedSizeWithTag(ITEM_TAG, this)

internal class ForwardSource(
    private val store: ContentStore,
    private val own: () -> AccountId?,
    private val crypto: () -> MlsCrypto,
    private val clock: ServerClock,
) {
    // Membership is read from the MLS state, so an unread answer is an error and never an empty room.
    suspend fun live(group: ByteString): List<Forwarded> {
        val me = own() ?: throw ClientError.NotSent
        val standing = crypto().standing(group.toByteArray())
        val policy = policyIn(standing.extensions, standing.members) ?: throw ClientError.NotSent
        val devices = standing.members.groupBy({ it.account.toByteString() }, { it.key.toByteString() })
        val now = clock.now()
        return store.all(group)
            .filter { it.author != me && devices[it.author.bytes]?.let { of -> !perDevice(it.key) || it.device.bytes in of } == true }
            .mapNotNull { written -> written.content.liveIn(policy, now)?.let { forwardedOf(written, it) } }
            .sortedBy { repeatRank(checkNotNull(it.content)) }
    }

    suspend fun current(group: ByteString, queued: Forwards): Forwards {
        val live = live(group).associateBy(::placeOf)
        return queued.copy(items = queued.items.mapNotNull { live[placeOf(it)] })
    }

    private fun Content.liveIn(policy: RoomPolicy, now: Instant): Content? {
        if (forwardedKey(this) == null || note?.stands(policy) == false) return null
        val section = section ?: return this
        val elements = section.elements.filter { it.liveAt(now) && it.expiresAt?.let { end -> end > now } != false }
        return if (elements.isEmpty()) null else copy(section = section.copy(elements = elements))
    }

    private fun placeOf(item: Forwarded) = listOf(item.author, item.device, objectKey(checkNotNull(item.content)), item.seq)

    private fun forwardedOf(written: Written, content: Content) = Forwarded(
        author = written.author.bytes,
        device = written.device.bytes,
        seq = written.valueSeq,
        received_at = written.receivedAt.toJavaInstant(),
        first_seq = written.firstSeq,
        first_received_at = written.firstReceivedAt.toJavaInstant(),
        content = content,
    )
}

// Sends a device added by this one the live objects of the other members, once per own Add. The debt is kept in the group
// row and paid when the batches are in the outbox: a kill in between queues them again.
internal class RoomForwards(
    private val env: CoreEnv,
    private val rooms: Rooms,
    private val source: ForwardSource,
    private val writer: ContentWriter,
    reconnect: Reconnect,
) {
    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])
    private val queue = OutboxLoop(
        name = "forwards",
        log = env.log,
        pace = env.pace,
        reconnect = reconnect,
        first = RETRY_FIRST,
        cap = UNREACHABLE_CAP,
        key = { it.first },
        next = { if (rooms.synced.value) rooms.state.value.forwardsOwed().toList() else emptyList() },
        send = { (room, addSeq) -> forward(room, addSeq) },
        classify = { (room, _), e ->
            env.log.warn("forwards_not_queued", "room_id" to room.bytes.hex(), cause = e)
            SendOutcome.Retry()
        },
    )

    fun start() {
        env.launchOwned(jobs) { queue.run() }
        env.launchOwned(jobs) { combine(rooms.synced, rooms.state) { _, _ -> }.collect { queue.wake() } }
    }

    suspend fun awaitSent() {
        combine(rooms.state, writer.queued, writer.heldBack) { state, rows, heldBack ->
            state.forwardsOwed().isEmpty() && rows.none { carriesForwards(it) && it !in heldBack }
        }.first { it }
    }

    fun close() {
        jobs.cancel()
    }

    private suspend fun forward(room: RoomId, addSeq: Long) {
        val items = source.live(room.bytes).filter { it.seq < addSeq }
        val batches = batched(items)
        if (batches.tooBig.isNotEmpty()) env.log.warn("forward_too_big", "room_id" to room.bytes.hex(), "count" to batches.tooBig.size)
        if (!writer.forward(room.bytes, batches.messages)) throw ClientError.NotFound(RoomReason.NOT_FOUND)
        rooms.forwarded(room, addSeq)
    }

    private fun carriesForwards(row: ContentWrite): Boolean = Content.ADAPTER.decode(row.content).forwards != null
}

private fun RoomsState.forwardsOwed(): Map<RoomId, Long> =
    rooms.filterValues { it.broken == null }.mapNotNull { (room, entry) -> entry.forwardsOwed?.let { room to it } }.toMap()
