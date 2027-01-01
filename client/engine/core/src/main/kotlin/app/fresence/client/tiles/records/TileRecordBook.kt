package app.fresence.client.tiles.records

import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.ContentWriter
import app.fresence.client.delivery.objectKey
import app.fresence.client.delivery.tileRecordsKey
import app.fresence.client.identity.IdentityState
import app.fresence.client.identity.accountGroupId
import app.fresence.client.identity.requireReady
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.RandomSource
import app.fresence.client.runtime.Serial
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.catchNonCancel
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.RecordsBound
import app.fresence.model.RoomId
import app.fresence.model.editedAt
import app.fresence.model.fits
import app.fresence.model.foldedRecordId
import app.fresence.model.friendMayAdd
import fresence.content.v1.Content
import fresence.content.v1.FieldValue
import fresence.content.v1.TileRecord
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.onSubscription
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

private const val RECORD_ID_BYTES = 16

internal enum class RecordRefusal { TOO_LARGE, GONE, FRIEND_FULL, TILE_FULL, ACCOUNT_FULL }

/** One `add` a friend did on the tile in [room]; [round] and [n] are those of the touch. */
internal class FriendAdd(val room: RoomId, val by: AccountId, val device: DeviceId, val round: Int, val n: Long)

private sealed interface Step {
    class Write(val record: TileRecord) : Step

    class Stop(val refusal: RecordRefusal?) : Step
}

/** The records of the owner's tiles. A write returns once it is on disk and shown, before the server has it. */
internal class TileRecordBook(
    private val identity: StateFlow<IdentityState>,
    private val store: ContentStore,
    private val writer: ContentWriter,
    private val clock: ServerClock,
    private val random: RandomSource,
    private val log: Logger,
    private val copyWait: Duration,
) {
    private val serial = Serial()

    /** Takes over the records of removed devices and closes the own months of a past year, until cancelled. */
    suspend fun inherit() {
        merge(store.changed.onSubscription { emit(ByteString.EMPTY) }, writer.queued, identity).conflate().collect {
            catchNonCancel({ e -> log.warn("tile_records_not_inherited", cause = e) }) {
                // A sibling that copies first takes the old object away, and then there is nothing left to copy here.
                if (inheritance()?.second?.copies?.isNotEmpty() == true) delay(copyWait * Random.nextDouble())
                serial.run("write") { inheritance()?.let { (group, asked) -> apply(group, asked) } }
            }
        }
    }

    private fun inheritance(): Pair<ByteArray, Inheritance>? {
        val me = identity.value as? IdentityState.Ready ?: return null
        val chain = me.chains[me.account] ?: return null
        val group = accountGroupId(me.account)
        val unsent = writer.unsentRecords(group)
        val year = monthOf(clock.now(), TimeZone.UTC).substringBefore('-')
        val removed = { device: ByteString -> chain.revoked(DeviceId(device)) }
        return group to inheritRecords(store.all(group.toByteString()), unsent, removed, me.device.bytes, year, random::newPart)
    }

    private suspend fun apply(group: ByteArray, asked: Inheritance) {
        asked.copies.forEach { writer.queue(group, Content(tile_records = it)) }
        val waiting = writer.heldKeys(group)
        asked.removals.filterNot { objectKey(Content.ADAPTER.decode(it.content)) in waiting }.forEach { writer.queueYielding(it) }
    }

    fun records(tile: String): Flow<List<TileRecord>> =
        merge(store.changed.onSubscription { emit(ByteString.EMPTY) }, writer.queued, identity).map { now(tile) }.distinctUntilChanged()

    fun now(tile: String): List<TileRecord> = (identity.value as? IdentityState.Ready)?.let { shelf(it).recordsOf(tile) }.orEmpty().filterNot { it.deleted }

    fun newId(): ByteString = random.bytes(RECORD_ID_BYTES).toByteString()

    suspend fun add(tile: String, at: Instant, zone: TimeZone, fields: Map<String, FieldValue>, id: ByteString = newId()): RecordRefusal? =
        write(tile, zone) { _, now ->
            Step.Write(TileRecord(id = id, at = at.toJavaInstant(), zone = zone.id, fields = fields, edited_at = editedAt(now, null).toJavaInstant()))
        }

    /** Changes only the fields named in [fields], null takes one away: a field the program no longer declares stays. */
    suspend fun edit(tile: String, id: ByteString, at: Instant, zone: TimeZone, fields: Map<String, FieldValue?>): RecordRefusal? =
        replace(tile, id, zone, ifGone = RecordRefusal.GONE) { held ->
            val kept = held.fields - fields.keys
            held.copy(at = at.toJavaInstant(), fields = kept + fields.mapNotNull { (name, value) -> value?.let { name to it } })
        }

    suspend fun delete(tile: String, id: ByteString, zone: TimeZone): RecordRefusal? =
        replace(tile, id, zone, ifGone = null) { it.copy(fields = emptyMap(), deleted = true) }

    suspend fun fold(tile: String, act: FriendAdd, at: Instant, zone: TimeZone, fields: Map<String, FieldValue>): RecordRefusal? =
        write(tile, zone) { held, _ ->
            val id = foldedRecordId(act.room.bytes, act.device.bytes, act.round, act.n)
            when {
                held.any { it.id == id } -> Step.Stop(null)
                !friendMayAdd(held, act.by.bytes, at) -> Step.Stop(RecordRefusal.FRIEND_FULL)
                else -> Step.Write(
                    TileRecord(id = id, at = at.toJavaInstant(), zone = zone.id, by_ = act.by.bytes, fields = fields, room = act.room.bytes),
                )
            }
        }

    private suspend fun replace(tile: String, id: ByteString, zone: TimeZone, ifGone: RecordRefusal?, change: (TileRecord) -> TileRecord): RecordRefusal? =
        write(tile, zone) { held, now ->
            val before = held.find { it.id == id && !it.deleted } ?: return@write Step.Stop(ifGone)
            Step.Write(change(before).copy(edited_at = editedAt(now, before.edited_at?.toKotlinInstant()).toJavaInstant()))
        }

    private suspend fun write(tile: String, zone: TimeZone, step: (List<TileRecord>, Instant) -> Step): RecordRefusal? = serial.run("write") {
        val me = identity.value.requireReady()
        val shelf = shelf(me)
        val now = clock.now()
        when (val next = step(shelf.recordsOf(tile), now)) {
            is Step.Stop -> next.refusal
            is Step.Write if !next.record.fits() -> RecordRefusal.TOO_LARGE
            is Step.Write -> when (val put = shelf.put(tile, monthOf(now, zone), next.record)) {
                is Shelved.Full -> refusalOf(put.bound)
                is Shelved.In -> {
                    writer.queue(accountGroupId(me.account), Content(tile_records = put.written))
                    null
                }
            }
        }
    }

    // The queue is read first: a row leaves it only after the log holds its write.
    private fun shelf(me: IdentityState.Ready): TileRecordShelf {
        val group = accountGroupId(me.account)
        val unsent = writer.unsentRecords(group)
        val logged = store.all(group.toByteString()).mapNotNull { it.content.tile_records }
        return TileRecordShelf((logged + unsent).associateBy(::tileRecordsKey).values.toList(), me.device.bytes, random::newPart)
    }
}

private fun monthOf(now: Instant, zone: TimeZone): String = now.toLocalDateTime(zone).date.toString().substringBeforeLast('-')

private fun refusalOf(bound: RecordsBound): RecordRefusal = when (bound) {
    RecordsBound.OBJECT -> RecordRefusal.TOO_LARGE
    RecordsBound.TILE -> RecordRefusal.TILE_FULL
    RecordsBound.ACCOUNT -> RecordRefusal.ACCOUNT_FULL
}
