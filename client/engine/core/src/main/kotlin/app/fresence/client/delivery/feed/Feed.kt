package app.fresence.client.delivery.feed

import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireOf
import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.ContentWriter
import app.fresence.client.delivery.Written
import app.fresence.client.delivery.bothPhotoAnswers
import app.fresence.client.delivery.objectKey
import app.fresence.client.delivery.perDevice
import app.fresence.client.delivery.stands
import app.fresence.client.delivery.tileKey
import app.fresence.client.identity.Identity
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.requireReady
import app.fresence.client.rooms.RoomPolicy
import app.fresence.client.rooms.RoomReason
import app.fresence.client.rooms.Rooms
import app.fresence.client.rooms.RoomsState
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.PerRoom
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.launchOwned
import app.fresence.client.store.SyncStore
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.FeedEntry
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.MediaRef
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.RoomId
import app.fresence.model.StickerId
import app.fresence.model.foldStickers
import app.fresence.model.noteEndsAt
import app.fresence.model.photosFor
import app.fresence.model.pruned
import app.fresence.model.standingAt
import app.fresence.model.with
import fresence.content.v1.Answer
import fresence.content.v1.Content
import fresence.content.v1.Hidden
import fresence.content.v1.Tombstone
import fresence.local.v1.Outbox
import fresence.local.v1.SyncCache
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import kotlin.time.Duration
import kotlin.time.Instant

internal class FeedView(
    val entries: Map<RoomId, List<FeedEntry>>,
    val queued: List<PendingWrite>,
    val syncedAt: Map<RoomId, Instant>,
    val roomsRead: Boolean = false,
    val exchangePhotos: List<MediaRef>? = null,
)

private const val HIDDEN = "hidden"

internal fun newestOwn(queued: List<Content>, stored: List<Written>, me: AccountId, key: String): Content? {
    val newest = queued.lastOrNull { objectKey(it) == key } ?: stored.filter { it.author == me && it.key == key }.maxByOrNull { it.seq }?.content
    return newest?.takeIf { it.tombstone == null }
}

// The queued writes to show in place of the stored ones, by key. A queued second photo answer is not among them: the
// room keeps the first one, so this device shows it too.
internal fun shownQueued(queued: List<Content>, stored: List<Written>, me: AccountId?): List<Pair<String, Content>> {
    val answers = stored.filter { it.author == me && it.content.answer != null }.associate { it.key to it.content }
    return queued.mapNotNull { content -> objectKey(content.tombstone?.removed ?: content)?.let { it to content } }
        .filterNot { (key, content) -> answers[key]?.let { bothPhotoAnswers(it, content) } == true }
}

// Rooms left with nothing to show are not in the map.
internal fun Map<RoomId, List<FeedEntry>>.standingAt(now: Instant): Map<RoomId, List<FeedEntry>> =
    mapValues { (_, entries) -> entries.standingAt(now) }.filterValues { it.isNotEmpty() }

// Cards and the section intake read the member cards, sections and scenes from the content store themselves.
private fun readElsewhere(key: String) = key == "card" || perDevice(key) || tileKey(key)

// A sticker is addressed by its id; every other object by its key.
private fun slotOf(key: String): ByteString = if (key.startsWith("note/")) key.substringAfter('/').decodeHex() else key.encodeUtf8()

private fun entryOf(w: Written) = FeedEntry(
    author = w.author,
    slot = slotOf(w.key),
    seq = w.seq,
    firstSeq = w.firstSeq,
    receivedAt = w.receivedAt,
    firstReceivedAt = w.firstReceivedAt,
    content = w.content,
    pending = false,
    forwarded = w.forwarded,
)

// The caller removes this account's answer for good on true, so a note missing from `held` proves nothing by itself.
// `policy` must be read after `held`: an older one lacks an author who has just joined. `heardNow` is null until the
// server's time was heard in this run.
internal fun answeredNoteIsOver(answer: Answer, me: AccountId, held: List<Written>, policy: RoomPolicy, heardNow: Instant?): Boolean {
    val peeled = held.any { w ->
        w.author == me && w.content.hidden?.authors.orEmpty().any { it.author == answer.author && answer.sticker in it.ids }
    }
    if (peeled) return true
    val stored = held.firstOrNull { it.author.bytes == answer.author && it.key == "note/${answer.sticker.hex()}" }
        ?: return policy.members.none { it.account == answer.author }
    val note = stored.content.note ?: return stored.content.tombstone != null
    val targetSince = policy.members.firstOrNull { it.account == note.target }?.sinceEpoch
    val targetRejoined = targetSince != null && note.target_since_epoch < targetSince
    val endsAt = entryOf(stored).noteEndsAt()
    return targetRejoined || (heardNow != null && endsAt != null && endsAt <= heardNow)
}

// The room view of the content store: the last write of every object of a member, shown in log order, and the writes
// this device has queued, plus the notes the server refused; the caller of a refused write also sees its error.
internal class RoomFeed(
    private val env: CoreEnv,
    private val identity: Identity,
    private val rooms: Rooms,
    private val store: ContentStore,
    private val writer: ContentWriter,
    private val serverClock: ServerClock,
    private val sync: SyncStore,
    private val outbox: StateFlow<Outbox>,
    private val waitingIn: Outbox.(ByteString) -> List<Content>,
) {
    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])
    private val flying = MutableStateFlow<List<Flight>>(emptyList())

    private class Flight(val room: RoomId, val kind: PendingKind, val target: PendingTarget)

    private data class From(val held: List<Written>, val policy: RoomPolicy, val me: AccountId?, val queued: List<Content>)

    private val built = PerRoom<From, List<FeedEntry>>()

    private val nextEnd = MutableStateFlow<Instant?>(null)

    val view: StateFlow<FeedView> = merge(
        serverClock.passing(nextEnd),
        store.changed.map { },
        rooms.state.map { },
        rooms.loaded.map { },
        flying.map { },
        writer.queued.map { },
        outbox.map { it.exchanges }.distinctUntilChanged().map { },
        identity.state.map { },
        sync.state.map { it.room_first_synced_at }.distinctUntilChanged().map { },
    )
        .onStart { emit(Unit) }
        .map { viewNow() }
        .stateIn(env.scope, SharingStarted.Eagerly, FeedView(emptyMap(), emptyList(), emptyMap()))

    val entries: StateFlow<Map<RoomId, List<FeedEntry>>> = view.map { it.entries }.stateIn(env.scope, SharingStarted.Eagerly, view.value.entries)

    val queued: StateFlow<List<PendingWrite>> = view.map { it.queued }.stateIn(env.scope, SharingStarted.Eagerly, view.value.queued)

    // The first time this device saw the room with a state, kept in sync.pb across restarts: what the store holds then is not new to the user.
    val syncedAt: StateFlow<Map<RoomId, Instant>> = view.map { it.syncedAt }.stateIn(env.scope, SharingStarted.Eagerly, view.value.syncedAt)

    fun start() {
        env.launchOwned(jobs) {
            rooms.loaded.first { it }
            var seenAt = emptyMap<RoomId, Duration>()
            combine(rooms.state, serverClock.sampled, ::Pair).collect { (state, sampled) ->
                val now = env.clock.monotonic()
                seenAt = state.rooms.filterValues { it.policy != null }.mapValues { (room, _) -> seenAt[room] ?: now }
                recordFirstSynced(state, if (sampled) seenAt else emptyMap())
            }
        }
    }

    private suspend fun recordFirstSynced(state: RoomsState, seenAt: Map<RoomId, Duration>) {
        sync.update { cache ->
            val held = firstSynced(cache)
            val kept = held.filterKeys { state.rooms[it]?.joining == false }
            val next = kept + seenAt.filterKeys { it !in kept }.mapValues { (_, at) -> serverClock.at(at) }
            if (next == held) cache else cache.copy(room_first_synced_at = next.entries.associate { (room, at) -> room.bytes.hex() to wireOf(at) })
        }
    }

    private fun firstSynced(cache: SyncCache): Map<RoomId, Instant> =
        cache.room_first_synced_at.entries.associate { (room, at) -> RoomId(room.decodeHex()) to instantOf(at) }

    fun close() {
        jobs.cancel()
    }

    val writesQueued get() = writer.queued

    val writesHeldBack get() = writer.heldBack

    fun queuedKeys(room: RoomId): Set<String> = writer.queuedKeys(room.bytes.toByteArray())

    suspend fun put(room: RoomId, content: Content, restating: Boolean = false) {
        val key = objectKey(content) ?: throw ClientError.Failed("feed_unknown_body")
        send(room, content, flightOf(room, content, key), restating)
    }

    // A deletion marker names the object it removes by the body of its last write.
    suspend fun delete(room: RoomId, named: Content, restating: Boolean = false) {
        val key = objectKey(named) ?: throw ClientError.Failed("feed_unknown_body")
        send(room, Content(fallback = named.fallback, tombstone = Tombstone(removed = named)), flightOf(room, named, key, removal = true), restating)
    }

    fun stored(room: RoomId): List<Written> = store.all(room.bytes)

    fun queuedContent(room: RoomId): List<Content> = writer.queued(room.bytes.toByteArray())

    fun own(room: RoomId, key: String): Content? {
        val me = (identity.state.value as? IdentityState.Ready)?.account ?: return null
        return newestOwn(writer.queued(room.bytes.toByteArray()), store.all(room.bytes), me, key)
    }

    // A peel made on this device counts before the store holds it.
    fun peeled(room: RoomId, answer: Answer): Boolean =
        own(room, "hidden")?.hidden?.authors.orEmpty().any { it.author == answer.author && answer.sticker in it.ids }

    fun tombstoned(room: RoomId, author: AccountId, id: ByteString): Boolean =
        store.all(room.bytes).any { it.author == author && it.key == "note/${id.hex()}" && it.content.tombstone != null }

    suspend fun edit(room: RoomId, key: String, next: (Content?) -> Content?) {
        val held = own(room, key)
        val content = next(held)?.takeIf { it != held } ?: return
        put(room, content)
    }

    // Adds an id under its author to this account's hidden list of the room: peeled stickers.
    suspend fun hide(room: RoomId, author: AccountId, id: ByteString) {
        val members = rooms.state.value.rooms[room]?.policy?.members?.map { AccountId(it.account) }?.toSet() ?: throw ClientError.NotFound(RoomReason.NOT_FOUND)
        edit(room, HIDDEN) { held ->
            val pruned = (held?.hidden ?: Hidden()).pruned(members) { from, it -> tombstoned(room, from, it) }
            val next = pruned.with(author, id)
            if (next == null) {
                env.log.info("feed_hide_refused", "reason" to "hidden_full", "room_id" to room.bytes.hex())
                throw ClientError.Limit("hidden_full", null)
            }
            Content(hidden = next)
        }
    }

    fun heldEntries(room: RoomId): List<FeedEntry> =
        store.all(room.bytes).filter { it.content.tombstone == null && !readElsewhere(it.key) }.sortedBy { it.seq }.map(::entryOf)

    private fun flightOf(room: RoomId, content: Content, key: String, removal: Boolean = false): Flight? = when {
        content.note != null -> content.note?.sticker?.id?.let {
            Flight(room, if (removal) PendingKind.StickerRemoval else PendingKind.Sticker, PendingTarget.Sticker(room, StickerId(it)))
        }
        content.hidden != null -> Flight(room, PendingKind.StickerRemoval, PendingTarget.Sticker(room, null))
        else -> null
    }.also { env.log.debug("feed_write", "room_id" to room.bytes.hex(), "key" to key) }

    private suspend fun send(room: RoomId, content: Content, flight: Flight?, restating: Boolean = false) {
        val me = identity.state.value.requireReady().account
        if (flight != null) flying.update { it + flight }
        try {
            writer.write(room.bytes.toByteArray(), content, me.takeIf { restating })
        } finally {
            if (flight != null) flying.update { it - flight }
        }
    }

    private fun viewNow(): FeedView {
        val me = (identity.state.value as? IdentityState.Ready)?.account
        val roomsRead = rooms.loaded.value
        val state = rooms.state.value
        val shown = state.shown().standingAt(serverClock.now())
        nextEnd.value = shown.values.flatten().mapNotNull { it.noteEndsAt() }.minOrNull()
        val queued = flying.value.groupBy { it.kind to it.target }.map { (row, _) -> PendingWrite(row.first, row.second, PendingState.Sending(0f)) }
        val photos = if (me != null && roomsRead) shown.flatMap { (room, entries) -> photosOf(entries, state.rooms[room]?.policy, me) } else null
        return FeedView(shown, queued, firstSynced(sync.state.value), roomsRead, photos)
    }

    private fun photosOf(entries: List<FeedEntry>, policy: RoomPolicy?, me: AccountId): List<MediaRef> {
        if (policy == null || entries.none { it.content.note?.exchange != null }) return emptyList()
        return foldStickers(entries, policy.members.associate { AccountId(it.account) to it.sinceEpoch }).values
            .flatMap { it.shown + it.waiting }
            .flatMap { it.photosFor(me) }
            .map { MediaRef(MediaId(it.media_id), MediaKind.KIND_PHOTO, it.key) }
    }

    private fun RoomsState.shown(): Map<RoomId, List<FeedEntry>> {
        val me = (identity.state.value as? IdentityState.Ready)?.account
        return built.build(
            rooms,
            from = { room, entry ->
                entry.policy?.let {
                    val queued = queuedIn(room)
                    From(store.all(room.bytes), it, me, queued)
                }
            },
            value = ::entriesOf,
        )
    }

    // A write moves from the exchanges to the queue and from there to the store. Read in that order, it is never missed on
    // the way, which would delete the photo it holds.
    private fun queuedIn(room: RoomId): List<Content> {
        val group = room.bytes.toByteArray()
        val waiting = outbox.value.waitingIn(room.bytes)
        val written = writer.queued(group) + writer.refusedNotes(group)
        val keys = written.map(::objectKey).toSet()
        return written + waiting.filterNot { objectKey(it) in keys }
    }

    private fun entriesOf(from: From): List<FeedEntry>? {
        val (held, policy, me) = from
        val members = policy.members.map { AccountId(it.account) }.toSet()
        val waiting = shownQueued(from.queued, held, me)
        val covered = waiting.map { it.first }.toSet()
        val logged = held.filter { w ->
            val content = w.content
            content.tombstone == null && !readElsewhere(w.key) && w.author in members && content.note?.stands(policy) != false &&
                !(w.author == me && w.key in covered)
        }.sortedBy { it.seq }.map(::entryOf)
        val sent = waiting.filter { (key, content) -> me != null && content.tombstone == null && !readElsewhere(key) && content.note?.stands(policy) != false }
            .map { (key, content) -> pendingEntryOf(checkNotNull(me), key, content) }
        return (logged + sent).takeIf { it.isNotEmpty() }
    }

    private fun pendingEntryOf(me: AccountId, key: String, content: Content): FeedEntry {
        val at = serverClock.now()
        return FeedEntry(me, slotOf(key), 0, 0, at, at, content, pending = true)
    }
}
