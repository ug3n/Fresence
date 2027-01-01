package app.fresence.client.delivery

import app.fresence.client.crypto.MlsCrypto
import app.fresence.client.crypto.MlsStateLost
import app.fresence.client.crypto.Outgoing
import app.fresence.client.delivery.publish.without
import app.fresence.client.identity.AccountObjects
import app.fresence.client.identity.AccountWrite
import app.fresence.client.identity.LoggedObject
import app.fresence.client.identity.OwnWrite
import app.fresence.client.identity.QueueMoved
import app.fresence.client.identity.foldRank
import app.fresence.client.identity.isRemoval
import app.fresence.client.identity.newestByKey
import app.fresence.client.rooms.GatedRoomService
import app.fresence.client.rooms.LogEvent
import app.fresence.client.rooms.LogSink
import app.fresence.client.rooms.MAX_ACCOUNTS
import app.fresence.client.rooms.MAX_LEAVES
import app.fresence.client.rooms.RoomPolicy
import app.fresence.client.rooms.RoomReason
import app.fresence.client.rpc.IN_DOUBT_REASONS
import app.fresence.client.rpc.LimitOwner
import app.fresence.client.rpc.LimitPasses
import app.fresence.client.rpc.OutboxLoop
import app.fresence.client.rpc.REASON_CONFLICT
import app.fresence.client.rpc.REASON_DEVICE_REMOVED
import app.fresence.client.rpc.REASON_GROUP_NOT_FOUND
import app.fresence.client.rpc.REREAD_REASONS
import app.fresence.client.rpc.SendOutcome
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.clears
import app.fresence.client.rpc.limitKind
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.UNREACHABLE_CAP
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.runtime.derived
import app.fresence.client.store.MlsStore
import app.fresence.client.store.OutboxStore
import app.fresence.client.store.RowWrite
import app.fresence.client.store.refusalOf
import app.fresence.mls.Leaf
import app.fresence.mls.MlsException
import app.fresence.mls.Processed
import app.fresence.model.ANSWER_MAX_BYTES
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.STICKERS_PER_ROOM
import app.fresence.model.accountKey
import app.fresence.model.fits
import app.fresence.model.tiles.compareRank
import app.fresence.model.tiles.tileBodyFits
import app.fresence.protocol.TILE_RECORDS_OBJECT_MAX_BYTES
import app.fresence.protocol.decodeUntrusted
import fresence.content.v1.Answer
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.Forwarded
import fresence.content.v1.Forwards
import fresence.content.v1.Note
import fresence.content.v1.SectionContent
import fresence.content.v1.Sticker
import fresence.content.v1.TileInput
import fresence.content.v1.TileRecords
import fresence.content.v1.Tombstone
import fresence.local.v1.ContentWrite
import fresence.local.v1.SendAttempt
import fresence.local.v1.StoredObject
import fresence.rooms.v1.SendMessageRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import okio.IOException
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant
import kotlin.time.toKotlinInstant

private const val OBJECT = "object"
private const val ECHO = "content_echo"
private const val ATTEMPT = "content_attempt"
private const val SEND_TRIES = 4
private const val CHANGES_BUFFER = 64
private const val OUTBOX_WRITE_FAILED = "outbox_write_failed"
private const val MLS_STRIKES = 3
private const val NOTE_KEY = "note/"
internal const val ANSWER_KEY = "answer/"
private const val FORWARDS_KEY = "forwards/"
private const val REPEATS_DONE_KEY = "repeats-done/"
private const val SLOT_BYTES = 16
private val RETRY_FIRST = 1.seconds
private val LOCAL_FAILURE_WAIT = 10.seconds
private val LOST_RACE_CAP = 10.seconds
private val WEDGED_WAIT = 5.minutes
private val RETRY_REASONS = IN_DOUBT_REASONS + REASON_CONFLICT + REREAD_REASONS + OUTBOX_WRITE_FAILED

// One object as its last write left it: author and device from the sender's leaf, seq of the log entry that carried it,
// valueSeq of the entry that first carried this value: a repeat takes a new seq and keeps the valueSeq.
class Written(
    val group: ByteString,
    val author: AccountId,
    val device: DeviceId,
    val key: String,
    val seq: Long,
    val receivedAt: Instant,
    val content: Content,
    val firstSeq: Long = seq,
    val firstReceivedAt: Instant = receivedAt,
    val valueSeq: Long = seq,
    val forwarded: Boolean = false,
    val own: OwnWrite? = null,
)

// The name of the object a message writes, within its author; null for a body this build does not know. A deletion marker
// names the same object as the write it removes. A section, a scene, a drawing of a tile with its renewal and its withdrawal,
// waiting touches and a reading are per device, everything else per account.
internal const val SECTION_KEY = "section"
private const val SCENE_KEY = "scene/"
private const val SCENE_PATCH_KEY = "scene-patch/"
private const val TILE_VIEW_KEY = "tile-program/"
private const val TILE_STATE_KEY = "tile-state/"
private const val TOUCHES_KEY = "touches/"
private const val READING_KEY = "reading/"
private const val TILE_RECORDS_KEY = "tile-records/"
private const val TILE_INPUT_KEY = "tile-input/"
private const val TILE_DRAWING_KEY = "tile/"
private const val TILE_RENEWAL_KEY = "tile-renewal/"
private const val TILE_WITHDRAWN_KEY = "tile-withdrawn/"
private val DRAWN_TILE_KEYS = listOf(TILE_DRAWING_KEY, TILE_RENEWAL_KEY, TILE_WITHDRAWN_KEY)
private val SHARED_TILE_KEYS = listOf(TILE_VIEW_KEY, TILE_STATE_KEY, TOUCHES_KEY)

internal fun sceneKey(key: String): Boolean = key.startsWith(SCENE_KEY) || key.startsWith(SCENE_PATCH_KEY)

// What a section of its device draws: the section itself and the scenes.
internal fun drawnKey(key: String): Boolean = key == SECTION_KEY || sceneKey(key)

internal fun perDevice(key: String): Boolean = drawnKey(key) || drawnTileKey(key) || key.startsWith(TOUCHES_KEY) || readingKey(key)

private fun drawnTileKey(key: String): Boolean = DRAWN_TILE_KEYS.any(key::startsWith)

internal fun readingKey(key: String): Boolean = key.startsWith(READING_KEY)

// The device in the key of a records object is a part of its name and not the sender: a repeat of any own device is the same
// object, and it outlives its device.
private fun recordsKey(key: String): Boolean = key.startsWith(TILE_RECORDS_KEY)

private fun accountGroupKey(key: String): Boolean = key.startsWith("account/") || key.startsWith(REPEATS_DONE_KEY) ||
    readingKey(key) || recordsKey(key) || key.startsWith(TILE_INPUT_KEY)

internal fun tileKey(key: String): Boolean = drawnTileKey(key) || SHARED_TILE_KEYS.any(key::startsWith)

// The order in which a device added later needs the logged objects: what keeps it from publishing what the person
// hid, then what the person looks at first. Records can be megabytes and go last. Removals come after all of these.
private val REPEAT_ORDER: List<(String) -> Boolean> = listOf(
    { it == "account/hide" || it == "account/incognito" || it.startsWith("account/room_incognito/") || it.startsWith(TILE_WITHDRAWN_KEY) },
    { it == "account/main_card" || it.startsWith("account/room_cards/") },
    { it == "card" || drawnKey(it) || tileKey(it) },
    { it == "account/name_secret" || it == "avatar" || it.startsWith("avatar/") },
    { it == "hidden" || it.startsWith(NOTE_KEY) || it.startsWith(ANSWER_KEY) },
    { !recordsKey(it) },
    { true },
)

internal fun repeatRank(content: Content): Int {
    val removal = content.tombstone != null || content.account?.isRemoval == true
    val key = objectKey(content).orEmpty()
    return if (removal) REPEAT_ORDER.size else REPEAT_ORDER.indexOfFirst { it(key) }
}

private fun sendRank(row: ContentWrite): Int {
    val content = Content.ADAPTER.decode(row.content)
    return if (content.restates()) repeatRank(content) else -1
}

// A copy of logged objects, never the newest word of this account on one.
private fun Content.restates(): Boolean = repeats_seq != 0L || forwards != null

internal fun tileViewKey(tile: String): String = "$TILE_VIEW_KEY$tile"

internal fun tileStateKey(tile: String): String = "$TILE_STATE_KEY$tile"

internal fun touchesKey(owner: AccountId, tile: String): String = "$TOUCHES_KEY${owner.bytes.hex()}/$tile"

internal fun objectKey(content: Content): String? = when {
    content.tombstone != null -> content.tombstone?.removed?.let(::objectKey)
    content.card != null -> "card"
    content.section != null -> SECTION_KEY
    content.account != null -> content.account?.let(::accountKey)
    content.avatar != null -> content.avatar?.let(::avatarKey)
    content.hidden != null -> "hidden"
    content.note != null -> content.note?.sticker?.id?.let { "$NOTE_KEY${it.hex()}" }
    content.answer != null -> content.answer?.let { "$ANSWER_KEY${it.author.hex()}/${it.sticker.hex()}" }
    else -> drawingKey(content) ?: interactiveKey(content) ?: deviceNamedKey(content)
}

private fun bodyFits(content: Content): Boolean = tileBodyFits(content) &&
    content.answer?.let { Answer.ADAPTER.encodedSize(it) <= ANSWER_MAX_BYTES } != false &&
    content.tile_records?.fits() != false &&
    content.tile_input?.fits() != false

private fun deviceNamedKey(content: Content): String? = content.reading?.element?.let { "$READING_KEY${it.id}" }
    ?: content.repeats_done?.let { "$REPEATS_DONE_KEY${it.device.hex()}" }
    ?: content.tile_records?.let(::tileRecordsKey)
    ?: content.tile_input?.let(::tileInputKey)

internal fun tileInputKey(input: TileInput): String = with(input) { "$TILE_INPUT_KEY$tile/${this.input}/${device.hex()}" }

internal fun tileRecordsKey(records: TileRecords): String = with(records) { "$TILE_RECORDS_KEY$tile/$month/${device.hex()}/$part" }

private val MONTH_OR_YEAR = Regex("""\d{4}(-\d{2})?""")

internal fun TileRecords.fits(): Boolean = tile.isNotEmpty() && MONTH_OR_YEAR.matches(month) && device.size > 0 &&
    TileRecords.ADAPTER.encodedSize(this) <= TILE_RECORDS_OBJECT_MAX_BYTES

private fun interactiveKey(content: Content): String? = content.tile_view?.let { tileViewKey(it.tile) }
    ?: content.tile_snapshot?.let { tileStateKey(it.tile) }
    ?: content.tile_touches?.let { touchesKey(AccountId(it.owner), it.tile) }

private fun drawingKey(content: Content): String? = content.scene?.let { "$SCENE_KEY${it.tile}/${it.cols}x${it.rows}" }
    ?: content.scene_patch?.let { "$SCENE_PATCH_KEY${it.tile}/${it.cols}x${it.rows}" }
    ?: content.tile_drawing?.let { "$TILE_DRAWING_KEY${it.tile}" }
    ?: content.tile_renewal?.let { "$TILE_RENEWAL_KEY${it.tile}" }
    ?: content.tile_withdrawal?.let { "$TILE_WITHDRAWN_KEY${it.tile}" }

private fun avatarKey(avatar: fresence.content.v1.Avatar): String = if (avatar.name.size == 0) "avatar" else "avatar/${avatar.name.hex()}"

// The name of a write in the outbox. A batch of a forward has one here and none in the store: it is no object.
private fun rowKey(content: Content): String? = objectKey(content) ?: content.forwards?.let { "$FORWARDS_KEY${it.batch}" }

private fun attemptKey(content: ByteString): String = rowKey(Content.ADAPTER.decode(content)).orEmpty()

private fun sectionOf(row: ContentWrite): SectionContent? = Content.ADAPTER.decode(row.content).section

private fun postsOf(row: ContentWrite): Set<String> = sectionOf(row)?.postIds().orEmpty()

private fun madeByPerson(row: ContentWrite): Boolean {
    if (row.derived_by.size > 0) return false
    val content = Content.ADAPTER.decode(row.content)
    return content.card == null && content.forwards == null && content.tile_input == null
}

private fun ContentStore.movedPast(row: ContentWrite): Boolean {
    if (row.derived_by.size == 0) return false
    val key = objectKey(Content.ADAPTER.decode(row.content)) ?: return false
    return loggedSeq(row.group, row.derived_by, key, row.derived_device) > row.base
}

private fun holdsOwnRecords(row: ContentWrite, account: ByteString?): Boolean =
    row.group == account && madeByPerson(row) && Content.ADAPTER.decode(row.content).tile_records != null

private fun replaces(held: ContentWrite, group: ByteString, key: String?): Boolean =
    key != null && held.group == group && rowKey(Content.ADAPTER.decode(held.content)) == key

// The last section of each room the server took and the log has not shown yet. A next one queued over it keeps it.
private class AcceptedSections {
    private val held = MutableStateFlow(emptyMap<ByteString, ByteString>())
    val changes: StateFlow<*> get() = held

    fun took(row: ContentWrite) = held.update { it + (row.group to row.content) }

    fun forget(group: ByteString) = held.update { it - group }

    fun read(group: ByteString, content: ByteString) = held.update { if (it[group] == content) it - group else it }

    fun under(writes: List<ContentWrite>): Map<RoomId, SectionContent> {
        val sections = held.value
        return writes.filter { it.group in sections && sectionOf(it) != null }
            .associate { RoomId(it.group) to checkNotNull(Content.ADAPTER.decode(sections.getValue(it.group)).section) }
    }
}

private fun isRepeat(row: ContentWrite): Boolean = Content.ADAPTER.decode(row.content).restates()

private fun forwardsOf(row: ContentWrite): Forwards? = Content.ADAPTER.decode(row.content).forwards

// The rows of a room as last read. A write only names the ones to read again, so a write that failed leaves no trace.
// Not a data class: a fill is kept by compareAndSet, so a write must leave an instance that equals no earlier one.
private class HeldRows(val rows: Map<ByteString, Written>?, val stale: Set<ByteString> = emptySet()) {
    val all by lazy { rows.orEmpty().entries.sortedBy { it.key }.map { it.value } }
    val tiles by lazy { all.filter { tileKey(it.key) } }
}

// Plaintext of the encrypted state, one row per object: the last write in log order wins, a deletion marker is a write, a
// repeat counts at the place of the write it repeats.
// Rows live next to the MLS records in MlsStore, so one file write covers both.
class ContentStore(internal val store: MlsStore, private val log: Logger) {
    private val heldRows = MutableStateFlow(emptyMap<ByteString, HeldRows>())

    init {
        store.onWrite(::markStale)
        store.moveUnversionedRows(OBJECT, log)
    }

    private val mutableChanged = MutableSharedFlow<ByteString>(extraBufferCapacity = CHANGES_BUFFER)

    // The group whose objects changed.
    val changed: SharedFlow<ByteString> = mutableChanged.asSharedFlow()

    // The row a write would leave, for the caller to put in the same file write as the log position it belongs to.
    fun stage(
        group: ByteString,
        author: AccountId,
        device: DeviceId,
        key: String,
        seq: Long,
        receivedAt: Instant,
        content: Content,
        sentHere: Boolean = false,
    ): RowWrite? {
        val id = rowId(group, author, device.takeIf { perDevice(key) }, key)
        val stored = store.row(OBJECT, id)?.let { read(group, id, it) }
        val valueSeq = valueSeqOf(seq, content.repeats_seq)
        if (stored != null && !stored.givesWay(content, seq, valueSeq)) return null
        val held = stored?.takeUnless { it.forwarded || (bothPhotoAnswers(it.content, content) && it.valueSeq != valueSeq) }
        val editedHere = sentHere && content.repeats_seq == 0L
        val earlier = held?.own.takeUnless { editedHere }
        val row = StoredObject(
            seq = seq,
            own_seq = if (editedHere && content.account != null) seq else earlier?.seq ?: 0,
            own = earlier?.content,
            received_at = receivedAt.toJavaInstant(),
            first_seq = held?.firstSeq ?: valueSeq,
            first_received_at = (held?.firstReceivedAt ?: receivedAt).toJavaInstant(),
            content = content.copy(repeats_seq = 0),
            repeats_seq = content.repeats_seq,
        )
        return RowWrite(OBJECT, id, row.encodeByteString())
    }

    fun stageForwarded(next: Written): RowWrite? {
        val id = rowId(next.group, next.author, next.device.takeIf { perDevice(next.key) }, next.key)
        val held = store.row(OBJECT, id)?.let { read(next.group, id, it) }
        if (held != null) {
            val later = if (bothPhotoAnswers(held.content, next.content)) held.valueSeq > next.valueSeq else held.forwarded && held.seq < next.seq
            if (!later) return null
        }
        val row = StoredObject(
            seq = next.seq,
            received_at = next.receivedAt.toJavaInstant(),
            first_seq = next.firstSeq,
            first_received_at = next.firstReceivedAt.toJavaInstant(),
            content = next.content.copy(repeats_seq = 0),
            forwarded = true,
        )
        return RowWrite(OBJECT, id, row.encodeByteString())
    }

    private fun Written.givesWay(to: Content, seq: Long, valueSeq: Long): Boolean {
        if (!forwarded && this.seq >= seq) return false
        if (bothPhotoAnswers(content, to)) return valueSeq <= this.valueSeq
        val rank = rankOver(to, this)
        return forwarded || rank > 0 || (rank == 0 && this.valueSeq <= valueSeq)
    }

    // The state of a tile, the zone of the tiles and a RepeatsDone have a rank of their own, above the log order.
    private fun rankOver(content: Content, held: Written): Int {
        val next = content.tile_snapshot ?: return foldRank(content, held.content)
        return held.content.tile_snapshot?.let { compareRank(next, it) } ?: 0
    }

    fun stageEcho(group: ByteString, key: String, content: ByteString): RowWrite = RowWrite(ECHO, objectId(group, key), content)

    fun echoed(group: ByteString, key: String): ByteString? = store.row(ECHO, objectId(group, key))

    fun clearEcho(group: ByteString, key: String) = store.removeRow(ECHO, objectId(group, key))

    fun clearEcho(group: ByteString, key: String, holding: ByteString) = store.removeRow(ECHO, objectId(group, key), holding)

    fun forwardEchoes(): List<Pair<ByteString, ByteString>> {
        val separator = "/$FORWARDS_KEY".encodeUtf8()
        return store.rows(ECHO) { it.lastIndexOf(separator) >= 0 }.map { (id, sent) -> id.substring(0, id.lastIndexOf(separator)) to sent }
    }

    fun stageAttempt(group: ByteString, key: String, attempt: SendAttempt): RowWrite = RowWrite(ATTEMPT, objectId(group, key), attempt.encodeByteString())

    fun stageNoAttempt(group: ByteString, key: String): RowWrite = RowWrite(ATTEMPT, objectId(group, key), null)

    fun attempt(group: ByteString, key: String): SendAttempt? = store.row(ATTEMPT, objectId(group, key))?.let(SendAttempt.ADAPTER::decode)

    // Every sealed write held, with the group it is sealed for.
    fun attempts(): List<Pair<ByteString, SendAttempt>> = store.rows(ATTEMPT).map { (id, row) ->
        val attempt = SendAttempt.ADAPTER.decode(row)
        id.substring(0, id.size - "/${attemptKey(attempt.content)}".encodeUtf8().size) to attempt
    }

    fun notifyChanged(group: ByteString) {
        mutableChanged.tryEmit(group)
    }

    fun loggedSeq(group: ByteString, author: ByteString, key: String, device: ByteString = ByteString.EMPTY): Long =
        all(group).filter { it.author.bytes == author && it.key == key && (device.size == 0 || it.device.bytes == device) }
            .maxOfOrNull { it.seq } ?: 0L

    fun newestTime(group: ByteString): Instant? = all(group).filterNot { it.forwarded }.maxOfOrNull { it.receivedAt }

    fun all(group: ByteString): List<Written> = held(group) { true }.all

    fun tiles(group: ByteString): List<Written> = held(group) { isTileRow(group, it) }.tiles

    private fun held(group: ByteString, wanted: (ByteString) -> Boolean): HeldRows {
        val before = heldRows.updateAndGet { if (group in it) it else it + (group to HeldRows(null)) }.getValue(group)
        val known = before.rows
        if (known != null && before.stale.none(wanted)) return before
        val read = store.rows(OBJECT, group) { known == null || it in before.stale }
            .mapNotNull { (id, row) -> read(group, id, row)?.let { id to it } }
        val now = HeldRows(known.orEmpty() - before.stale + read)
        heldRows.update { if (it[group] === before) it + (group to now) else it }
        return now
    }

    fun touchesKeys(group: ByteString): Set<String> = tiles(group).mapNotNullTo(HashSet()) { written -> written.key.takeIf { it.startsWith(TOUCHES_KEY) } }

    // Removed rather than filtered by the current members: a rejoin makes the author a member again.
    fun stageDropsOfLeft(group: ByteString, holders: Set<ByteString>): List<RowWrite> {
        val held = holders.mapTo(HashSet()) { it.hex() }
        return store.rows(OBJECT, group) { id ->
            val parts = id.substring(group.size).utf8().split('/', limit = 4)
            parts.size == 4 && endsWithMembership(parts[3]) && parts[1] !in held
        }.keys.map { RowWrite(OBJECT, it, null) }
    }

    fun dropReadings(group: ByteString, of: (DeviceId) -> Boolean) {
        val gone = all(group).filter { readingKey(it.key) && of(it.device) }.map { rowId(group, it.author, it.device, it.key) }
        if (gone.isNotEmpty()) store.removeRows(OBJECT, gone)
    }

    private fun endsWithMembership(key: String): Boolean = key.startsWith(NOTE_KEY) || key.startsWith(ANSWER_KEY) ||
        drawnKey(key) || tileKey(key)

    private fun markStale(rows: List<RowWrite>) {
        val ids = rows.filter { it.kind == OBJECT }.map { it.id }
        if (ids.isEmpty()) return
        heldRows.update { rooms ->
            rooms.mapValues { (group, held) ->
                val own = ids.filter { it.startsWith(group) }
                if (own.isEmpty()) held else HeldRows(held.rows, held.stale + own)
            }
        }
    }

    private fun isTileRow(group: ByteString, id: ByteString): Boolean = id.startsWith(group) && keyIn(group, id)?.let(::tileKey) == true

    private fun keyIn(group: ByteString, id: ByteString): String? = id.substring(group.size).utf8().split('/', limit = 4).getOrNull(3)

    fun forget(group: ByteString) {
        store.removeRows(OBJECT, store.rows(OBJECT, group).keys.toList())
        store.removeRows(ECHO, store.rows(ECHO, group).keys.toList())
        store.removeRows(ATTEMPT, store.rows(ATTEMPT, group).keys.toList())
        heldRows.update { it - group }
        mutableChanged.tryEmit(group)
    }

    private fun objectId(group: ByteString, key: String): ByteString = Buffer().write(group).writeUtf8("/$key").readByteString()

    private fun rowId(group: ByteString, author: AccountId, device: DeviceId?, key: String): ByteString =
        Buffer().write(group).writeUtf8("/${author.bytes.hex()}/${device?.bytes?.hex().orEmpty()}/$key").readByteString()

    private fun read(group: ByteString, id: ByteString, row: ByteString): Written? {
        val parts = id.substring(group.size).utf8().split('/', limit = 4)
        if (parts.size != 4) return null
        val stored = try {
            completeObject(row)
        } catch (e: IOException) {
            log.warn("content_row_unreadable", "group" to group.hex(), cause = e)
            return null
        }
        val device = parts[2].takeIf { it.isNotEmpty() }?.let { DeviceId(it.decodeHex()) } ?: DeviceId(ByteString.EMPTY)
        return Written(
            group,
            AccountId(parts[1].decodeHex()),
            device,
            parts[3],
            stored.seq,
            checkNotNull(stored.received_at).toKotlinInstant(),
            checkNotNull(stored.content),
            stored.first_seq,
            checkNotNull(stored.first_received_at).toKotlinInstant(),
            valueSeqOf(stored.seq, stored.repeats_seq),
            stored.forwarded,
            stored.takeIf { it.own_seq > 0 }?.let { OwnWrite(it.own_seq, it.own ?: checkNotNull(it.content)) },
        )
    }
}

// A repeat names an entry before its own; any other number is not one and the write counts by its own place.
private fun valueSeqOf(seq: Long, repeatsSeq: Long): Long = if (repeatsSeq in 1..<seq) repeatsSeq else seq

// The arm decides, not the photo in it: builds that judge a photo differently would keep different answers.
internal fun bothPhotoAnswers(a: Content, b: Content): Boolean = a.answer?.photo != null && b.answer?.photo != null

private fun completeObject(row: ByteString): StoredObject {
    val stored = StoredObject.ADAPTER.decodeUntrusted(row)
    if (stored.content == null || stored.received_at == null || stored.first_received_at == null) {
        throw IOException("a stored object without its content or its times")
    }
    return stored
}

// What a forward is checked against: this account, whose other devices may forward too, the account that signed the Welcome
// of this device, null when not known, and the leaves of the group at the log entry that carries the forward.
class ForwardFacts(val own: () -> AccountId?, val addedBy: (ByteArray) -> AccountId?, val leaves: (LogEvent) -> List<Leaf>) {
    companion object {
        val None = ForwardFacts({ null }, { null }, { emptyList() })
    }
}

private const val ACCOUNT_OBJECTS = 3 // a card, an avatar and a hide list

// A full room: the account objects of every member, a section of every device and a full sticker stack on every card.
// Released apps refuse a longer message whole, so a new kind does not raise it: the sender starts one more message.
internal const val MAX_FORWARDS = MAX_ACCOUNTS * ACCOUNT_OBJECTS + MAX_LEAVES + MAX_ACCOUNTS * STICKERS_PER_ROOM

internal fun forwardedKey(content: Content): String? = when {
    content.card != null || content.section != null || content.avatar != null || content.note != null || content.hidden != null ||
        content.answer != null -> objectKey(content)
    else -> null
}

// Receives the application messages a log run produced, in log order, and keeps what a message of a valid sender writes.
// A message of a revoked device, of a body the group may not carry, of an unknown body or of unreadable bytes is dropped
// and logged; the run goes on.
class ContentIntake(
    private val log: Logger,
    private val store: ContentStore,
    private val valid: (Leaf) -> Boolean,
    private val isAccountGroup: (ByteArray) -> Boolean,
    private val confirmed: suspend (ByteArray, ByteArray) -> Unit = { _, _ -> },
    private val forgotten: suspend (ByteArray) -> Unit = {},
    private val dropEchoed: suspend (ByteArray) -> Unit = {},
    private val departing: suspend (suspend () -> Unit) -> Unit = { it() },
    private val unaddressed: suspend (ByteArray) -> Unit = {},
    private val forwardFacts: ForwardFacts = ForwardFacts.None,
) : LogSink {
    override suspend fun left(group: ByteArray) = departing { unaddressed(group) }

    override fun rows(group: ByteArray, event: LogEvent): List<RowWrite> = when (val processed = event.processed) {
        is Processed.Application -> accept(group, event, processed.sender, processed.plaintext)
        is Processed.OwnMessage ->
            processed.plaintext?.let { accept(group, event, processed.sender, it) + listOfNotNull(echo(group, it)) }.orEmpty()
        else -> event.holders?.let { store.stageDropsOfLeft(group.toByteString(), it) }.orEmpty()
    }

    private fun echo(group: ByteArray, plaintext: ByteArray): RowWrite? {
        val key = try {
            rowKey(Content.ADAPTER.decodeUntrusted(plaintext))
        } catch (_: IOException) {
            null
        }
        return key?.let { store.stageEcho(group.toByteString(), it, plaintext.toByteString()) }
    }

    override suspend fun applied(group: ByteArray, events: List<LogEvent>) {
        for (event in events) (event.processed as? Processed.OwnMessage)?.plaintext?.let { confirmed(group, it) }
        if (events.any { it.processed is Processed.Application || it.processed is Processed.OwnMessage }) store.notifyChanged(group.toByteString())
    }

    override suspend fun gone(group: ByteArray, delete: suspend () -> Unit) = departing {
        store.forget(group.toByteString())
        forgotten(group)
        delete()
    }

    override suspend fun reopened(group: ByteArray) {
        dropEchoed(group)
        store.notifyChanged(group.toByteString())
    }

    private fun accept(group: ByteArray, event: LogEvent, sender: Leaf, plaintext: ByteArray): List<RowWrite> {
        if (!valid(sender)) return log.warn("content_sender_dropped", "seq" to event.seq).let { emptyList() }
        val content = try {
            Content.ADAPTER.decodeUntrusted(plaintext)
        } catch (e: IOException) {
            return log.warn("content_unreadable", "seq" to event.seq, cause = e).let { emptyList() }
        }
        val forwards = content.forwards ?: return listOfNotNull(direct(group, event, sender, content))
        val sentHere = event.processed is Processed.OwnMessage
        return if (sentHere) emptyList() else forwarded(group, event, sender, forwards.items)
    }

    private fun forwarded(group: ByteArray, event: LogEvent, sender: Leaf, items: List<Forwarded>): List<RowWrite> {
        val own = forwardFacts.own()
        val from = AccountId(sender.account.toByteString())
        if (isAccountGroup(group)) return log.warn("content_wrong_group", "seq" to event.seq).let { emptyList() }
        if (own == null || (from != own && from != forwardFacts.addedBy(group))) {
            return log.warn("content_forward_sender", "seq" to event.seq).let { emptyList() }
        }
        if (items.size > MAX_FORWARDS) {
            return log.warn("content_forward_over_cap", "seq" to event.seq, "count" to items.size).let { emptyList() }
        }
        val devices = forwardFacts.leaves(event).groupBy({ it.account.toByteString() }, { it.key.toByteString() })
        val refused = mutableMapOf<String, Int>()
        val taken = items.mapNotNull { item ->
            val reason = whyDropped(item, event, own, devices)
            if (reason != null) refused.merge(reason, 1, Int::plus)
            if (reason == null) writtenOf(group.toByteString(), item) else null
        }
        if (refused.isNotEmpty()) log.warn("content_forward_dropped", "seq" to event.seq, "dropped" to refused)
        return taken.groupBy { Triple(it.author, it.key, it.device.takeIf { _ -> perDevice(it.key) }) }
            .mapNotNull { (_, writes) -> store.stageForwarded(standing(writes)) }
    }

    private fun standing(writes: List<Written>): Written =
        writes.sortedBy { it.seq }.reduce { held, next -> if (bothPhotoAnswers(held.content, next.content)) held else next }

    private fun whyDropped(item: Forwarded, event: LogEvent, own: AccountId, devices: Map<ByteString, List<ByteString>>): String? {
        val key = item.content?.let(::forwardedKey)
        val of = devices[item.author]
        return when {
            item.author == own.bytes -> "own"
            of == null -> "not_member"
            key == null -> "kind"
            !bodyFits(checkNotNull(item.content)) -> "bound"
            perDevice(key) && item.device !in of -> "device"
            item.seq >= event.seq || item.first_seq !in 1..item.seq -> "seq"
            !timesFit(item, event.at) -> "time"
            else -> null
        }
    }

    private fun timesFit(item: Forwarded, sentAt: Instant): Boolean {
        val at = item.received_at?.toKotlinInstant() ?: return false
        val first = item.first_received_at?.toKotlinInstant() ?: return false
        return first <= at && at <= sentAt
    }

    private fun writtenOf(group: ByteString, item: Forwarded): Written {
        val content = checkNotNull(item.content)
        return Written(
            group = group,
            author = AccountId(item.author),
            device = DeviceId(item.device),
            key = checkNotNull(forwardedKey(content)),
            seq = item.seq,
            receivedAt = checkNotNull(item.received_at).toKotlinInstant(),
            content = content,
            firstSeq = item.first_seq,
            firstReceivedAt = checkNotNull(item.first_received_at).toKotlinInstant(),
            forwarded = true,
        )
    }

    private fun direct(group: ByteArray, event: LogEvent, sender: Leaf, content: Content): RowWrite? {
        val key = objectKey(content) ?: return log.warn("content_unknown_body", "seq" to event.seq).let { null }
        if (!bodyFits(content)) return log.warn("content_over_bound", "key" to key, "seq" to event.seq).let { null }
        val allowed = if (isAccountGroup(group)) accountGroupKey(key) || key.startsWith("avatar/") else !accountGroupKey(key)
        if (!allowed) return log.warn("content_wrong_group", "key" to key).let { null }
        val author = AccountId(sender.account.toByteString())
        val sentHere = event.processed is Processed.OwnMessage
        return store.stage(group.toByteString(), author, DeviceId(sender.key.toByteString()), key, event.seq, event.at, content, sentHere)
    }
}

// A sticker stands while the target's entry in the member list is the one it was stuck on: a rejoin gives the target a
// new since_epoch and hides the older notes.
internal fun Note.stands(policy: RoomPolicy): Boolean = policy.members.firstOrNull { it.account == target }?.sinceEpoch == target_since_epoch

// False for a note or an answer whose addressee is not the member it was written to. Other objects have no addressee.
internal fun Content.stands(policy: RoomPolicy): Boolean = when {
    note != null -> note?.stands(policy) == true
    answer != null -> policy.members.any { it.account == answer?.author }
    else -> true
}

internal enum class WriteFate { Retry, Final, Wedged }

private enum class Posting { Sent, Stale, Held, LogMoved }

// Shared by the posts of one send, so merging a row again does not start its tries over.
private class Tries {
    private var made = 1

    fun another(): Boolean = made++ < SEND_TRIES
}

internal fun fateOf(e: Exception): WriteFate = when (e) {
    !is ClientError -> WriteFate.Retry
    is ClientError.UpgradeRequired -> WriteFate.Wedged
    ClientError.Offline, ClientError.NotSent, is ClientError.Gone -> WriteFate.Retry
    is ClientError.Limit -> if (e.clears() || e.serverFull()) WriteFate.Retry else WriteFate.Final
    is ClientError.Failed -> if (e.reason in RETRY_REASONS) WriteFate.Retry else WriteFate.Final
    else -> WriteFate.Final
}

private fun Exception.serverFull(): Boolean {
    val kind = (this as? ClientError)?.limitKind() ?: return false
    return kind.passes == LimitPasses.WhenFreed && kind.owner == LimitOwner.Server
}

internal class DeliveredAccountObjects(private val store: ContentStore, private val writer: ContentWriter) : AccountObjects {
    override val changedGroups: Flow<ByteString> = store.changed
    override val unsentChanged: Flow<Any> = writer.queued

    override fun logged(group: ByteString) = store.all(group).map(Written::logged)

    override fun unsent(group: ByteString) =
        writer.queuedWrites(group.toByteArray()).mapNotNull { write -> objectKey(write.content)?.let { it to write } }.toMap()

    override suspend fun write(group: ByteArray, writes: List<AccountWrite>, queued: () -> Unit) = writer.writeAll(group, writes, queued)
}

private fun objectOf(row: ContentWrite): Pair<ByteString, String> = row.group to attemptKey(row.content)

private fun awaitsSpace(row: ContentWrite, e: Exception): Boolean =
    e is ClientError && e.limitKind()?.passes == LimitPasses.WhenFreed && (isRepeat(row) || e is ClientError.Limit && sectionOf(row) != null)

private fun isCardEdit(row: ContentWrite): Boolean = row.base_card != null || row.base_saved != null

// The sealed write a card edit replaced may have reached the log, and only its plaintext tells the merge what the later
// edit was made over. MLS drops the kept plaintexts with the epoch.
private fun buildsOn(row: ContentWrite, earlier: ContentWrite): Boolean = isCardEdit(row) && objectOf(row) == objectOf(earlier)

private fun queuedEdit(row: ContentWrite) = AccountWrite(Content.ADAPTER.decode(row.content), row.base, row.base_card, row.base_saved)

private fun AccountWrite.stillOver(queue: List<ContentWrite>, group: ByteString): Boolean {
    val seen = madeOver?.encodeByteString() ?: return true
    return queue.any { it.group == group && it.refused == null && Content.ADAPTER.decode(it.content).encodeByteString() == seen }
}

// A row left in the queue by a lost state goes once the device is loaded again (dropEchoed).
private suspend inline fun unlessLost(isRead: () -> Boolean): Boolean = catchNonCancel({ e -> if (e is MlsStateLost) false else throw e }, isRead)

private fun Logger.wedged(group: ByteString, e: Exception) {
    if (e is ClientError.UpgradeRequired) {
        warn("content_write_wedged", "group" to group.hex(), cause = e)
    } else {
        error("content_write_wedged", "group" to group.hex(), cause = e)
    }
}

internal fun Written.logged() = LoggedObject(key, seq, content, own, valueSeq)

private fun ContentStore.overLog(row: ContentWrite, write: AccountWrite): AccountWrite? =
    write.over(all(row.group).map(Written::logged).newestByKey()[objectKey(write.content)])

private fun ContentStore.changedByLog(row: ContentWrite): Boolean = queuedEdit(row).let { overLog(row, it) !== it }

// What a queued room card is compared with before it is sent.
internal class RoomCardCheck(val accountGroup: () -> ByteString?, val stillAsks: (ByteString, Card) -> Boolean)

// Sends writes into a group in its current epoch. A write is a row of outbox.pb before anything leaves the device and
// is sent from the call that made it; the row goes once the message was sent and the log read, or when the log shows
// the message. A write that could not leave (offline, rate limit, the epoch kept moving, a failed MLS state write) stays
// a row and the call returns: rows still there are sent again at the start and when the connection returns, after one
// read of the log so a row the server already holds is recognised by its echo and not sent twice. Repeats of one group
// share the reads: one before the first leaves covers those already queued, one after the last confirms them all. A retry of a sealed
// row comes after a read of the log and sends the same bytes, so trying offline seals nothing. A queued card edit is
// read against the log before every try, and merged over a card that changed since it was made. The error of a write the server
// refuses for good reaches the caller. If the person made the write, the row stays marked with the refusal until they
// send it again, delete it or replace it; a card, a section or a restated object is dropped, its source makes it again.
// A repeat has no source that would: refused until space is freed it stays a row and waits alone, a smaller one may fit.
// The refusal of a section is kept on each post it carried. One refused until space is freed is dropped the same way: the
// publisher plans a new section when it is time to ask again. A section with a post its room should no longer get, or a
// room card the account no longer asks for, is dropped instead of sent. A write this build cannot send (upgrade required, a crypto error that repeats) stays a row and
// pauses its group. A write meeting `epoch_moved` is built again after the log was processed: the plaintext goes out in
// the new epoch. A card edit also names how far the log was read when it was merged, and the server refuses it with
// `log_moved` when another device wrote past that.
internal class ContentWriter(
    private val env: CoreEnv,
    private val rooms: GatedRoomService,
    private val session: Session,
    private val crypto: () -> MlsCrypto,
    private val outbox: OutboxStore,
    private val logs: OwnLogs,
    reconnect: Reconnect,
    private val content: ContentStore,
    private val slotKey: suspend () -> ByteString,
    private val accountGroup: () -> ByteString?,
    private val serverClock: ServerClock,
    private val roomCards: RoomCardCheck? = null,
    private val stillLive: suspend (ByteString, Forwards) -> Forwards = { _, queued -> queued },
    random: Random = Random.Default,
) {
    private class Progress(val row: ContentWrite, val posted: Boolean = false, val strikes: Int = 0, val refusal: ClientError? = null)

    private val serial = Mutex()
    private val membership = Mutex()
    private val progress = MutableStateFlow(emptyList<Progress>())
    private val queuedAtRead = mutableMapOf<ByteString, List<ContentWrite>>()
    private val unreadPosts = mutableSetOf<ByteString>()
    private val serverFullFor = RefusedWrites<ByteString>(env.pace)
    private val refusedRepeats = RefusedWrites<Pair<ByteString, String>>(env.pace)

    // What a write() call is sending, left alone by the resend loop: a refusal the loop got would not reach the caller.
    private val calling = MutableStateFlow(emptyList<ContentWrite>())
    private val resend = OutboxLoop(
        name = "content_write",
        log = env.log,
        pace = env.pace,
        reconnect = reconnect,
        first = RETRY_FIRST,
        cap = UNREACHABLE_CAP,
        random = random,
        key = { it.group to postsOf(it).isNotEmpty() },
        next = {
            dropLeftRooms()
            readPostedRepeats()
            outbox.state.value.writes.filter { pending(it) && known(it.group) }
                .map { it to sendRank(it) }.sortedBy { it.second }.map { it.first }
        },
        send = ::resendOnce,
        classify = ::classify,
    )

    val gate = QueueGate()
    val queued: Flow<List<ContentWrite>> = outbox.state.map { it.writes }.distinctUntilChanged()

    // The queued writes which wait for the server to have space.
    val heldBack: Flow<List<ContentWrite>> = combine(queued, serverFullFor.errors, refusedRepeats.errors) { rows, _, _ -> rows.filter(::waitsForSpace) }

    private val accepted = AcceptedSections()
    val acceptedSections: StateFlow<Map<RoomId, SectionContent>> = env.derived(outbox.state, accepted.changes) { accepted.under(outbox.state.value.writes) }

    val fullGroups: StateFlow<Map<ByteString, ClientError>> = serverFullFor.errors.stateIn(env.scope, SharingStarted.Eagerly, emptyMap())

    suspend fun run() {
        catchNonCancel({ e -> env.log.warn("content_attempts_unswept", cause = e) }) { dropOrphanAttempts() }
        coroutineScope {
            launch { serverFullFor.wakeWhenDue(::wake) }
            launch { refusedRepeats.wakeWhenDue(::wake) }
            resend.run()
        }
    }

    // A section that is not meant to go out again is offered only for its posts: the read before the send may show that
    // another own device took them back.
    private fun pending(row: ContentWrite): Boolean = row.refused == null && !progressOf(row).posted && !calledNow(row) && !waitsForSpace(row) &&
        (gate.stands(row) || postsOf(row).isNotEmpty())

    private suspend fun readPostedRepeats() {
        for (group in unreadPosts.toList()) {
            if (outbox.state.value.writes.any { it.group == group && isRepeat(it) && pending(it) }) continue
            readBack(group)
            dropEchoed(group.toByteArray())
            unreadPosts -= group
        }
    }

    private fun waitsForSpace(row: ContentWrite): Boolean = serverFullFor.holds(row.group, Unit) ||
        isRepeat(row) && refusedRepeats.holds(objectOf(row), Unit)

    private suspend fun hold(row: ContentWrite, e: Exception): Boolean {
        if (e !is ClientError) return false
        val waits = awaitsSpace(row, e)
        if (waits) dropRefusedSection(row, e)
        return when {
            e.serverFull() -> serverFullFor.refuse(row.group, Unit, e)
            waits && isRepeat(row) -> refusedRepeats.refuse(objectOf(row), Unit, e)
            else -> waits
        }
    }

    // The log is read first: an earlier attempt with a lost answer may have arrived. The posts are marked in the write
    // that drops the row, so a post shown as refused is in no row that may have reached the room.
    private suspend fun dropRefusedSection(row: ContentWrite, e: ClientError) {
        val section = sectionOf(row) ?: return
        readBack(row.group)
        outbox.edit { box ->
            if (box.writes.none { it === row }) return@edit box
            keepRefusal(row, e)
            box.withAnswer(row.group, section, refusalOf(e)).copy(writes = box.writes.filterNot { it === row })
        }
        dropAttempts(listOf(row))
    }

    // A kill between the outbox edit and the drop leaves an attempt or the echo of a forward whose write is gone. Nothing
    // seals under `serial`.
    private suspend fun dropOrphanAttempts() = serial.withLock {
        val sealed = content.attempts().map { (group, attempt) -> ContentWrite(group, attempt.content) }
        val echoed = content.forwardEchoes().map { (group, sent) -> ContentWrite(group, sent) }
        val queuedRows = outbox.state.value.writes
        val orphans = (sealed + echoed).filter { orphan ->
            queuedRows.none { it.group == orphan.group && it.content == orphan.content || buildsOn(it, orphan) }
        }
        dropAttempts(orphans)
    }

    fun wake() = resend.wake()

    suspend fun sendAgain(chosen: (ContentWrite) -> Boolean) {
        var groups = emptySet<ByteString>()
        outbox.edit { box ->
            groups = box.writes.filter(chosen).mapTo(mutableSetOf()) { it.group }
            box.copy(writes = box.writes.map { if (it.refused != null && chosen(it)) it.copy(refused = null) else it })
        }
        groups.forEach(serverFullFor::accepted)
        resend.retryNow()
    }

    suspend fun discard(chosen: (ContentWrite) -> Boolean) {
        endRows { if (chosen(it)) takenBack(it) else it }
        resend.retryNow()
    }

    // A sealed attempt may have reached the room, so a removal takes the sticker's place.
    private fun takenBack(row: ContentWrite): ContentWrite? {
        if (row.refused != null) return null
        val sticker = Content.ADAPTER.decode(row.content).note?.sticker?.id ?: return row
        if (attemptOf(row) == null) return null
        content.clearEcho(row.group, attemptKey(row.content))
        val named = Content(note = Note(sticker = Sticker(id = sticker)))
        return ContentWrite(row.group, Content(tombstone = Tombstone(removed = named)).encodeByteString())
    }

    // A lost state hides no row: the loop has no wake of its own, its paused retries are what load the device again.
    private suspend fun known(group: ByteString): Boolean = catchNonCancel({ it is MlsStateLost }) {
        crypto().cursor(group.toByteArray()) != null
    }

    private fun isAccountGroup(group: ByteArray): Boolean = accountGroup()?.toByteArray().contentEquals(group)

    private suspend fun dropLeftRooms() {
        val rows = outbox.state.value.writes
        val departed = rows.map { it.group }.distinct().filter { left(it) }
        val broken = departed.filter { isBroken(it) }.toSet()
        val ended = rows.filter { it.group in departed && !calledNow(it) && outOfRoom(it, it.group in broken) !== it }
        if (ended.isEmpty()) return
        env.log.info("content_write_left_room", "count" to ended.size)
        endRows { row -> if (ended.any { it === row } && !calledNow(row)) outOfRoom(row, row.group in broken) else row }
    }

    private suspend fun isBroken(group: ByteString): Boolean = crypto().broken(group.toByteArray()) != null

    private fun outOfRoom(row: ContentWrite, waits: Boolean): ContentWrite? = when {
        // A new row is unposted, and a post under way marks the old one. The outbox skips an equal row, so base, unused
        // for records, has to differ.
        holdsOwnRecords(row, accountGroup()) -> row.copy(base = row.base + 1)
        !madeByPerson(row) || Content.ADAPTER.decode(row.content).note == null -> null
        row.refused != null -> row
        progressOf(row).posted || calledNow(row) -> null
        waits -> row
        else -> row.copy(refused = refusalOf(ClientError.NotFound(RoomReason.NOT_FOUND)))
    }

    // outbox.pb follows the MLS store. The account group keeps its rows: a linked device queues them before its Welcome.
    private suspend fun left(group: ByteString): Boolean {
        val account = accountGroup() ?: return false
        return group != account && absent(group)
    }

    private suspend fun notHeld(group: ByteString): ClientError =
        if (crypto().broken(group.toByteArray()) == null) ClientError.NotFound(RoomReason.NOT_FOUND) else ClientError.Failed(RoomReason.BROKEN)

    private fun Exception.putsOutOf(group: ByteString): Boolean = group != accountGroup() && when (this) {
        is ClientError.NotAllowed -> reason == REASON_DEVICE_REMOVED
        is ClientError.NotFound -> reason == REASON_GROUP_NOT_FOUND
        else -> false
    }

    suspend fun departing(depart: suspend () -> Unit) = membership.withLock { depart() }

    // A read that failed says nothing about the group.
    private suspend fun absent(group: ByteString): Boolean = catchNonCancel({ false }) { crypto().cursor(group.toByteArray()) == null }

    // What will still be sent, so callers may take it as the current value. A repeat is a copy of a logged object, which may
    // have changed since, and is never one.
    fun queued(group: ByteArray): List<Content> = leaving(group).filterNot { it.restates() }

    fun queuedWrites(group: ByteArray): List<AccountWrite> = outbox.state.value.writes
        .filter { it.group == group.toByteString() && it.refused == null }
        .map(::queuedEdit)
        .filterNot { it.content.restates() }

    // With the refused ones: the next write of the object takes their place in the queue and has to hold their records.
    fun unsentRecords(group: ByteArray): List<TileRecords> = contentOf(group) { true }.filterNot { it.restates() }.mapNotNull { it.tile_records }

    fun queuedKeys(group: ByteArray): Set<String> = leaving(group).mapNotNull(::objectKey).toSet()

    // With the refused ones: a yielding write does not replace a refused row and would be queued beside it for ever.
    fun heldKeys(group: ByteArray): Set<String> = contentOf(group) { true }.mapNotNull(::objectKey).toSet()

    private fun leaving(group: ByteArray): List<Content> = contentOf(group) { it.refused == null }

    // Never a current value: shown so the sender can send it again or delete it.
    fun refusedNotes(group: ByteArray): List<Content> = contentOf(group) { it.refused != null }.filter { it.note != null }

    private fun contentOf(group: ByteArray, chosen: (ContentWrite) -> Boolean): List<Content> =
        outbox.state.value.writes.filter { it.group == group.toByteString() && chosen(it) }.map { Content.ADAPTER.decode(it.content) }

    // `restating` names the account whose object the content restates from a view the log may have passed before the
    // row leaves; such a row is dropped when the object moved. A user edit leaves it null and always goes out.
    suspend fun write(group: ByteArray, content: Content, restating: AccountId? = null) {
        writeRow(group, content, restating)
    }

    // Returns once the write is on disk. The loop sends it, and a refusal stays on its row.
    suspend fun queue(group: ByteArray, content: Content) {
        val row = ContentWrite(group.toByteString(), content.encodeByteString())
        enqueue(listOf(row)) ?: throw notHeld(row.group)
        resend.wake()
    }

    // One user edit of several objects: all are on disk before the first leaves, and a refusal of one is thrown only after
    // the others were sent.
    suspend fun writeAll(group: ByteArray, writes: List<AccountWrite>, queued: () -> Unit = {}) {
        var refused: ClientError? = null
        val fresh = writes.map {
            ContentWrite(group.toByteString(), it.content.encodeByteString(), base = it.base, base_card = it.baseCard, base_saved = it.baseSaved)
        }
        sending(fresh, { held -> writes.all { it.stillOver(held, group.toByteString()) } }) { rows, claim ->
            queued()
            for (row in rows) {
                try {
                    send(row, claim)
                } catch (e: ClientError) {
                    refused?.addSuppressed(e) ?: run { refused = e }
                }
            }
        }
        refused?.let { throw it }
    }

    // Queues a logged object again as a repeat, so an edit the log takes before it stays. It yields to a write of the
    // object already queued; the sender reads the log before it leaves and drops it for anything later, deletions included.
    suspend fun repeat(logged: Written) {
        val repeat = logged.content.copy(repeats_seq = logged.valueSeq)
        val device = if (perDevice(logged.key)) logged.device.bytes else ByteString.EMPTY
        queueYielding(ContentWrite(logged.group, repeat.encodeByteString(), logged.author.bytes, logged.seq, derived_device = device))
    }

    suspend fun queueYielding(row: ContentWrite) {
        if (!enqueue(listOf(row), yields = true).isNullOrEmpty()) resend.wake()
    }

    // True once every message is in the outbox, false when the device no longer holds the room.
    suspend fun forward(group: ByteString, messages: List<Forwards>): Boolean {
        val rows = messages.mapIndexed { n, message -> ContentWrite(group, Content(forwards = message.copy(batch = n)).encodeByteString()) }
        if (rows.isEmpty()) return true
        val queued = enqueue(rows) ?: return false
        sendAgain(queued)
        removeRows { row -> row.group == group && forwardsOf(row)?.let { it.batch >= rows.size } == true }
        resend.wake()
        return true
    }

    // An equal batch may be posted already, for the devices of that moment only. A post under way ends first: it marks
    // the row when it returns.
    private suspend fun sendAgain(rows: List<ContentWrite>) = serial.withLock {
        progress.update { held -> held.filterNot { done -> rows.any { it === done.row } } }
    }

    private suspend fun readBack(group: ByteString) {
        catchNonCancel({ e -> env.log.info("content_write_catch_up_failed", cause = e) }) { logs.catchUp(listOf(group)) }
    }

    // The same row as `write`, for a caller with its own backoff: a write that could not leave reaches it as the error.
    // False when the room got nothing: the row was dropped as stale, the device no longer holds the room, or a section is
    // no longer `stillMeant` right before it leaves; that one stays queued for the caller to replace.
    suspend fun writeOrThrow(group: ByteArray, content: Content, stillMeant: () -> Boolean = { true }): Boolean =
        catchNonCancel({ e -> if (hasLeft(group)) false else throw e }) { writeRow(group, content, null, stillMeant)?.getOrThrow() != false }

    suspend fun hasLeft(group: ByteArray): Boolean = membership.withLock { left(group.toByteString()) }

    private suspend fun writeRow(group: ByteArray, content: Content, restating: AccountId?, stillMeant: () -> Boolean = { true }): Result<Boolean>? {
        if (!tileBodyFits(content)) throw ClientError.Limit("tile_object_too_large", null)
        val groupId = group.toByteString()
        val key = objectKey(content)
        val derivedBy = restating?.bytes ?: ByteString.EMPTY
        val base = if (restating != null && key != null) this.content.loggedSeq(groupId, derivedBy, key) else 0L
        val fresh = ContentWrite(groupId, content.encodeByteString(), derivedBy, base)
        return gate.called(fresh, stillMeant) { sending(listOf(fresh)) { rows, claim -> rows.firstOrNull()?.let { send(it, claim) } } }
    }

    // The resend loop leaves the rows alone until the caller is done with them, and the ones `claim` adds.
    private suspend fun <T> sending(
        fresh: List<ContentWrite>,
        stands: (List<ContentWrite>) -> Boolean = { true },
        block: suspend (List<ContentWrite>, claim: (ContentWrite) -> Unit) -> T,
    ): T {
        var claimed = fresh
        calling.update { it + fresh }
        try {
            val queued = enqueue(fresh, stands = stands) ?: throw notHeld(fresh.first().group)
            return block(queued) { row ->
                claimed = claimed + row
                calling.update { it + row }
            }
        } finally {
            calling.update { held -> claimed.fold(held) { left, row -> left - row } }
            resend.wake()
        }
    }

    // A failure when the row stays queued for a later try.
    private suspend fun send(row: ContentWrite, claim: (ContentWrite) -> Unit): Result<Boolean> {
        var leaving = row
        val sent = try {
            if (queuedEdit(row).merges || checkedCard(row) != null) readLogs(row)
            Result.success(mergeAndDeliver(row, claim) { leaving = it })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            when (fateOfRow(leaving, e)) {
                WriteFate.Final -> throw if (e.putsOutOf(leaving.group)) ClientError.NotFound(RoomReason.NOT_FOUND) else e
                WriteFate.Wedged -> env.log.wedged(leaving.group, e)
                WriteFate.Retry -> {
                    hold(leaving, e)
                    env.log.info("content_write_deferred", cause = e)
                }
            }
            Result.failure(e)
        }
        if (!progressOf(leaving).posted && membership.withLock { left(leaving.group) }) throw notHeld(leaving.group)
        return sent
    }

    // False when the row was dropped as stale. A card edit the log moved under is merged again before it leaves.
    private suspend fun mergeAndDeliver(row: ContentWrite, claim: (ContentWrite) -> Unit = {}, merged: (ContentWrite) -> Unit = {}): Boolean {
        val tries = Tries()
        var leaving = row
        while (true) {
            leaving = rebase(leaving, claim) ?: return false
            merged(leaving)
            when (deliver(leaving, tries)) {
                Posting.Sent -> return true
                Posting.Stale, Posting.Held -> return false
                Posting.LogMoved -> Unit
            }
        }
    }

    // The row as it should leave now that the log was read: a card edit is merged over the newest logged card. Null when
    // a removal the edit never saw is there, and the row is dropped.
    private suspend fun rebase(row: ContentWrite, claim: (ContentWrite) -> Unit): ContentWrite? {
        if (progressOf(row).posted) return row
        forwardsOf(row)?.let { return trimmed(row, it) }
        val write = queuedEdit(row)
        if (!write.merges) return row
        val over = content.overLog(row, write.leavingAt(serverClock.now()))
        if (over == null) {
            env.log.debug("content_write_stale", "group" to row.group.hex())
            remove(row)
            return null
        }
        if (over === write) return row
        val merged = row.copy(content = over.content.encodeByteString(), base = over.base, base_card = over.baseCard, base_saved = over.baseSaved)
        claim(merged)
        outbox.edit { box -> box.copy(writes = box.writes.map { if (it === row) merged else it }) }
        return merged
    }

    private suspend fun outdated(row: ContentWrite): Boolean {
        val queued = forwardsOf(row) ?: return queuedEdit(row).merges && content.changedByLog(row)
        return stillLive(row.group, queued) != queued
    }

    // Without what was deleted, expired or lost its author while the row waited; null when nothing is left.
    private suspend fun trimmed(row: ContentWrite, queued: Forwards): ContentWrite? {
        val live = stillLive(row.group, queued)
        if (live == queued) return row
        if (live.items.isEmpty()) {
            env.log.debug("content_write_stale", "group" to row.group.hex())
            remove(row)
            return null
        }
        val rest = row.copy(content = Content(forwards = live).encodeByteString())
        outbox.edit { box -> box.copy(writes = box.writes.map { if (it === row) rest else it }) }
        dropAttempts(listOf(row))
        return rest
    }

    private fun calledNow(row: ContentWrite): Boolean = calling.value.any { it.group == row.group && it.content == row.content }

    // The rows now in the queue, added in one write. A yielding row is left out when a write of its object is there.
    private suspend fun enqueue(fresh: List<ContentWrite>, yields: Boolean = false, stands: (List<ContentWrite>) -> Boolean = { true }): List<ContentWrite>? {
        val queued = mutableListOf<ContentWrite>()
        val replaced = mutableListOf<ContentWrite>()
        membership.withLock {
            if (fresh.any { left(it.group) }) return null
            outbox.edit { box ->
                if (!stands(box.writes)) throw QueueMoved()
                val waiting = box.writes.filter { it.refused == null }.mapTo(mutableSetOf()) { it.group }
                fresh.filter { it.group !in waiting }.forEach { serverFullFor.accepted(it.group) }
                fresh.fold(box) { held, row ->
                    val key = rowKey(Content.ADAPTER.decode(row.content))
                    if (yields && held.writes.any { it.refused == null && replaces(it, row.group, key) }) return@fold held
                    key?.let { content.clearEcho(row.group, it) }
                    val same = held.writes.firstOrNull { it == row }
                    if (same != null) {
                        queued += same
                        return@fold held
                    }
                    val (gone, kept) = held.writes.partition { replaces(it, row.group, key) && !(yields && it.refused != null) }
                    if (gone.isEmpty() && sectionOf(row) != null) accepted.forget(row.group)
                    replaced += gone
                    queued += row
                    held.copy(writes = kept + row)
                }
            }
        }
        dropAttempts(replaced.filterNot { old -> old.derived_by.size == 0 && queued.any { buildsOn(it, old) } })
        return queued
    }

    suspend fun confirmed(group: ByteArray, plaintext: ByteArray) {
        val groupId = group.toByteString()
        val written = plaintext.toByteString()
        removeRead { it.group == groupId && it.content == written }
        accepted.read(groupId, written)
        dropForwardEcho(ContentWrite(groupId, written))
    }

    // Kept while the row is queued only: it holds up to a whole message and no later write needs it.
    private suspend fun dropForwardEcho(row: ContentWrite) {
        if (forwardsOf(row) == null) return
        catchNonCancel({ e -> env.log.warn("content_echo_kept", "group" to row.group.hex(), cause = e) }) {
            content.clearEcho(row.group, attemptKey(row.content), holding = row.content)
        }
    }

    suspend fun forgotten(group: ByteArray) {
        val groupId = group.toByteString()
        val broken = isBroken(groupId)
        endRows { if (it.group == groupId) outOfRoom(it, broken) else it }
    }

    suspend fun unaddress(group: ByteArray) {
        val room = group.toByteString()
        val logged = content.all(room).flatMap { it.content.section?.elements.orEmpty() }.map { it.id }.toSet()
        var ended = emptyList<ContentWrite>()
        outbox.depart(room) { box ->
            ended = box.writes.filter { it.group == room }
            box.without(room, logged).copy(writes = box.writes.mapNotNull { if (it.group == room) outOfRoom(it, waits = false) else it })
        }
        dropAttempts(ended)
    }

    private suspend fun endRows(after: (ContentWrite) -> ContentWrite?) {
        var ended = emptyList<ContentWrite>()
        outbox.edit { box ->
            val rows = box.writes.map { it to after(it) }
            ended = rows.filter { (row, kept) -> kept !== row }.map { it.first }
            box.copy(writes = rows.mapNotNull { it.second })
        }
        dropAttempts(ended)
    }

    suspend fun dropEchoed(group: ByteArray) {
        val groupId = group.toByteString()
        removeRead { it.group == groupId && echoed(it) }
    }

    // Chosen again inside the edit: a write made meanwhile clears the echo and keeps an equal row.
    private suspend fun removeRead(chosen: (ContentWrite) -> Boolean) {
        val read = outbox.state.value.writes.filter { chosen(it) && unlessLost { isRead(it) } }
        if (read.isNotEmpty()) removeRows { row -> read.any { it === row } && chosen(row) }
    }

    // An earlier card edit with the same content may be read before a later one of another content, so equal content is not
    // enough. The echo has to be the last own write read, and the plaintext of the row's own sealed bytes used up by it.
    private suspend fun isRead(row: ContentWrite): Boolean {
        if (!isCardEdit(row)) return true
        val sealed = attemptOf(row) ?: return false
        return echoed(row) && !crypto().holdsSent(row.group.toByteArray(), sealed.wire.toByteArray())
    }

    suspend fun removeRows(chosen: (ContentWrite) -> Boolean) {
        var removed = emptyList<ContentWrite>()
        outbox.edit { box ->
            val (gone, kept) = box.writes.partition(chosen)
            removed = gone
            box.copy(writes = kept)
        }
        dropAttempts(removed)
    }

    // A write that will not be sent again takes its sealed bytes and the record of their plaintext with it. One that
    // could not be dropped is left to the sweep of the next start.
    private suspend fun dropAttempts(rows: List<ContentWrite>) {
        for (row in rows) {
            dropForwardEcho(row)
            if (attemptOf(row) == null) continue
            val cleared = listOf(content.stageNoAttempt(row.group, attemptKey(row.content)))
            catchNonCancel({ e -> env.log.warn("content_attempt_kept", "group" to row.group.hex(), cause = e) }) {
                crypto().discard(row.group.toByteArray(), cleared) { attemptOf(row)?.wire?.toByteArray() }
            }
        }
    }

    private fun attemptOf(row: ContentWrite): SendAttempt? = content.attempt(row.group, attemptKey(row.content))?.takeIf { it.content == row.content }
    private suspend fun resendOnce(row: ContentWrite) {
        if (needsRead(row)) {
            val queuedNow = outbox.state.value.writes
            readLogs(row)
            queuedAtRead[row.group] = queuedNow
        }
        if (echoed(row) && isRead(row)) {
            env.log.debug("content_write_echoed", "group" to row.group.hex())
            removeRows { it === row && echoed(it) }
            if (outbox.state.value.writes.none { it === row }) return
        }
        val left = mergeAndDeliver(row)
        if (!left && postsOf(row).isNotEmpty() && outbox.state.value.writes.any { it === row }) throw ClientError.NotSent
    }

    private fun needsRead(row: ContentWrite): Boolean {
        val queuedThen = queuedAtRead[row.group] ?: return true
        if (queuedEdit(row).merges || checkedCard(row) != null || attemptOf(row) != null || postsOf(row).isNotEmpty()) return true
        return (row.derived_by.size > 0 || forwardsOf(row) != null) && !(isRepeat(row) && queuedThen.any { it === row })
    }

    private fun checkedCard(row: ContentWrite): Card? = roomCards?.let { Content.ADAPTER.decode(row.content).card }

    // A room card is read against the account too, which another device may have edited.
    private suspend fun readLogs(row: ContentWrite) {
        val account = checkedCard(row)?.let { roomCards?.accountGroup?.invoke() }
        if (logs.read(listOfNotNull(account, row.group), postsOf(row)).isNotEmpty()) throw ClientError.NotSent
    }

    private fun carriesStaleCard(row: ContentWrite): Boolean = checkedCard(row)?.let { roomCards?.stillAsks?.invoke(row.group, it) == false }
        ?: false

    private fun carriesUnwantedPost(row: ContentWrite): Boolean =
        sectionOf(row)?.let { !outbox.state.value.stillWants(row.group, it, serverClock.now()) } ?: false

    private fun echoed(row: ContentWrite): Boolean {
        val key = rowKey(Content.ADAPTER.decode(row.content)) ?: return false
        return content.echoed(row.group, key) == row.content
    }

    // Sent too when another sender of the row got there first.
    private suspend fun deliver(row: ContentWrite, tries: Tries): Posting {
        var sent: ContentWrite? = null
        val posting = serial.withLock {
            progressOf(row).refusal?.let { throw it }
            if (outbox.state.value.writes.none { it === row } || progressOf(row).posted) return@withLock Posting.Sent
            val posting = postOrRefuse(row, tries)
            if (posting == Posting.Sent) {
                advance(row) { Progress(row, posted = true, it.strikes) }
                sectionOf(row)?.also { accepted.took(row) }?.let { section -> outbox.edit { it.withAnswer(row.group, section, refusal = null) } }
                sent = row
            }
            if (posting != Posting.Stale) return@withLock posting
            if (outbox.state.value.writes.none { it === row }) return@withLock Posting.Sent
            env.log.debug("content_write_stale", "group" to row.group.hex())
            remove(row)
            Posting.Stale
        }
        sent?.let {
            resend.serverAccepted()
            serverFullFor.accepted(it.group)
            refusedRepeats.accepted(objectOf(it))
            if (isRepeat(it)) {
                unreadPosts += it.group
            } else {
                readBack(it.group)
                if (echoed(it) && unlessLost { isRead(it) }) remove(it)
            }
        }
        return posting
    }

    // A refused row is settled before the send lock is free: a sender waiting for the lock would post it.
    private suspend fun postOrRefuse(row: ContentWrite, tries: Tries): Posting = try {
        post(row, tries)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        if (fateOf(e) == WriteFate.Final && !awaitsSpace(row, e)) {
            keepRefusal(row, e as ClientError)
            refuse(row, e)
        }
        throw e
    }

    // Stale when the log has moved past a derived row, a post of a section is no longer meant for the room, the row
    // has left the queue or the device is out of the room: nothing left. Held when a section may not go out again as it is:
    // the row stays. LogMoved when a card edit has to be merged again.
    private suspend fun post(row: ContentWrite, tries: Tries): Posting {
        val slot = slot(row)
        while (true) {
            settle(row.group)
            if (content.movedPast(row) || carriesUnwantedPost(row) || carriesStaleCard(row)) return Posting.Stale
            // The cursor is taken before the log is compared, so an entry read in between is refused and not overwritten.
            val merges = queuedEdit(row).merges
            val readSeq = row.takeIf { merges }?.let { crypto().cursor(row.group.toByteArray()) }
            if (outdated(row)) return Posting.LogMoved
            val out = sealed(row)
            try {
                val request = SendMessageRequest(
                    group_id = row.group,
                    epoch = out.epoch,
                    message = out.wire.toByteString(),
                    slot = slot,
                    read_seq = readSeq,
                    // A renewal comes with every reading: it wakes no sleeping device.
                    quiet = Content.ADAPTER.decode(row.content).tile_renewal != null,
                )
                return session.call {
                    rooms.joins.confirm(row.group)
                    setOut(row) ?: Posting.Sent.also { rooms.SendMessage().execute(request) }
                }
            } catch (e: ClientError.Failed) {
                if (e.reason !in REREAD_REASONS || !tries.another()) throw e
                logs.catchUp(listOf(row.group))
            } catch (e: ClientError) {
                if (e.putsOutOf(row.group) && readsItsRemoval(row.group)) return Posting.Stale
                throw e
            }
        }
    }

    // The server refuses a removed device before the device has read its removal.
    private suspend fun readsItsRemoval(group: ByteString): Boolean {
        readBack(group)
        return hasLeft(group.toByteArray())
    }

    // Asked right before each request, after a sign-in too, and on the outbox writer, where `discard` decides: a row is
    // either taken back or sent.
    private suspend fun setOut(row: ContentWrite): Posting? {
        var queued = false
        outbox.edit { box ->
            queued = box.writes.any { it === row }
            box
        }
        if (queued) return Posting.Held.takeIf { carriesUnwantedPost(row) || !gate.mayLeave(row) }
        dropAttempts(listOf(row))
        return Posting.Stale
    }

    private suspend fun sealed(row: ContentWrite): Outgoing {
        val group = row.group.toByteArray()
        val key = attemptKey(row.content)
        val held = content.attempt(row.group, key)
        val heldWire = held?.wire?.toByteArray()
        if (held != null && heldWire != null && held.content == row.content && crypto().resendable(group, heldWire, held.sends)) {
            return Outgoing(heldWire, held.epoch, held.sends)
        }
        val dropped = heldWire.takeUnless { isCardEdit(row) && held?.content != row.content }
        return crypto().send(group, row.content.toByteArray(), supersedes = dropped) { out ->
            listOf(content.stageAttempt(row.group, key, SendAttempt(row.content, out.wire.toByteString(), out.epoch, out.sends)))
        }
    }

    // The server drops the entry this device stored before under the same slot. A note has none: stickers count by its
    // first write.
    private suspend fun slot(row: ContentWrite): ByteString {
        val key = rowKey(Content.ADAPTER.decode(row.content))
        if (key == null || key.startsWith(NOTE_KEY)) return ByteString.EMPTY
        return Buffer().write(row.group).writeUtf8(key).hmacSha256(slotKey()).substring(0, SLOT_BYTES)
    }

    // MLS refuses an application message while the group holds a proposal that is not committed.
    private suspend fun settle(group: ByteString) {
        if (!hasProposals(group)) return
        logs.catchUp(listOf(group))
        if (hasProposals(group)) throw ClientError.NotSent
    }

    private suspend fun hasProposals(group: ByteString): Boolean = crypto().pendingProposals(group.toByteArray()).isNotEmpty()

    private suspend fun remove(row: ContentWrite) = removeRows { it === row }

    // Rows match by identity: a write made again is a new row and starts clean.
    private fun progressOf(row: ContentWrite): Progress = progress.value.firstOrNull { it.row === row } ?: Progress(row)

    // The callers that joined the row read the answer here once the row is gone.
    private fun keepRefusal(row: ContentWrite, refusal: ClientError) = advance(row) { Progress(row, it.posted, it.strikes, refusal) }

    private fun advance(row: ContentWrite, change: (Progress) -> Progress) {
        progress.update { held ->
            val queuedRows = outbox.state.value.writes
            val others = held.filter { other -> other.row !== row && (calledNow(other.row) || queuedRows.any { it === other.row }) }
            others + change(held.firstOrNull { it.row === row } ?: Progress(row))
        }
    }

    private suspend fun refuse(row: ContentWrite, refusal: ClientError) {
        if (sectionOf(row) != null) return dropRefusedSection(row, refusal)
        if (!madeByPerson(row)) return remove(row)
        outbox.edit { box -> box.copy(writes = box.writes.map { if (it === row) it.copy(refused = refusalOf(refusal)) else it }) }
        dropAttempts(listOf(row))
    }

    private fun fateOfRow(row: ContentWrite, e: Exception): WriteFate {
        val fate = if (awaitsSpace(row, e)) WriteFate.Retry else fateOf(e)
        if (e !is MlsException || fate != WriteFate.Retry) return fate
        advance(row) { Progress(row, it.posted, it.strikes + 1) }
        return if (progressOf(row).strikes >= MLS_STRIKES) WriteFate.Wedged else fate
    }

    private suspend fun classify(row: ContentWrite, e: Exception): SendOutcome {
        queuedAtRead.replace(row.group, emptyList())
        return outcomeOf(row, e)
    }

    private suspend fun outcomeOf(row: ContentWrite, e: Exception): SendOutcome = when (fateOfRow(row, e)) {
        WriteFate.Final -> {
            env.log.error("content_write_refused", "group" to row.group.hex(), cause = e)
            refuse(row, e as ClientError)
            SendOutcome.Done
        }
        WriteFate.Wedged -> {
            env.log.wedged(row.group, e)
            SendOutcome.Retry(WEDGED_WAIT, reconnectCuts = false)
        }
        WriteFate.Retry -> when (e) {
            is ClientError if hold(row, e) -> SendOutcome.Done
            is ClientError.Limit -> SendOutcome.Retry(e.retryAfter ?: RETRY_FIRST, reconnectCuts = false)
            is ClientError.Failed if e.reason == REASON_CONFLICT || e.reason in REREAD_REASONS -> SendOutcome.Retry(atMost = LOST_RACE_CAP)
            is ClientError -> SendOutcome.Retry()
            else -> SendOutcome.Retry(LOCAL_FAILURE_WAIT)
        }
    }
}
