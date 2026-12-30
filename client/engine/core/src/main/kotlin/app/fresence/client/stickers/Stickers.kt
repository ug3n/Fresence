package app.fresence.client.stickers

import app.fresence.client.delivery.feed.RoomFeed
import app.fresence.client.identity.Identity
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.requireReady
import app.fresence.client.rooms.RoomReason
import app.fresence.client.rooms.Rooms
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.RandomSource
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.launchOwned
import app.fresence.client.store.SyncStore
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.FeedEntry
import app.fresence.model.RoomId
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.StickerId
import app.fresence.model.StickerStack
import app.fresence.model.StuckSticker
import app.fresence.model.foldStickers
import app.fresence.model.full
import app.fresence.model.hiddenIds
import app.fresence.model.idOr
import app.fresence.model.isValid
import app.fresence.model.stickerKey
import app.fresence.model.toInstant
import app.fresence.model.toWire
import fresence.content.v1.Content
import fresence.content.v1.Note
import fresence.content.v1.Sticker
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration.Companion.days
import kotlin.time.Instant
import com.squareup.wire.Instant as WireInstant

private val NOTIFIED_KEPT = 30.days
private const val ARRIVALS_BUFFER = 64

// A sticker on this account that entered a room after this device first synced it: the platform notifies once.
data class StickerArrival(val room: RoomId, val author: AccountId, val sticker: Sticker)

// Sticks, tears and peels stickers through the room feed: a sticker is a note op of its author, a tear its signed
// tombstone, a peel an id in the owner's hidden op. Tombstones the account's own notes its targets hid and reports
// arrivals on this account.
internal class Stickers(
    private val env: CoreEnv,
    private val identity: Identity,
    private val rooms: Rooms,
    private val feed: RoomFeed,
    private val sync: SyncStore,
    private val random: RandomSource,
    private val serverClock: ServerClock,
) {
    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])
    private val mutableArrivals = MutableSharedFlow<StickerArrival>(extraBufferCapacity = ARRIVALS_BUFFER)

    val arrivals: SharedFlow<StickerArrival> = mutableArrivals.asSharedFlow()

    fun start() {
        env.launchOwned(jobs) { watchFeed() }
    }

    fun close() {
        jobs.cancel()
    }

    suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker): Sticker = stick(room, owner, sticker) { feed.put(room, Content(note = it)) }

    suspend fun stick(room: RoomId, owner: AccountId, sticker: Sticker, send: suspend (Note) -> Unit): Sticker {
        val me = ready().account
        if (owner == me) throw ClientError.NotAllowed("sticker_on_self")
        val policy = rooms.state.value.rooms[room]?.policy ?: throw ClientError.NotFound(RoomReason.NOT_FOUND)
        val target = policy.members.firstOrNull { it.account == owner.bytes }
        if (policy.members.none { it.account == me.bytes } || target == null) throw ClientError.NotAllowed("sticker_not_member")
        if (stacks(room)[owner]?.full == true) throw ClientError.Limit("sticker_stack_full", null)
        val made = sticker.copy(id = sticker.idOr { random.bytes(STICKER_ID_BYTES).toByteString() }, made_at = serverClock.now().toWire())
        if (!made.isValid()) throw ClientError.Failed("sticker_invalid")
        send(Note(target = owner.bytes, sticker = made, target_since_epoch = target.sinceEpoch))
        env.log.info("sticker_sent", "room_id" to room.bytes.hex())
        return made
    }

    suspend fun peel(room: RoomId, id: StickerId) {
        val me = ready().account
        val stuck = stacks(room)[me]?.let { it.shown + it.waiting }.orEmpty().firstOrNull { it.sticker.id == id.bytes }
            ?: throw ClientError.NotFound("sticker")
        feed.hide(room, stuck.author, id.bytes)
        env.log.info("sticker_peeled", "room_id" to room.bytes.hex())
    }

    suspend fun tear(room: RoomId, owner: AccountId, id: StickerId, takeBack: suspend (StuckSticker) -> Unit = {}) {
        val me = ready().account
        if (owner == me) {
            if (stacks(room)[me]?.shown?.lastOrNull()?.sticker?.id != id.bytes) throw ClientError.NotAllowed("sticker_not_top")
            return peel(room, id)
        }
        val stack = stacks(room)[owner] ?: throw ClientError.NotFound("sticker")
        val mine = (stack.shown + stack.waiting).firstOrNull { it.sticker.id == id.bytes } ?: throw ClientError.NotFound("sticker")
        if (mine.author != me) throw ClientError.NotAllowed("sticker_not_author")
        if (mine in stack.shown && stack.shown.last() != mine) throw ClientError.NotAllowed("sticker_not_top")
        takeBack(mine)
        feed.delete(room, Content(note = Note(sticker = Sticker(id = id.bytes))))
        env.log.info("sticker_tear_sent", "room_id" to room.bytes.hex())
    }

    private fun stacks(room: RoomId): Map<AccountId, StickerStack> {
        val members = rooms.state.value.rooms[room]?.policy?.members ?: return emptyMap()
        return foldStickers(feed.view.value.entries[room].orEmpty(), members.associate { AccountId(it.account) to it.sinceEpoch })
    }

    private suspend fun watchFeed() {
        combine(feed.entries, feed.syncedAt, rooms.state, identity.state) { entries, synced, state, id ->
            val me = (id as? IdentityState.Ready)?.account
            val inRooms = entries.mapNotNull { (room, inRoom) ->
                state.rooms[room]?.policy?.members?.let { Room(room, inRoom, it.associate { m -> AccountId(m.account) to m.sinceEpoch }) }
            }
            Seen(me, inRooms, synced)
        }.collect { seen ->
            val me = seen.me ?: return@collect
            val stacks = seen.rooms.associateWith { foldStickers(it.entries, it.members)[me] }
            val live = stacks.flatMap { (room, stack) -> stack?.all.orEmpty().map { stickerKey(room.id, it.sticker.id) } }.toSet()
            for (room in seen.rooms) {
                announce(room, stacks[room], live, seen.synced[room.id])
                tearHidden(room, me)
            }
        }
    }

    private val StickerStack.all: List<StuckSticker> get() = shown + waiting

    // A note has no expiry, so a key goes only once its sticker left every stack this device folds and the notice is
    // old enough that a feed still loading cannot bring it back as new.
    private fun pruneNotified(notified: Map<String, WireInstant>, live: Set<String>, now: Instant): Map<String, WireInstant> =
        notified.filter { (key, at) -> key in live || now - at.toInstant() <= NOTIFIED_KEPT }

    private class Room(val id: RoomId, val entries: List<FeedEntry>, val members: Map<AccountId, Long>)

    private class Seen(val me: AccountId?, val rooms: List<Room>, val synced: Map<RoomId, Instant>)

    private suspend fun announce(room: Room, stack: StickerStack?, live: Set<String>, syncedAt: Instant?) {
        if (syncedAt == null || stack == null) return
        for (stuck in stack.all) {
            if (stuck.pending || stuck.at <= syncedAt) continue
            val key = stickerKey(room.id, stuck.sticker.id)
            var fresh = false
            sync.update { cache ->
                fresh = key !in cache.notified_stickers
                val now = env.clock.now()
                if (!fresh) cache else cache.copy(notified_stickers = pruneNotified(cache.notified_stickers, live, now) + (key to now.toWire()))
            }
            if (!fresh) continue
            env.log.debug("sticker_arrived", "room_id" to room.id.bytes.hex())
            mutableArrivals.tryEmit(StickerArrival(room.id, stuck.author, stuck.sticker))
        }
    }

    // A refused tear leaves the note in place, which would send it again at once.
    private val refusedTears = mutableSetOf<Pair<RoomId, ByteString>>()

    // A note its target hid only holds a place in the author's count of 10; its tombstone frees the place and lets the
    // target's device prune the id.
    private suspend fun tearHidden(room: Room, me: AccountId) {
        val hidden = room.entries.filter { it.author == me && !it.pending }.mapNotNull { entry ->
            val note = entry.content.note?.takeIf { it.exchange == null } ?: return@mapNotNull null
            val target = AccountId(note.target)
            entry.slot.takeIf { (room.id to it) !in refusedTears && hiddenIds(room.entries, target)[me]?.contains(it) == true }
        }
        for (slot in hidden) {
            try {
                feed.delete(room.id, Content(note = Note(sticker = Sticker(id = slot))), restating = true)
                env.log.debug("sticker_hidden_torn", "room_id" to room.id.bytes.hex())
            } catch (e: ClientError) {
                refusedTears += room.id to slot
                env.log.warn("sticker_hidden_tear_failed", "room_id" to room.id.bytes.hex(), cause = e)
            }
        }
    }

    private fun ready(): IdentityState.Ready = identity.state.value.requireReady()
}
