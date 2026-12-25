package app.fresence.client.store

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteDriver
import androidx.sqlite.SQLiteException
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.fresence.client.RecordingLogger
import app.fresence.client.aesKey
import app.fresence.client.tempDir
import app.fresence.client.testEnv
import app.fresence.mls.Changes
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.security.KeyStoreException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Stands for the Android driver: its android.database.SQLException is not the exception class of this classpath.
private fun androidDriverFailing(message: String) = object : SQLiteDriver {
    override fun open(fileName: String): SQLiteConnection = throw RuntimeException(message)
}

class MlsStoreTest : MlsStoreFixture() {
    @Test
    fun aDamagedStoreDoesNotFailEveryStartWithTheAndroidDriver() {
        val file = File(tempDir(), "mls.db")
        file.writeBytes(ByteArray(64))
        val driver = androidDriverFailing("Error code: 26, message: file is not a database")

        MlsStore.requireReadable(file, RecordingLogger(), driver)
        MlsStore(file, cipher(), RecordingLogger(), driver = driver)

        assertTrue(File(file.path + ".broken").exists())
    }

    @Test
    fun aLockedStoreIsNotSetAsideWithTheAndroidDriver() {
        val file = File(tempDir(), "mls.db")
        file.writeBytes(ByteArray(64))
        val driver = androidDriverFailing("Error code: 5, message: database is locked")

        assertFailsWith<RuntimeException> { MlsStore.requireReadable(file, RecordingLogger(), driver) }
        assertFailsWith<RuntimeException> { MlsStore(file, cipher(), RecordingLogger(), driver = driver) }

        assertFalse(File(file.path + ".broken").exists())
    }

    @Test
    fun reopeningReturnsTheSameRecordsAndRows() {
        val file = File(tempDir(), "mls.db")
        store(file).apply {
            apply(
                Changes(put = listOf(record("a", "one"), record("b", "two")), deleted = emptyList()),
                listOf(RowWrite("cursor", "r1".encodeUtf8(), "7".encodeUtf8())),
            )
            putRow("invite", "i1".encodeUtf8(), "x".encodeUtf8())
            apply(Changes(put = emptyList(), deleted = listOf("a".encodeToByteArray())))
        }

        val reopened = store(file)

        assertEquals(listOf("b=two"), reopened.records().map { "${String(it.key)}=${String(it.value)}" })
        assertEquals(mapOf("r1".encodeUtf8() to "7".encodeUtf8()), reopened.rows("cursor"))
        assertEquals("x".encodeUtf8(), reopened.row("invite", "i1".encodeUtf8()))
        assertNull(reopened.row("invite", "none".encodeUtf8()))
    }

    @Test
    fun removedRowsStayRemoved() {
        val file = File(tempDir(), "mls.db")
        val first = store(file)
        first.writeRows(listOf(RowWrite("cursor", "a".encodeUtf8(), "1".encodeUtf8()), RowWrite("cursor", "b".encodeUtf8(), "2".encodeUtf8())))
        first.removeRow("cursor", "a".encodeUtf8())
        first.removeRows("cursor", listOf("b".encodeUtf8()))

        assertTrue(store(file).rows("cursor").isEmpty())
    }

    @Test
    fun readingRowsOfOnePrefixOpensOnlyThoseValues() {
        val file = File(tempDir(), "mls.db")
        val store = store(file)
        store.writeRows(
            listOf(
                RowWrite("content", "g1/x".encodeUtf8(), "1".encodeUtf8()),
                RowWrite("content", "g1/y".encodeUtf8(), "2".encodeUtf8()),
                RowWrite("content", "g2/x".encodeUtf8(), "3".encodeUtf8()),
                RowWrite("cursor", "g1/x".encodeUtf8(), "4".encodeUtf8()),
            ),
        )
        BundledSQLiteDriver().open(file.path).use {
            it.execSQL("UPDATE rows SET v = zeroblob(40) WHERE kind = 'cursor' OR id = CAST('g2/x' AS BLOB)")
        }

        val read = store.rows("content", "g1/".encodeUtf8())

        assertEquals(setOf("g1/x".encodeUtf8(), "g1/y".encodeUtf8()), read.keys)
    }

    @Test
    fun valuesAreNotPlaintextInTheDatabaseFile() {
        val file = File(tempDir(), "mls.db")
        store(file).apply(
            Changes(put = listOf(record("secret-key-material", "TOPSECRETVALUE")), deleted = emptyList()),
            listOf(RowWrite("cursor", "r".encodeUtf8(), "ROWSECRETVALUE".encodeUtf8())),
        )

        val raw = String(file.readBytes(), Charsets.ISO_8859_1)

        assertFalse(raw.contains("TOPSECRETVALUE"))
        assertFalse(raw.contains("ROWSECRETVALUE"))
    }

    @Test
    fun aWriteThatFailsMidwayLeavesNoPartialRows() {
        val file = File(tempDir(), "mls.db")
        val writes = AtomicInteger(Int.MIN_VALUE)
        val store = MlsStore(file, cipher(), RecordingLogger(), afterWrite = { if (writes.incrementAndGet() == 3) error("disk full") })
        store.putRow("cursor", "kept".encodeUtf8(), "1".encodeUtf8())
        writes.set(0)

        assertFailsWith<IllegalStateException> {
            store.apply(
                Changes(put = listOf(record("a", "1"), record("b", "2")), deleted = emptyList()),
                listOf(RowWrite("cursor", "kept".encodeUtf8(), "9".encodeUtf8())),
            )
        }

        assertTrue(store.records().isEmpty())
        assertEquals(mapOf("kept".encodeUtf8() to "1".encodeUtf8()), store(file).rows("cursor"))
    }

    @Test
    fun aCorruptFileIsSetAsideAndTheStoreStartsEmpty() {
        val file = File(tempDir(), "mls.db")
        file.writeBytes(ByteArray(4096) { 0x5A })
        val log = RecordingLogger()

        val store = store(file, log = log)

        assertTrue(store.records().isEmpty())
        assertTrue(File(file.path + ".broken").exists())
        store.putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())
        assertEquals("1".encodeUtf8(), store(file).row("cursor", "r".encodeUtf8()))
        assertTrue(log.events.any { it.startsWith("error:") })
    }

    @Test
    fun aDatabaseSealedUnderAnotherKeyIsSetAside() {
        val file = File(tempDir(), "mls.db")
        store(file).putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())

        val reopened = store(file, cipher(aesKey()))

        assertTrue(reopened.rows("cursor").isEmpty())
        assertTrue(File(file.path + ".broken").exists())
    }

    @Test
    fun aDatabaseWithDamagedPagesIsSetAside() {
        val file = File(tempDir(), "mls.db")
        store(file).putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())
        val bytes = file.readBytes()
        bytes.fill(0x5A, fromIndex = 4096)
        file.writeBytes(bytes)

        val store = store(file)

        assertTrue(store.rows("cursor").isEmpty())
        assertContentEquals(bytes, File(file.path + ".broken").readBytes())
    }

    @Test
    fun aDatabaseLockedPastTheBusyTimeoutIsNotTakenForABrokenOne() {
        val file = File(tempDir(), "mls.db")
        store(file).putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())
        val before = file.readBytes()

        BundledSQLiteDriver().open(file.path).use { other ->
            other.execSQL("BEGIN EXCLUSIVE")
            assertFailsWith<SQLiteException> { MlsStore(file, cipher(), RecordingLogger(), busyTimeoutMs = 50) }
        }

        assertContentEquals(before, file.readBytes())
        assertFalse(File(file.path + ".broken").exists())
        assertEquals("1".encodeUtf8(), store(file).row("cursor", "r".encodeUtf8()))
    }

    @Test
    fun aKeyThatFailsToDecryptForNowIsNotTakenForABrokenDatabase() {
        val file = File(tempDir(), "mls.db")
        store(file).putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())
        val before = file.readBytes()
        val unavailable = AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { throw KeyStoreException("keystore unavailable") }

        assertFailsWith<KeyStoreException> { store(file, unavailable) }

        assertContentEquals(before, file.readBytes())
        assertFalse(File(file.path + ".broken").exists())
    }

    @Test
    fun `other users of the computer cannot read a new message store`() = runTest {
        val dir = File(tempDir(), "state").apply { mkdirs() }
        assumeTrue(Files.getFileStore(dir.parentFile.toPath()).supportsFileAttributeView("posix"))

        Stores.open(testEnv(), dir) { key }.mls.putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())

        assertEquals("rwx------", permissions(dir))
        assertEquals("rw-------", permissions(File(dir, "mls.db")))
    }

    @Test
    fun `other users of the computer cannot read a message store made open to them`() = runTest {
        val dir = File(tempDir(), "state").apply { mkdirs() }
        assumeTrue(Files.getFileStore(dir.parentFile.toPath()).supportsFileAttributeView("posix"))
        Stores.open(testEnv(), dir) { key }.mls.putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())
        val files = listOf("", "-journal", "-wal", "-shm").map { File(dir, "mls.db$it") }
        files.drop(1).forEach { it.createNewFile() }
        files.forEach { Files.setPosixFilePermissions(it.toPath(), PosixFilePermissions.fromString("rw-r--r--")) }
        Files.setPosixFilePermissions(dir.toPath(), PosixFilePermissions.fromString("rwxr-xr-x"))

        Stores.open(testEnv(), dir) { key }

        assertEquals("rwx------", permissions(dir))
        files.filter { it.exists() }.forEach { assertEquals("rw-------", permissions(it), it.name) }
    }

    private fun permissions(file: File) = PosixFilePermissions.toString(Files.getPosixFilePermissions(file.toPath()))

    @Test
    fun aStoreOfANewerReleaseIsRefusedAndLeftAsItWas() {
        val file = File(tempDir(), "mls.db")
        store(file).putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())
        BundledSQLiteDriver().open(file.path).use { it.execSQL("PRAGMA user_version = 99") }
        val before = file.readBytes()

        assertFailsWith<NewerDataException> { store(file) }

        assertContentEquals(before, file.readBytes())
        assertFalse(File(file.path + ".broken").exists())
    }

    @Test
    fun aClosedStoreFailsClearlyInsteadOfReopeningTheFile() {
        val file = File(tempDir(), "mls.db")
        val store = store(file)
        store.putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())
        store.close()

        val error = assertFailsWith<IllegalStateException> { store.rows("cursor") }
        assertTrue(error.message.orEmpty().contains("closed"))
        assertFailsWith<IllegalStateException> { store.putRow("cursor", "r".encodeUtf8(), "2".encodeUtf8()) }
        assertEquals("1".encodeUtf8(), store(file).row("cursor", "r".encodeUtf8()))
    }

    @Test
    fun closingDoesNotReturnWhileAWriteStillUsesTheFileToBeErased() {
        val hold = AtomicBoolean()
        val held = CountDownLatch(1)
        val closeReturned = CountDownLatch(1)
        val closedUnderTheWrite = AtomicBoolean()
        val store = MlsStore(
            File(tempDir(), "mls.db"),
            cipher(),
            RecordingLogger(),
            afterWrite = {
                if (hold.getAndSet(false)) {
                    held.countDown()
                    closedUnderTheWrite.set(closeReturned.await(500, TimeUnit.MILLISECONDS))
                }
            },
        )
        hold.set(true)
        val writer = thread { store.putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8()) }
        assertTrue(held.await(10, TimeUnit.SECONDS))

        store.close()
        closeReturned.countDown()
        writer.join()

        assertFalse(closedUnderTheWrite.get())
        assertFailsWith<IllegalStateException> { store.putRow("cursor", "r".encodeUtf8(), "2".encodeUtf8()) }
    }

    @Test
    fun readersOnOtherThreadsSeeEachWriteWholeAndNoCallFails() {
        val store = store(File(tempDir(), "mls.db"))
        store.writeRows(listOf(RowWrite("cursor", "a".encodeUtf8(), "0".encodeUtf8()), RowWrite("cursor", "b".encodeUtf8(), "0".encodeUtf8())))
        val failures = java.util.Collections.synchronizedList(mutableListOf<Throwable>())
        val torn = java.util.Collections.synchronizedList(mutableListOf<String>())
        fun guarded(block: () -> Unit) = Thread {
            try {
                block()
            } catch (e: Throwable) {
                failures += e
            }
        }
        val writers = (1..3).map { w ->
            guarded {
                repeat(100) { n ->
                    val v = "$w-$n".encodeUtf8()
                    store.apply(
                        Changes(listOf(record("k$w", "$n")), emptyList()),
                        listOf(RowWrite("cursor", "a".encodeUtf8(), v), RowWrite("cursor", "b".encodeUtf8(), v)),
                    )
                }
            }
        }
        val readers = (1..3).map {
            guarded {
                repeat(200) {
                    val rows = store.rows("cursor")
                    if (rows["a".encodeUtf8()] != rows["b".encodeUtf8()]) torn += rows.toString()
                    store.row("cursor", "a".encodeUtf8())
                }
            }
        }

        (writers + readers).onEach { it.start() }.forEach { it.join() }

        assertEquals(emptyList(), failures.map { it.toString() })
        assertEquals(emptyList(), torn)
        assertEquals(store.row("cursor", "a".encodeUtf8()), store.row("cursor", "b".encodeUtf8()))
    }

    @Test
    fun aCallWaitsForAWriteOfAnotherThreadHoweverLongItTakes() {
        val hold = AtomicBoolean()
        val held = CountDownLatch(1)
        val otherReturned = CountDownLatch(1)
        val store = MlsStore(
            File(tempDir(), "mls.db"),
            cipher(),
            RecordingLogger(),
            afterWrite = {
                if (hold.getAndSet(false)) {
                    held.countDown()
                    otherReturned.await(500, TimeUnit.MILLISECONDS)
                }
            },
            busyTimeoutMs = 50,
        )
        store.putRow("cursor", "a".encodeUtf8(), "0".encodeUtf8())
        hold.set(true)
        val writer = thread { store.putRow("cursor", "a".encodeUtf8(), "1".encodeUtf8()) }
        assertTrue(held.await(10, TimeUnit.SECONDS))

        try {
            store.putRow("cursor", "b".encodeUtf8(), "2".encodeUtf8())
        } finally {
            otherReturned.countDown()
            writer.join()
        }

        assertEquals(mapOf("a".encodeUtf8() to "1".encodeUtf8(), "b".encodeUtf8() to "2".encodeUtf8()), store.rows("cursor"))
    }

    @Test
    fun aSealedValueMovedToAnotherRowIsRejected() {
        val file = File(tempDir(), "mls.db")
        store(file).writeRows(listOf(RowWrite("cursor", "a".encodeUtf8(), "1".encodeUtf8()), RowWrite("cursor", "b".encodeUtf8(), "2".encodeUtf8())))
        BundledSQLiteDriver().open(file.path).use { db ->
            db.prepare("UPDATE rows SET v = (SELECT v FROM rows WHERE id = x'61') WHERE id = x'62'").use { it.step() }
        }

        val reopened = store(file)

        assertTrue(reopened.rows("cursor").isEmpty())
        assertTrue(File(file.path + ".broken").exists())
    }
}
