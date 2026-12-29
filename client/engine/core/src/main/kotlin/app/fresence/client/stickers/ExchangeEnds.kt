package app.fresence.client.stickers

import app.fresence.client.delivery.Written
import app.fresence.client.delivery.feed.RoomFeed
import app.fresence.client.delivery.feed.answeredNoteIsOver
import app.fresence.client.delivery.feed.newestOwn
import app.fresence.client.delivery.objectKey
import app.fresence.client.identity.Identity
import app.fresence.client.identity.IdentityState
import app.fresence.client.media.Media
import app.fresence.client.rooms.RoomPolicy
import app.fresence.client.rooms.Rooms
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.launchOwned
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.FeedEntry
import app.fresence.model.RoomId
import app.fresence.model.StuckSticker
import app.fresence.model.UploadId
import app.fresence.model.hiddenIds
import app.fresence.model.noteEndsAt
import app.fresence.model.toInstant
import fresence.content.v1.Answer
import fresence.content.v1.Content
import fresence.content.v1.Note
import fresence.content.v1.Photo
import fresence.content.v1.Sticker
import fresence.local.v1.Outbox
import fresence.local.v1.PendingExchange
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import okio.ByteString

// Frees this account's photo of an exchange that is over. Only the note or the answer names the photo, so its deletion
// is queued before that object is taken back.
internal class ExchangeEnds(
    private val env: CoreEnv,
    private val identity: Identity,
    private val rooms: Rooms,
    private val feed: RoomFeed,
    private val media: Media,
    private val outbox: StateFlow<Outbox>,
    private val serverClock: ServerClock,
) {
    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])

    // A refused tombstone leaves the object in place, which would send it again at once.
    private val refused = mutableSetOf<Pair<RoomId, String>>()

    private class Read(
        val room: RoomId,
        val me: AccountId,
        val waiting: List<PendingExchange>,
        val queued: List<Content>,
        val stored: List<Written>,
        val policy: RoomPolicy,
    )

    fun start() {
        env.launchOwned(jobs) {
            val queued = outbox.map { box -> box.exchanges.mapNotNull { it.upload?.id } }.distinctUntilChanged()
            combine(feed.view, rooms.state, identity.state, serverClock.heard, queued) { _, _, _, _, _ -> }.collect { sweep() }
        }
    }

    fun close() {
        jobs.cancel()
    }

    // For a note torn by hand, before its tombstone: an upload still queued would write the note after it.
    suspend fun takeBack(room: RoomId, stuck: StuckSticker) {
        val photo = stuck.exchange?.senderPhoto ?: return
        val upload = outbox.value.exchanges.mapNotNull { it.upload }.firstOrNull { it.id == photo.media_id.hex() }
        if (upload == null) media.release(photo.media_id) else media.cancel(UploadId(upload.id), orDelete = false)
        // The upload may have ended after the sticker was read.
        feed.own(room, "note/${stuck.sticker.id.hex()}")?.note?.exchange?.photo?.let { media.release(it.media_id) }
    }

    // For an answered note whose time is up, at any depth of the pile.
    suspend fun endOwn(room: RoomId, stuck: StuckSticker) {
        val photo = stuck.exchange?.senderPhoto ?: return
        media.release(photo.media_id)
        feed.delete(room, Content(note = Note(sticker = Sticker(id = stuck.sticker.id))), restating = true)
    }

    private suspend fun sweep() {
        val me = (identity.state.value as? IdentityState.Ready)?.account ?: return
        for (room in rooms.state.value.rooms.keys) {
            val read = read(room, me) ?: continue
            endNotes(read)
            endAnswers(read)
        }
    }

    // A write moves from the exchanges to the queue and from there to the store, so they are read in that order. The
    // policy is read last: an older one lacks an author who has just joined.
    private fun read(room: RoomId, me: AccountId): Read? {
        val waiting = outbox.value.exchanges.filter { it.upload?.rooms?.singleOrNull() == room.bytes }
        val queued = feed.queuedContent(room)
        val stored = feed.stored(room)
        val state = rooms.state.value.rooms[room]?.takeIf { !it.joining } ?: return null
        val policy = state.policy?.takeIf { it.members.any { member -> member.account == me.bytes } } ?: return null
        return Read(room, me, waiting, queued, stored, policy)
    }

    private suspend fun endNotes(read: Read) {
        for (exchange in read.waiting) {
            val note = exchange.content?.note ?: continue
            if (note.lostTarget(read.policy)) cancel(exchange)
        }
        val own = read.queued + read.stored.filter { it.author == read.me }.map { it.content }
        val keys = own.filter { it.note?.exchange != null }.mapNotNull(::objectKey).distinct()
        if (keys.isEmpty()) return
        val entries = feed.heldEntries(read.room)
        for (key in keys) {
            val note = newestOwn(read.queued, read.stored, read.me, key)?.note ?: continue
            val sticker = note.sticker ?: continue
            val photo = note.exchange?.photo ?: continue
            if (!isOver(read, entries, note, sticker.id)) continue
            media.release(photo.media_id)
            takeDown(read.room, key, Content(note = Note(sticker = Sticker(id = sticker.id))))
        }
    }

    private fun isOver(read: Read, entries: List<FeedEntry>, note: Note, id: ByteString): Boolean {
        val stored = entries.firstOrNull { it.author == read.me && it.slot == id }
        val endsAt = stored?.noteEndsAt() ?: note.ends_at?.toInstant()
        val ended = serverClock.heard.value && endsAt != null && endsAt <= serverClock.now()
        val peeled = hiddenIds(entries, AccountId(note.target))[read.me]?.contains(id) == true
        return ended || peeled || note.lostTarget(read.policy)
    }

    private suspend fun endAnswers(read: Read) {
        val named = read.waiting.mapNotNull { it.content?.answer } + read.queued.mapNotNull { it.answer } +
            read.stored.filter { it.author == read.me }.mapNotNull { it.content.answer }
        for (answer in named.distinctBy { it.author to it.sticker }) {
            val heardNow = serverClock.now().takeIf { serverClock.heard.value }
            // A peel made here counts before the store holds it.
            val peeled = peeledHere(read.room, answer)
            if (!peeled && !answeredNoteIsOver(answer, read.me, read.stored, read.policy, heardNow)) continue
            val queued = read.waiting.filter { it.content?.answer?.sameNote(answer) == true }
            // A note this account peeled is no news to it.
            if (peeled) queued.forEach { cancel(it) } else queued.mapNotNull { it.upload }.forEach { media.dropAnswer(UploadId(it.id)) }
            takeDownAnswer(read.room, read.me, answer)
        }
    }

    private suspend fun takeDownAnswer(room: RoomId, me: AccountId, answer: Answer) {
        val named = Content(answer = Answer(author = answer.author, sticker = answer.sticker))
        val key = objectKey(named) ?: return
        val queued = feed.queuedContent(room)
        val stored = feed.stored(room)
        if (newestOwn(queued, stored, me, key) == null) return
        val versions = queued.filter { objectKey(it) == key } + stored.filter { it.author == me && it.key == key }.map { it.content }
        versions.mapNotNull<Content, Photo> { it.answer?.photo?.photo }.forEach { media.release(it.media_id) }
        takeDown(room, key, named)
    }

    private fun peeledHere(room: RoomId, answer: Answer): Boolean =
        feed.own(room, "hidden")?.hidden?.authors.orEmpty().any { it.author == answer.author && answer.sticker in it.ids }

    private suspend fun cancel(exchange: PendingExchange) {
        val upload = exchange.upload ?: return
        media.cancel(UploadId(upload.id), orDelete = false)
    }

    private suspend fun takeDown(room: RoomId, key: String, named: Content) {
        if (room to key in refused) return
        try {
            feed.delete(room, named)
            env.log.info("sticker_exchange_over", "room_id" to room.bytes.hex())
        } catch (e: ClientError) {
            refused += room to key
            env.log.warn("sticker_exchange_takedown_failed", "room_id" to room.bytes.hex(), cause = e)
        }
    }

    private fun Answer.sameNote(other: Answer): Boolean = author == other.author && sticker == other.sticker

    private fun Note.lostTarget(policy: RoomPolicy): Boolean {
        val since = policy.members.firstOrNull { it.account == target }?.sinceEpoch
        return since == null || target_since_epoch < since
    }
}
