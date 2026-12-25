package app.fresence.client.delivery

import app.fresence.client.RecordingLogger
import app.fresence.client.aesKey
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.MlsStore
import app.fresence.client.tempDir
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import app.fresence.model.tiles.LogHead
import app.fresence.model.tiles.OrderedTouch
import app.fresence.model.tiles.TileReplay
import app.fresence.model.tiles.roundAfter
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileTouches
import fresence.content.v1.TileView
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal const val PET = "pet"
internal val MAYA = AccountId("maya".encodeUtf8())
internal val SASHA = AccountId("sasha".encodeUtf8())
internal val DEN = AccountId("den".encodeUtf8())
private val ROOM = "room".encodeUtf8()
private val START = Instant.fromEpochSeconds(1_800_000_000)

internal fun Map<String, *>.fed(): List<String> = (this["fed"] as List<*>?).orEmpty().map { it as String }

internal fun Map<String, *>.cell(): String? = this["cell"] as String?

// A counter that names what it counted, a "first wins" cell and an act of the owner alone.
internal fun standIn(opened: Set<String> = setOf("feed", "claim")) = TileReplay { state, touches, owner, _ ->
    val keys = touches.fold(state.keys.orEmpty()) { held, touch -> held.after(touch, touch.author == owner, opened) }
    state.copy(keys = keys)
}

private fun Map<String, *>.after(touch: OrderedTouch, byOwner: Boolean, opened: Set<String>): Map<String, *> {
    val act = touch.touch.act
    return when {
        !byOwner && act !in opened -> this
        act == "feed" -> this + ("fed" to fed() + checkNotNull(touch.touch.text))
        act == "claim" -> if ("cell" in this) this else this + ("cell" to checkNotNull(touch.touch.text))
        act == "wipe" -> emptyMap<String, Any>()
        else -> this
    }
}

private class Entry(val author: AccountId, val device: DeviceId, val key: String, val content: Content, val at: Instant)

// The room log as the server keeps it: a rewrite of an object by one device removes the device's entry before.
internal class SimRoom {
    private val entries = LinkedHashMap<Long, Entry>()
    var head = 0L
        private set
    private var headAt = START
    var now = START
        private set

    fun pass(by: Duration = 1.seconds) {
        now += by
    }

    fun append(author: AccountId, device: DeviceId, content: Content): Long {
        val key = checkNotNull(objectKey(content))
        entries.values.removeAll { it.device == device && it.key == key }
        headAt = now
        entries[++head] = Entry(author, device, key, content, now)
        return head
    }

    fun device(author: AccountId, name: String) = SimDevice(this, author, DeviceId(name.encodeUtf8()))

    fun readInto(store: ContentStore, after: Long, upto: Long) {
        for ((seq, entry) in entries) {
            if (seq <= after || seq > upto) continue
            store.put(ROOM, entry.author, entry.device, entry.key, seq, entry.at, entry.content)
        }
    }

    fun headOf(): LogHead = LogHead(head, headAt)
}

internal class SimDevice(private val room: SimRoom, val author: AccountId, val device: DeviceId) {
    private val key = aesKey()
    private val store = ContentStore(
        MlsStore(File(tempDir(), "mls.db"), AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }, RecordingLogger()),
        RecordingLogger(),
    )
    var cursor = 0L
        private set
    private class Row(val content: Content, var seq: Long? = null)

    private val outbox = LinkedHashMap<String, Row>()

    fun read(upto: Long = room.head) {
        room.readInto(store, cursor, upto)
        cursor = maxOf(cursor, upto)
        outbox.values.removeAll { row -> row.seq?.let { it <= cursor } == true }
    }

    fun joinNow() {
        cursor = room.head
    }

    // As the writer does, a sent row stays queued until the log is read past it.
    fun send(readBack: Boolean = true) {
        for (row in outbox.values) if (row.seq == null) row.seq = room.append(author, device, row.content)
        if (readBack) read()
    }

    fun queue(content: Content) {
        val key = checkNotNull(objectKey(content))
        outbox.remove(key)
        outbox[key] = Row(content)
    }

    fun held(unwritten: Content? = null): HeldTile =
        heldTile(store.all(ROOM), outbox.values.map { it.content } + listOfNotNull(unwritten), MAYA, PET, author, device)

    fun touchesKeys(): Set<String> = store.touchesKeys(ROOM) + outbox.values.map { it.content }.filter { it.tile_touches != null }.mapNotNull(::objectKey)

    suspend fun shown(replay: TileReplay = standIn()): Map<String, *> = checkNotNull(held().shown(replay)).keys.orEmpty()

    fun rows(): List<Written> = store.all(ROOM)

    fun touch(act: String, value: String, run: Boolean = true): Boolean {
        val next = held().touched(act, room.now, text = value) ?: return false
        if (run) queue(Content(tile_touches = next))
        return true
    }

    fun publish(rev: Long = 1, state: Map<String, *>? = null) {
        val held = held()
        queue(Content(tile_view = TileView(tile = PET, code = "tile({})", rev = rev)))
        val next = held.snapshot?.copy(rev = rev) ?: TileSnapshot(tile = PET, rev = rev, round = roundAfter(null, room.now), upto = cursor)
        queue(Content(tile_snapshot = state?.let { next.copy(state = it) } ?: next))
    }

    fun reset() {
        val held = checkNotNull(held().snapshot)
        queue(Content(tile_snapshot = held.copy(round = roundAfter(held, room.now), upto = cursor, state = null)))
    }

    fun undo(n: Long) = queue(Content(tile_touches = checkNotNull(held().withdrawnFrom(n))))

    fun folder(replay: TileReplay = standIn()) = TileFolder(
        monotonic = { (room.now - START) },
        readHead = {
            read()
            room.headOf()
        },
        own = { listOf(held()) },
        replay = { replay },
        write = { _, content -> queue(content) },
    )

    suspend fun fold(replay: TileReplay = standIn()) = folder(replay).fold(RoomId(ROOM))

    // Any other write of the room: the age of an owner's touch is counted to the time of the last entry.
    fun stir() {
        queue(Content(card = Card()))
        send()
    }

    fun mine(): TileTouches = held().mine
}

internal fun SimRoom.minute() = pass(1.minutes)
