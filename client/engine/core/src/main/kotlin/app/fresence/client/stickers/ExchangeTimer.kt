package app.fresence.client.stickers

import app.fresence.client.delivery.Written
import app.fresence.client.delivery.feed.RoomFeed
import app.fresence.client.delivery.feed.newestOwn
import app.fresence.client.delivery.objectKey
import app.fresence.client.identity.Identity
import app.fresence.client.identity.IdentityState
import app.fresence.client.media.Media
import app.fresence.client.rooms.Rooms
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.RandomSource
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.UNREACHABLE_CAP
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.runtime.launchOwned
import app.fresence.client.store.SyncStore
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.EXCHANGE_MAX_LIFE
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.model.StickerId
import app.fresence.model.StuckSticker
import app.fresence.model.foldStickers
import app.fresence.model.photosFor
import app.fresence.model.standingAt
import app.fresence.model.stickerKey
import app.fresence.model.toInstant
import app.fresence.model.toWire
import fresence.content.v1.Answer
import fresence.content.v1.Content
import fresence.content.v1.Hidden
import fresence.content.v1.Note
import fresence.content.v1.Sticker
import fresence.local.v1.Outbox
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import okio.ByteString.Companion.toByteString
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

val EXCHANGE_LIFE_ONCE_SEEN = 24.hours..36.hours

private val RETRY_FIRST = 1.seconds

// Ends an exchange a random time after this device showed it in front: the friend's device peels the unanswered
// question, the sender's removes the answered one. The moment stays in sync.pb; no write and no log line tells of the look.
internal class ExchangeTimer(
    private val env: CoreEnv,
    private val identity: Identity,
    private val rooms: Rooms,
    private val feed: RoomFeed,
    private val media: Media,
    private val ends: ExchangeEnds,
    private val outbox: StateFlow<Outbox>,
    private val sync: SyncStore,
    private val random: RandomSource,
    private val serverClock: ServerClock,
    private val reconnect: Reconnect,
    private val lifeOnceSeen: ClosedRange<Duration>,
) {
    private val jobs = SupervisorJob(env.scope.coroutineContext[Job])
    private val seen = MutableStateFlow<Set<String>>(emptySet())
    private val nextEnd = MutableStateFlow<Instant?>(null)

    // A refused end leaves the exchange in place, which would send it again at once.
    private val refused = mutableSetOf<String>()

    private class Running(val key: String, val owner: AccountId, val stuck: StuckSticker)

    fun start() {
        env.launchOwned(jobs) {
            combine(seen, serverClock.heard) { keys, heard -> if (heard) keys else emptySet() }.collect { keys ->
                if (keys.isEmpty()) return@collect
                draw(keys)
                seen.update { it - keys }
            }
        }
        env.launchOwned(jobs) {
            val backoff = Backoff(RETRY_FIRST, UNREACHABLE_CAP)
            merge(
                feed.view.map { },
                rooms.state.map { },
                identity.state.map { },
                rooms.synced.map { },
                serverClock.heard.map { },
                reconnect.count.map { },
                sync.state.map { it.exchange_ends }.distinctUntilChanged().map { },
                serverClock.passing(nextEnd),
            ).conflate().collect {
                var since = reconnect.count.value
                while (!endPassed()) {
                    reconnect.backOff(backoff, since)
                    since = reconnect.count.value
                }
                backoff.reset()
            }
        }
    }

    fun close() {
        jobs.cancel()
    }

    fun shownInFront(room: RoomId, owner: AccountId, id: StickerId, viewfinder: Boolean) {
        val me = account() ?: return
        val counted = running(room, me).filter { it.owner == owner && it.stuck.sticker.id == id.bytes }
            .filter { if (owner == me) viewfinder else it.photosHeld(me) }
        seen.update { keys -> keys + counted.map { it.key } }
    }

    private fun Running.photosHeld(me: AccountId): Boolean = stuck.photosFor(me).all { MediaId(it.media_id) in media.state.value.files }

    private suspend fun draw(keys: Set<String>) = sync.update { cache ->
        val now = serverClock.now()
        val fresh = keys - cache.exchange_ends.keys
        if (fresh.isEmpty()) return@update cache
        val kept = cache.exchange_ends.filterValues { now - it.toInstant() <= EXCHANGE_MAX_LIFE }
        cache.copy(exchange_ends = kept + fresh.associateWith { (now + randomLife()).toWire() })
    }

    private fun randomLife(): Duration {
        val share = random.bytes(Int.SIZE_BYTES).toByteString().hex().toLong(radix = 16).toDouble() / UInt.MAX_VALUE.toDouble()
        return lifeOnceSeen.start + (lifeOnceSeen.endInclusive - lifeOnceSeen.start) * share
    }

    // False when a room with something to end could not be read to the head of its log.
    private suspend fun endPassed(): Boolean {
        val now = serverClock.now()
        nextEnd.value = sync.state.value.exchange_ends.values.map { it.toInstant() }.filter { it > now }.minOrNull()
        val me = account() ?: return true
        if (!serverClock.heard.value || !rooms.synced.value) return true
        var allRead = true
        for (room in rooms.state.value.rooms.keys) {
            if (passed(room, me).isEmpty()) continue
            // The room may have been answered on another device since the last notice this one got.
            if (readToHead(room)) passed(room, me).forEach { end(room, me, it) } else allRead = false
        }
        return allRead
    }

    private suspend fun readToHead(room: RoomId): Boolean = catchNonCancel({ e ->
        env.log.info("sticker_exchange_catch_up_failed", "room_id" to room.bytes.hex(), cause = e)
        false
    }) { room.bytes in rooms.catchUp(listOf(room.bytes)) }

    private suspend fun end(room: RoomId, me: AccountId, exchange: Running) {
        try {
            if (exchange.owner == me) feed.hide(room, exchange.stuck.author, exchange.stuck.sticker.id) else ends.endOwn(room, exchange.stuck)
            env.log.info("sticker_exchange_timed_out", "room_id" to room.bytes.hex())
        } catch (e: ClientError) {
            refused += exchange.key
            env.log.warn("sticker_exchange_end_failed", "room_id" to room.bytes.hex(), cause = e)
        }
    }

    private fun passed(room: RoomId, me: AccountId): List<Running> {
        val moments = sync.state.value.exchange_ends
        val now = serverClock.now()
        return running(room, me).filter { it.key !in refused && moments[it.key]?.let { end -> end.toInstant() <= now } == true }
    }

    private fun running(room: RoomId, me: AccountId): List<Running> {
        val written = writtenBy(me, room)
        val entries = feed.heldEntries(room).standingAt(serverClock.now())
        val members = membersOf(room)?.takeIf { me in it } ?: return emptyList()
        return foldStickers(entries, members).flatMap { (owner, stack) ->
            (stack.shown + stack.waiting)
                .filter { if (owner == me) written.leavesUnanswered(it) else written.askedAndGotAnswer(it) }
                .map { Running("${stickerKey(room, it.sticker.id)}/${it.author.bytes.hex()}", owner, it) }
        }
    }

    // A device added again still waits for what its account wrote meanwhile, an answer among it.
    private fun membersOf(room: RoomId): Map<AccountId, Long>? = rooms.state.value.rooms[room]
        ?.takeIf { !it.joining && !it.leaving && it.broken == null && it.forwardsOwed == null }
        ?.policy?.members?.associate { AccountId(it.account) to it.sinceEpoch }

    // A write moves from the exchanges to the queue and from there to the store, so they are read in that order.
    private fun writtenBy(me: AccountId, room: RoomId): OwnWrites {
        val answering = outbox.value.exchanges.filter { it.upload?.rooms?.singleOrNull() == room.bytes }.mapNotNull { it.content?.answer }
        return OwnWrites(me, answering, feed.queuedContent(room), feed.stored(room))
    }

    private class OwnWrites(val me: AccountId, val answering: List<Answer>, val queued: List<Content>, val stored: List<Written>) {
        private val hidden = newest(Content(hidden = Hidden()))?.hidden?.authors.orEmpty()

        private fun newest(named: Content): Content? = objectKey(named)?.let { newestOwn(queued, stored, me, it) }

        fun leavesUnanswered(stuck: StuckSticker): Boolean {
            val exchange = stuck.exchange ?: return false
            val answer = Answer(author = stuck.author.bytes, sticker = stuck.sticker.id)
            val answered = exchange.answer != null || newest(Content(answer = answer)) != null ||
                answering.any { it.author == answer.author && it.sticker == answer.sticker }
            return !answered && hidden.none { it.author == answer.author && answer.sticker in it.ids }
        }

        fun askedAndGotAnswer(stuck: StuckSticker): Boolean = stuck.author == me && stuck.exchange?.opened == true &&
            newest(Content(note = Note(sticker = Sticker(id = stuck.sticker.id)))) != null
    }

    private fun account(): AccountId? = (identity.state.value as? IdentityState.Ready)?.account
}
