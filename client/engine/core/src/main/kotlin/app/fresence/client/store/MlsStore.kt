package app.fresence.client.store

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.fresence.client.runtime.Logger
import app.fresence.mls.Changes
import app.fresence.mls.Record
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.File
import java.io.IOException
import java.security.SecureRandom
import java.util.concurrent.locks.ReentrantLock
import javax.crypto.AEADBadTagException
import javax.crypto.spec.SecretKeySpec
import kotlin.concurrent.withLock

// A row put (value) or removed (null) in the same write as the crypto changes it belongs to.
class RowWrite(val kind: String, val id: ByteString, val value: ByteString?)

class MlsStoreUnreadable(cause: Exception) : IllegalStateException("mls.db cannot be read: ${cause.message}", cause)

// mls.db: every record of the MLS library for this device and the rows of the rooms code (cursors, invites, open joins).
// Each value is sealed on its own with the data key of the file, bound to its table and key so a moved value does not
// open. The data key lies in the file sealed with the state key, which may be slow (Android Keystore).
// apply() commits one transaction; the crypto facade hands network bytes out only after it returned.
// afterWrite runs after each statement of apply() and after its COMMIT; a test throws from it to end the process there.
class MlsStore(
    private val file: File,
    private val stateCipher: AesGcmCipher,
    private val log: Logger,
    private val afterWrite: () -> Unit = {},
    private val busyTimeoutMs: Int = BUSY_TIMEOUT_MS,
    private val driver: SQLiteDriver = BundledSQLiteDriver(),
) : AutoCloseable {
    private val closed = MutableStateFlow(false)
    private val listeners = MutableStateFlow(emptyList<(List<RowWrite>) -> Unit>())

    // SQLite's busy handler polls and keeps no queue, so under slow commits a thread starves past busy_timeout.
    private val turns = ReentrantLock(true)

    private class DataKey(val wrapped: ByteString, val cipher: AesGcmCipher)

    // The last data key unwrapped; it counts only while the file still holds the same wrapped bytes.
    @Volatile
    private var held: DataKey? = null

    init {
        if (file.exists()) {
            (listOf("") + SIDECARS).forEach { restrictToOwner(File(file.path + it), log) }
            try {
                catchCorruption(::setAsideCorrupt) { openStored() }
            } catch (e: AEADBadTagException) {
                setAsideCorrupt(e)
            } catch (e: IllegalArgumentException) {
                setAsideCorrupt(e)
            } catch (e: IOException) {
                setAsideCorrupt(e)
            }
        }
    }

    private fun openStored() {
        val version = driver.open(file.path).use { it.readableSchema(file, log, busyTimeoutMs) }
        if (version == STATE_KEY_SEALED_SCHEMA) setAsideOutdated() else connection().use { it.scan { _, _, _ -> } }
    }

    private fun setAsideOutdated() {
        log.warn("store_mls_outdated", "file" to file.name)
        moveAside()
    }

    private fun setAsideCorrupt(e: Exception) {
        log.error("store_mls_corrupt", "file" to file.name, cause = e)
        moveAside()
    }

    private fun moveAside() {
        setAside(file, log)
        File(file.path + JOURNAL).delete()
    }

    private fun SQLiteConnection.storedDataCipher(): AesGcmCipher? {
        val wrapped = prepare("SELECT v FROM data_key").use { if (it.step()) it.getBlob(0).toByteString() else null } ?: return null
        held?.let { if (it.wrapped == wrapped) return it.cipher }
        return unwrap(wrapped).also { held = DataKey(wrapped, it) }
    }

    private fun SQLiteConnection.createDataCipher(): AesGcmCipher {
        val fresh = stateCipher.seal(ByteArray(DATA_KEY_BYTES).also(SecureRandom()::nextBytes))
        run("INSERT INTO data_key (id, v) VALUES (0, ?)") { bindBlob(1, fresh) }
        return checkNotNull(storedDataCipher())
    }

    // An IOException here is the state key failing for now, never a damaged file.
    private fun unwrap(wrapped: ByteString): AesGcmCipher {
        val bytes = try {
            stateCipher.open(wrapped.toByteArray())
        } catch (e: IOException) {
            throw IllegalStateException("the state key cannot be used", e)
        }
        if (bytes.size != DATA_KEY_BYTES) throw IOException("a data key of ${bytes.size} bytes")
        val key = SecretKeySpec(bytes, "AES")
        return AesGcmCipher { key }
    }

    fun records(): List<Record> = read(emptyList()) { db ->
        buildList { db.scan { table, id, value -> if (table == RECORDS) add(Record(id.toByteArray(), value.toByteArray())) } }
    }

    fun rows(kind: String, prefix: ByteString = ByteString.EMPTY, wanted: (ByteString) -> Boolean = { true }): Map<ByteString, ByteString> = read(
        emptyMap(),
    ) { db ->
        val upper = prefix.successor()
        val sql = "SELECT id, v FROM rows WHERE kind = ?" + (if (prefix.size > 0) " AND id >= ?" else "") + (if (upper != null) " AND id < ?" else "")
        val data by lazy { db.storedDataCipher() }
        db.prepare(sql).use {
            var slot = 1
            it.bindText(slot++, kind)
            if (prefix.size > 0) it.bindBlob(slot++, prefix.toByteArray())
            if (upper != null) it.bindBlob(slot, upper.toByteArray())
            buildMap {
                while (it.step()) {
                    val id = it.getBlob(0).toByteString()
                    if (wanted(id)) put(id, open(data, kind, id, it.getBlob(1)))
                }
            }
        }
    }

    fun row(kind: String, id: ByteString): ByteString? = read(null) { db ->
        val data by lazy { db.storedDataCipher() }
        db.prepare("SELECT v FROM rows WHERE kind = ? AND id = ?").use {
            it.bindText(1, kind)
            it.bindBlob(2, id.toByteArray())
            if (it.step()) open(data, kind, id, it.getBlob(0)) else null
        }
    }

    fun putRow(kind: String, id: ByteString, value: ByteString) = writeRows(listOf(RowWrite(kind, id, value)))

    fun removeRow(kind: String, id: ByteString) = writeRows(listOf(RowWrite(kind, id, null)))

    fun removeRow(kind: String, id: ByteString, holding: ByteString) = turns.withLock {
        if (row(kind, id) == holding) removeRow(kind, id)
    }

    fun writeRows(rows: List<RowWrite>) = apply(Changes(emptyList(), emptyList()), rows)

    fun removeRows(kind: String, ids: List<ByteString>) = writeRows(ids.map { RowWrite(kind, it, null) })

    // The listener gets the rows of every apply before it returns, also of one that failed. It runs inside the turn and
    // must not call this store.
    fun onWrite(listener: (List<RowWrite>) -> Unit) = listeners.update { it + listener }

    fun apply(changes: Changes, rows: List<RowWrite> = emptyList()) {
        if (changes.put.isEmpty() && changes.deleted.isEmpty() && rows.isEmpty()) return
        inTurn { db ->
            db.execSQL("BEGIN IMMEDIATE")
            var committed = false
            try {
                val data = db.storedDataCipher() ?: db.createDataCipher()
                for (key in changes.deleted) db.run("DELETE FROM records WHERE k = ?") { bindBlob(1, key) }
                for (record in changes.put) {
                    val sealed = seal(data, RECORDS, record.key.toByteString(), record.value.toByteString())
                    db.run("INSERT OR REPLACE INTO records (k, v) VALUES (?, ?)") {
                        bindBlob(1, record.key)
                        bindBlob(2, sealed)
                    }
                }
                for (row in rows) db.writeRow(row, row.value?.let { seal(data, row.kind, row.id, it) })
                db.execSQL("COMMIT")
                committed = true
            } finally {
                listeners.value.forEach { it(rows) }
                if (!committed) db.execSQL("ROLLBACK")
            }
            afterWrite()
        }
    }

    private fun SQLiteConnection.writeRow(row: RowWrite, sealed: ByteArray?) {
        if (sealed == null) {
            run("DELETE FROM rows WHERE kind = ? AND id = ?") {
                bindText(1, row.kind)
                bindBlob(2, row.id.toByteArray())
            }
        } else {
            run("INSERT OR REPLACE INTO rows (kind, id, v) VALUES (?, ?, ?)") {
                bindText(1, row.kind)
                bindBlob(2, row.id.toByteArray())
                bindBlob(3, sealed)
            }
        }
    }

    override fun close() = turns.withLock { closed.value = true }

    private fun <T> read(whenMissing: T, block: (SQLiteConnection) -> T): T = try {
        if (file.exists()) inTurn(block) else whenMissing
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw MlsStoreUnreadable(e)
    }

    private fun <T> inTurn(block: (SQLiteConnection) -> T): T = turns.withLock { connection().use(block) }

    private fun connection(): SQLiteConnection {
        check(!closed.value) { "MlsStore is closed" }
        return connect()
    }

    private fun SQLiteConnection.run(sql: String, bind: SQLiteStatement.() -> Unit) = prepare(sql).use {
        it.bind()
        it.step()
        afterWrite()
    }

    private fun connect(): SQLiteConnection {
        createOwnerFile(file)
        val db = driver.open(file.path)
        var ready = false
        try {
            val version = db.readableSchema(file, log, busyTimeoutMs)
            db.execSQL("CREATE TABLE IF NOT EXISTS records (k BLOB PRIMARY KEY, v BLOB NOT NULL) WITHOUT ROWID")
            db.execSQL("CREATE TABLE IF NOT EXISTS rows (kind TEXT NOT NULL, id BLOB NOT NULL, v BLOB NOT NULL, PRIMARY KEY (kind, id)) WITHOUT ROWID")
            db.execSQL("CREATE TABLE IF NOT EXISTS data_key (id INTEGER PRIMARY KEY, v BLOB NOT NULL)")
            if (version < SCHEMA) db.execSQL("PRAGMA user_version = $SCHEMA")
            ready = true
        } finally {
            if (!ready) db.close()
        }
        return db
    }

    // Calls visit(table, id, value) for every opened value; table is RECORDS or the row kind.
    private fun SQLiteConnection.scan(visit: (String, ByteString, ByteString) -> Unit) {
        storedDataCipher()
        val data by lazy { storedDataCipher() }
        prepare("SELECT k, v FROM records").use {
            while (it.step()) {
                val id = it.getBlob(0).toByteString()
                visit(RECORDS, id, open(data, RECORDS, id, it.getBlob(1)))
            }
        }
        prepare("SELECT kind, id, v FROM rows").use {
            while (it.step()) {
                val kind = it.getText(0)
                val id = it.getBlob(1).toByteString()
                visit(kind, id, open(data, kind, id, it.getBlob(2)))
            }
        }
    }

    private fun seal(data: AesGcmCipher, table: String, id: ByteString, value: ByteString): ByteArray {
        val binding = context(table, id)
        return data.seal(Buffer().writeInt(binding.size).write(binding).write(value).readByteArray())
    }

    private fun open(data: AesGcmCipher?, table: String, id: ByteString, sealed: ByteArray): ByteString {
        if (data == null) throw IOException("a value of $table without a data key")
        val plain = Buffer().write(data.open(sealed))
        val binding = plain.readByteString(plain.readInt().toLong())
        if (binding != context(table, id)) throw IOException("value of $table sealed for another row")
        return plain.readByteString()
    }

    // The smallest value above every value that starts with this one; null when none is above (empty or all 0xFF).
    private fun ByteString.successor(): ByteString? {
        val bytes = toByteArray()
        val last = bytes.indexOfLast { it != 0xFF.toByte() }
        if (last < 0) return null
        bytes[last]++
        return bytes.copyOf(last + 1).toByteString()
    }

    private fun context(table: String, id: ByteString): ByteString = Buffer().writeUtf8(table).writeByte(0).write(id).readByteString()

    companion object {
        private const val RECORDS = "\u0000records"

        // Raise when a record, a row, a stored broken name or another file beside mls.db changes so that the previous
        // build would misread it: this number alone guards the whole data directory against an older build.
        private const val SCHEMA = 2

        private const val STATE_KEY_SEALED_SCHEMA = 1L
        private const val DATA_KEY_BYTES = 32

        private const val BUSY_TIMEOUT_MS = 10_000

        // Reads the schema and writes nothing; a file that is no database is left for the open to set aside.
        internal fun requireReadable(file: File, log: Logger, driver: SQLiteDriver = BundledSQLiteDriver()) {
            if (!file.exists()) return
            catchCorruption({}) { driver.open(file.path).use { it.readableSchema(file, log, BUSY_TIMEOUT_MS) } }
        }

        private fun SQLiteConnection.readableSchema(file: File, log: Logger, busyTimeoutMs: Int): Long {
            execSQL("PRAGMA busy_timeout = $busyTimeoutMs")
            val version = prepare("PRAGMA user_version").use {
                it.step()
                it.getLong(0)
            }
            if (version > SCHEMA) {
                log.warn("store_mls_newer", "file" to file.name)
                throw NewerDataException("${file.name} has schema $version, this build reads up to $SCHEMA")
            }
            return version
        }
    }
}

private val SIDECARS = listOf(JOURNAL, "-wal", "-shm")

private const val SQLITE_CORRUPT = 11
private const val SQLITE_NOTADB = 26
private val errorCode = Regex("""^Error code: (\d+)""")

// The Android artifact of androidx.sqlite throws android.database.SQLException and has no androidx.sqlite.SQLiteException,
// so a catch of that name compiles here and matches nothing there. RuntimeException is what both exceptions share.
private inline fun catchCorruption(onCorrupt: (RuntimeException) -> Unit, block: () -> Unit) {
    try {
        block()
    } catch (e: RuntimeException) {
        if (!e.isCorruption) throw e
        onCorrupt(e)
    }
}

// The driver gives the result code only inside the message; an extended code keeps the primary one in its low byte.
private val RuntimeException.isCorruption: Boolean
    get() {
        val code = errorCode.find(message.orEmpty())?.groupValues?.get(1)?.toInt() ?: return false
        return code and 0xFF == SQLITE_CORRUPT || code and 0xFF == SQLITE_NOTADB
    }

// The data was written by a newer release: this build must change none of it.
class NewerDataException(message: String) : Exception(message)
