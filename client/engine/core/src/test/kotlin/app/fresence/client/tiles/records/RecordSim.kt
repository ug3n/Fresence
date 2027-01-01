package app.fresence.client.tiles.records

import app.fresence.client.RecordingLogger
import app.fresence.client.aesKey
import app.fresence.client.crypto.SecureRandomSource
import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.objectKey
import app.fresence.client.delivery.put
import app.fresence.client.delivery.tileRecordsKey
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.MlsStore
import app.fresence.client.tempDir
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import fresence.content.v1.Content
import fresence.content.v1.TileRecord
import fresence.content.v1.TileRecords
import fresence.local.v1.ContentWrite
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.time.Instant

private val ME = AccountId("ann".encodeUtf8())
private val GROUP = "account".encodeUtf8()

/** The account group as the server keeps it: a rewrite of an object by one device removes the entry of that device before. */
internal class RecordLog(var now: Instant) {
    private class Entry(val seq: Long, val sender: ByteString, val key: String, val content: Content, val at: Instant)

    private val entries = ArrayList<Entry>()
    var head = 0L
        private set
    var lastAdd = 0L
    val sent = ArrayList<Content>()

    fun append(sender: ByteString, content: Content) {
        sent += content
        val key = checkNotNull(objectKey(content))
        entries.removeAll { it.sender == sender && it.key == key }
        entries += Entry(++head, sender, key, content, now)
    }

    fun readInto(store: ContentStore, after: Long) = entries.filter { it.seq > after }
        .forEach { store.put(GROUP, ME, DeviceId(it.sender), it.key, it.seq, it.at, it.content) }
}

/** An own device added to the account group when it is made. It meets the others only in [send], [read] and [repeatOwed]. */
internal class RecordDevice(private val log: RecordLog, name: String) {
    val id = name.encodeUtf8()
    private var store = emptyStore()
    private var cursor = 0L
    private val random = SecureRandomSource()
    private val queue = LinkedHashMap<String, Content>()
    private val removals = LinkedHashMap<String, ContentWrite>()

    init {
        join()
    }

    private fun emptyStore(): ContentStore {
        val key = aesKey()
        val logger = RecordingLogger()
        return ContentStore(MlsStore(File(tempDir(), "mls.db"), AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }, logger), logger)
    }

    private fun join() {
        cursor = log.head
        log.lastAdd = log.head
    }

    fun loseTheGroup() {
        store = emptyStore()
        join()
    }

    private fun shelf(): TileRecordShelf {
        val logged = store.all(GROUP).mapNotNull { it.content.tile_records }
        return TileRecordShelf((logged + queue.values.mapNotNull { it.tile_records }).associateBy(::tileRecordsKey).values.toList(), id, random::newPart)
    }

    fun records(tile: String): List<TileRecord> = shelf().recordsOf(tile)

    fun write(tile: String, month: String, record: TileRecord) {
        val written = Content(tile_records = (shelf().put(tile, month, record) as Shelved.In).written)
        queue[checkNotNull(objectKey(written))] = written
    }

    fun read() {
        log.readInto(store, cursor)
        cursor = log.head
    }

    fun inherit(devices: Set<ByteString>, year: String, removed: (ByteString) -> Boolean = { it !in devices }) {
        val plan = inheritRecords(store.all(GROUP), queue.values.mapNotNull { it.tile_records }, removed, id, year, random::newPart)
        plan.copies.map { Content(tile_records = it) }.forEach { queue[checkNotNull(objectKey(it))] = it }
        plan.removals.forEach { removals[checkNotNull(objectKey(Content.ADAPTER.decode(it.content)))] = it }
    }

    fun objectsOf(devices: Set<ByteString>): List<TileRecords> = store.all(GROUP).mapNotNull { it.content.tile_records }.filter { it.device in devices }

    fun send() {
        read()
        removals.filter { (key, row) -> key !in queue && store.loggedSeq(row.group, row.derived_by, key) <= row.base }
            .forEach { (_, row) -> log.append(id, Content.ADAPTER.decode(row.content)) }
        removals.clear()
        queue.values.forEach { log.append(id, it) }
        queue.clear()
        read()
    }

    fun repeatOwed() {
        read()
        store.all(GROUP).filter { it.seq <= log.lastAdd }.forEach { log.append(id, it.content.copy(repeats_seq = it.valueSeq)) }
        read()
    }
}
