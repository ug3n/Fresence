package app.fresence.client.store

import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.fresence.client.RecordingLogger
import app.fresence.client.tempDir
import app.fresence.mls.Changes
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import java.io.IOException
import java.security.KeyStoreException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class MlsStoreDataKeyTest : MlsStoreFixture() {
    @Test
    fun readingAStoreUsesTheStateKeyOnceHoweverManyValuesItHolds() {
        val file = File(tempDir(), "mls.db")
        store(file).apply(
            Changes(put = (1..20).map { record("k$it", "$it") }, deleted = emptyList()),
            (1..20).map { RowWrite("cursor", "r$it".encodeUtf8(), "$it".encodeUtf8()) },
        )
        val uses = AtomicInteger()
        val counting = AesGcmCipher("fresence/mls/v1".encodeToByteArray()) {
            uses.incrementAndGet()
            key
        }

        val reopened = store(file, counting)

        assertEquals(20, reopened.records().size)
        assertEquals(20, reopened.rows("cursor").size)
        assertEquals("1".encodeUtf8(), reopened.row("cursor", "r1".encodeUtf8()))
        assertEquals(1, uses.get())
    }

    @Test
    fun whatAStoreWritesAfterSettingADamagedFileAsideOpensAtTheNextStart() {
        val file = File(tempDir(), "mls.db")
        store(file).putRow("cursor", "a".encodeUtf8(), "1".encodeUtf8())
        BundledSQLiteDriver().open(file.path).use { it.execSQL("UPDATE rows SET v = zeroblob(40)") }

        store(file).putRow("cursor", "b".encodeUtf8(), "2".encodeUtf8())

        assertEquals(mapOf("b".encodeUtf8() to "2".encodeUtf8()), store(file).rows("cursor"))
        assertFalse(File(file.path + ".broken-1").exists())
    }

    @Test
    fun aStoreSealedValueByValueWithTheStateKeyIsSetAsideOnPurpose() {
        val file = File(tempDir(), "mls.db")
        BundledSQLiteDriver().open(file.path).use { db ->
            db.execSQL("CREATE TABLE records (k BLOB PRIMARY KEY, v BLOB NOT NULL) WITHOUT ROWID")
            db.execSQL("CREATE TABLE rows (kind TEXT NOT NULL, id BLOB NOT NULL, v BLOB NOT NULL, PRIMARY KEY (kind, id)) WITHOUT ROWID")
            db.prepare("INSERT INTO rows (kind, id, v) VALUES ('cursor', x'72', ?)").use {
                val bound = "cursor\u0000r".encodeUtf8()
                it.bindBlob(1, cipher().seal(Buffer().writeInt(bound.size).write(bound).writeUtf8("1").readByteArray()))
                it.step()
            }
            db.execSQL("PRAGMA user_version = 1")
        }
        val before = file.readBytes()
        val log = RecordingLogger()

        val store = store(file, log = log)

        assertTrue(store.rows("cursor").isEmpty())
        assertContentEquals(before, File(file.path + ".broken").readBytes())
        assertEquals(listOf("warn:store_mls_outdated"), log.events.map { it.substringBefore(' ') })
        store.putRow("cursor", "r".encodeUtf8(), "2".encodeUtf8())
        assertEquals("2".encodeUtf8(), store(file).row("cursor", "r".encodeUtf8()))
    }

    @Test
    fun aStateKeyUnavailableForNowChangesNothingAndTheSameDataOpensLater() {
        for (failure in listOf(KeyStoreException("keystore locked"), IOException("keystore unreachable"))) {
            val file = File(tempDir(), "mls.db")
            val down = AtomicBoolean()
            val flaky = AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { if (down.get()) throw failure else key }
            store(file, flaky).putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())
            val before = file.readBytes()
            down.set(true)

            assertFailsWith<Exception> { store(file, flaky) }

            assertContentEquals(before, file.readBytes(), failure.message)
            assertFalse(File(file.path + ".broken").exists(), failure.message)
            down.set(false)
            assertEquals("1".encodeUtf8(), store(file, flaky).row("cursor", "r".encodeUtf8()))
        }
    }

    @Test
    fun aStateKeyUnavailableAtTheFirstWriteLeavesTheNextOneToMakeTheDataKey() {
        val file = File(tempDir(), "mls.db")
        val down = AtomicBoolean(true)
        val store = store(file, AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { if (down.get()) throw KeyStoreException("keystore locked") else key })

        assertFailsWith<KeyStoreException> { store.putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8()) }

        down.set(false)
        store.putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())
        assertEquals("1".encodeUtf8(), store(file).row("cursor", "r".encodeUtf8()))
    }

    @Test
    fun twoStoresOverOneNewFileSealWithTheSameDataKey() {
        val file = File(tempDir(), "mls.db")
        val first = store(file)
        val second = store(file)

        first.putRow("cursor", "a".encodeUtf8(), "1".encodeUtf8())
        second.putRow("cursor", "b".encodeUtf8(), "2".encodeUtf8())

        assertEquals(mapOf("a".encodeUtf8() to "1".encodeUtf8(), "b".encodeUtf8() to "2".encodeUtf8()), store(file).rows("cursor"))
        assertFalse(File(file.path + ".broken").exists())
    }
}
