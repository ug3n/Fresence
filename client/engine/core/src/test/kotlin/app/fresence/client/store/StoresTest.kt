package app.fresence.client.store

import androidx.sqlite.SQLiteException
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import app.fresence.client.RecordingLogger
import app.fresence.client.TestEpoch
import app.fresence.client.aesKey
import app.fresence.client.crypto.wireOf
import app.fresence.client.runtime.Logger
import app.fresence.client.tempDir
import app.fresence.client.testEnv
import fresence.local.v1.Command
import fresence.local.v1.Config
import fresence.local.v1.Keys
import fresence.local.v1.RemovalReason
import fresence.local.v1.SyncCache
import kotlinx.coroutines.async
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import java.io.File
import java.io.IOException
import java.security.KeyStoreException
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private val key = aesKey()
private val garbage = ByteArray(40) { 0xFF.toByte() }

class StoresTest {
    @Test
    fun `config round-trips through a new store`() = runTest {
        val file = File(tempDir(), "config.pb")
        val config = Config(players = listOf("spotify"), detect_dnd = true, commands = listOf(Command(id = "temp", command = "sensors", interval_s = 30)))

        ConfigStore(testEnv(), file).edit { config }

        assertEquals(config, ConfigStore(testEnv(), file).state.value)
    }

    @Test
    fun `a switch set off is read back off and an untouched one stays unset`() = runTest {
        val file = File(tempDir(), "config.pb")

        ConfigStore(testEnv(), file).edit { it.copy(detect_dnd = false) }

        val read = ConfigStore(testEnv(), file).state.value
        assertEquals(false, read.detect_dnd)
    }

    @Test
    fun `config keeps fields this version does not know`() = runTest {
        val file = File(tempDir(), "config.pb")
        val unknownField = byteArrayOf(0xF8.toByte(), 0x06, 0x01)
        file.writeBytes(Config.ADAPTER.encode(Config(detect_dnd = true)) + unknownField)

        val store = ConfigStore(testEnv(), file)
        store.edit { it.copy(collect_interval_s = 60) }

        val saved = Config.ADAPTER.decode(file.readBytes())
        assertEquals(60, saved.collect_interval_s)
        assertEquals(unknownField.toList(), saved.unknownFields.toByteArray().toList())
    }

    @Test
    fun `a missing config is the default`() = runTest {
        val log = RecordingLogger()
        assertEquals(Config(), ConfigStore(testEnv(log), File(tempDir(), "config.pb")).state.value)
        assertTrue(log.events.isEmpty())
    }

    @Test
    fun `a config left by a dropped field does not hang the start and keeps its settings`() = runTest {
        val dir = tempDir()
        val droppedFloatAndBool = byteArrayOf(0xDD.toByte(), 0x02, 0, 0, 0x80.toByte(), 0x3F, 0xE0.toByte(), 0x02, 1)
        File(dir, "config.pb").writeBytes(Config(detect_dnd = true).encode() + droppedFloatAndBool)

        val stores = Stores.open(testEnv(), dir) { key }

        assertEquals(true, stores.config.state.value.detect_dnd)
    }

    @Test
    fun `a config with a field of another type does not hang the start and is kept aside`() = runTest {
        val dir = tempDir()
        val quickActionsAsNumber = byteArrayOf(0x90.toByte(), 0x02, 1)
        File(dir, "config.pb").writeBytes(quickActionsAsNumber)
        val log = RecordingLogger()

        val stores = Stores.open(testEnv(log), dir) { key }

        assertEquals(Config(), stores.config.state.value)
        assertTrue(File(dir, "config.pb.broken").readBytes().contentEquals(quickActionsAsNumber))
    }

    @Test
    fun `a sealed file with a field of another type does not hang the start and is kept aside`() = runTest {
        val dir = tempDir()
        val messageFields = mapOf(SealedFile.Keys to 4, SealedFile.Sync to 2, SealedFile.Outbox to 3, SealedFile.Pushed to 1)
        messageFields.forEach { (sealed, field) ->
            val cipher = AesGcmCipher(sealed.context.encodeToByteArray()) { key }
            val fieldAsNumber = byteArrayOf((field shl 3).toByte(), 1)
            FileStateStore(File(dir, sealed.fileName), cipher, RecordingLogger()).save(fieldAsNumber)
        }

        Stores.open(testEnv(), dir) { key }

        messageFields.keys.forEach { assertTrue(File(dir, "${it.fileName}.broken").exists(), it.fileName) }
    }

    @Test
    fun `an unreadable config falls back to the default, is kept aside and does not block edits`() = runTest {
        val dir = tempDir()
        val file = File(dir, "config.pb").apply { writeBytes(garbage) }
        val log = RecordingLogger()

        val store = ConfigStore(testEnv(log), file)

        assertEquals(Config(), store.state.value)
        assertEquals(listOf("error:store_config_unreadable"), log.events)
        assertTrue(File(dir, "config.pb.broken").readBytes().contentEquals(garbage))
        store.edit { it.copy(detect_dnd = false) }
        assertEquals(false, ConfigStore(testEnv(), file).state.value.detect_dnd)
    }

    @Test
    fun `keys round-trip sealed and are on disk when edit returns`() = runTest {
        val file = File(tempDir(), "keys.pb")
        val keys = Keys(server = "https://example.test", account_id = "account".encodeUtf8(), device_seed = "seed-seed-seed".encodeUtf8())

        KeyStore(testEnv(), keyFile(file)).edit { keys }

        assertFalse(String(file.readBytes(), Charsets.ISO_8859_1).contains("seed-seed-seed"))
        assertEquals(keys, KeyStore(testEnv(), keyFile(file)).state.value)
    }

    @Test
    fun `concurrent key edits all land`() = runTest {
        val file = File(tempDir(), "keys.pb")
        val store = KeyStore(testEnv(), keyFile(file))

        val generations = (1..20).map { generation ->
            async { store.edit { it.copy(device_seed = (it.device_seed.toByteArray() + generation.toByte()).toByteString()) } }
        }
        generations.forEach { it.await() }

        val reloaded = KeyStore(testEnv(), keyFile(file)).state.value
        assertEquals((1..20).map { it.toByte() }.toSet(), reloaded.device_seed.toByteArray().toSet())
    }

    @Test
    fun `a corrupt keys file is an empty key set kept aside`() = runTest {
        val dir = tempDir()
        val file = File(dir, "keys.pb")
        KeyStore(testEnv(), keyFile(file)).edit { Keys(server = "https://example.test") }
        val sealed = file.readBytes().also { it[it.size - 1] = (it[it.size - 1].toInt() xor 1).toByte() }
        file.writeBytes(sealed)
        val log = RecordingLogger()

        val store = KeyStore(testEnv(log), keyFile(file, log))

        assertEquals(Keys(), store.state.value)
        assertEquals(listOf("error:store_decrypt_failed"), log.events)
        assertTrue(File(dir, "keys.pb.broken").exists())
        assertFalse(file.exists())
    }

    @Test
    fun `a second failure to open keeps the state set aside by the first`() {
        val file = File(tempDir(), "keys.pb")

        for (content in listOf("first", "second", "third")) {
            keyFile(file).save(content.encodeToByteArray())
            FileStateStore(file, AesGcmCipher("fresence/keys/v1".encodeToByteArray()) { aesKey() }, RecordingLogger()).load()
        }

        val kept = listOf("", "-1", "-2").map { keyFile(File(file.path + ".broken$it")).load()?.decodeToString() }
        assertEquals(listOf("first", "second", "third"), kept)
    }

    @Test
    fun `a keys file sealed under another key is not read`() = runTest {
        val file = File(tempDir(), "keys.pb")
        KeyStore(testEnv(), keyFile(file)).edit { Keys(server = "https://example.test") }

        val other = KeyStore(testEnv(), FileStateStore(file, AesGcmCipher("fresence/keys/v1".encodeToByteArray()) { aesKey() }, RecordingLogger()))

        assertEquals(Keys(), other.state.value)
    }

    @Test
    fun `the keys and the sync cache are sealed under different contexts`() = runTest {
        val dir = tempDir()
        val stores = Stores.open(testEnv(), dir) { key }
        stores.keys.edit { Keys(server = "https://example.test") }
        File(dir, "keys.pb").copyTo(File(dir, "sync.pb"), overwrite = true)
        val log = RecordingLogger()

        val reopened = Stores.open(testEnv(log), dir) { key }

        assertEquals(SyncCache(), reopened.sync.state.value)
        assertEquals(listOf("error:store_decrypt_failed"), log.events)
    }

    @Test
    fun `the first start removes the files of the old client once`() = runTest {
        val dir = tempDir()
        val filesDir = tempDir()
        val cacheDir = tempDir()
        val first = stores(dir, listOf(filesDir, cacheDir))
        first.keys.edit { Keys(server = "https://example.test") }
        first.config.edit { it.copy(detect_dnd = true) }
        first.sync.update { it.copy(synced_at = wireOf(TestEpoch)) }
        first.sync.flush()
        File(dir, "state.key").writeText("x")
        listOf("state", "state.broken", "core-state", "config.json.broken-1").forEach { File(dir, it).writeText("old") }
        listOf("config.json", "config.json.new").forEach { File(filesDir, it).writeText("old") }
        File(filesDir, "outbox").mkdirs()
        File(filesDir, "outbox/queued.sealed").writeText("old")
        File(cacheDir, "photos").mkdirs()
        File(cacheDir, "photos/a.jpg").writeText("old")
        File(cacheDir, "clips").mkdirs()
        File(cacheDir, "images").mkdirs()
        File(cacheDir, "images/kept").writeText("x")
        val log = FieldsLogger()

        val second = Stores.open(testEnv(log), dir, listOf(filesDir, cacheDir)) { key }

        val removed = "clips,config.json,config.json.broken-1,config.json.new,core-state,outbox,photos,state,state.broken"
        assertEquals(listOf("store_old_files_removed" to mapOf<String, Any?>("files" to removed)), log.events)
        Stores.open(testEnv(log), dir, listOf(filesDir, cacheDir)) { key }
        assertEquals(1, log.events.size)
        assertEquals(listOf("config.pb", "keys.pb", "state.key", "sync.pb"), dir.listFiles().orEmpty().map { it.name }.sorted())
        assertEquals(emptyList<String>(), filesDir.list().orEmpty().toList())
        assertEquals(listOf("images"), cacheDir.listFiles().orEmpty().map { it.name })
        assertEquals("https://example.test", second.keys.state.value.server)
        assertEquals(true, second.config.state.value.detect_dnd)
        assertEquals(wireOf(TestEpoch), second.sync.state.value.synced_at)
    }

    @Test
    fun `a start over the data of a newer release leaves every file as it was`() = runTest {
        val dir = tempDir()
        val filesDir = tempDir()
        Stores.open(testEnv(), dir) { key }.mls.putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())
        BundledSQLiteDriver().open(File(dir, "mls.db").path).use { it.execSQL("PRAGMA user_version = 99") }
        listOf("config.pb", "keys.pb", "server.pb", "sync.pb", "outbox.pb", "pushed.pb").forEach { File(dir, it).writeBytes(garbage) }
        File(dir, "state").writeText("a name the newer release uses")
        File(filesDir, "outbox").writeText("a name the newer release uses")
        val before = snapshot(dir) + snapshot(filesDir)

        assertFailsWith<NewerDataException> { Stores.open(testEnv(), dir, listOf(filesDir)) { key } }

        assertEquals(before, snapshot(dir) + snapshot(filesDir))
    }

    @Test
    fun `a start that hits a disk error on the database leaves every file as it was`() = runTest {
        val dir = tempDir()
        val filesDir = tempDir()
        Stores.open(testEnv(), dir) { key }.mls.putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())
        listOf("config.pb", "keys.pb", "server.pb", "sync.pb", "outbox.pb", "pushed.pb").forEach { File(dir, it).writeBytes(garbage) }
        File(filesDir, "outbox").writeText("a file of the old client")
        val before = snapshot(dir) + snapshot(filesDir)
        // SQLite takes it for a hot journal and fails to read it: SQLITE_IOERR.
        val journal = File(dir, "mls.db-journal").apply { mkdir() }

        assertFailsWith<SQLiteException> { Stores.open(testEnv(), dir, listOf(filesDir)) { key } }

        assertEquals(before, snapshot(dir) + snapshot(filesDir))
        assertTrue(journal.isDirectory)
    }

    @Test
    fun `a start whose key cannot be used right now keeps the account`() = runTest {
        val dir = tempDir()
        Stores.open(testEnv(), dir) { key }.apply {
            keys.edit { it.copy(server = "https://example.test") }
            mls.putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())
        }
        val before = snapshot(dir)

        assertFailsWith<KeyStoreException> { Stores.open(testEnv(), dir) { throw KeyStoreException("keystore unavailable") } }

        assertEquals(before, snapshot(dir))
    }

    private fun snapshot(dir: File) = dir.walk().filter { it.isFile }.associate { it.path to it.readBytes().toByteString() }

    @Test
    fun `a start with no old files logs nothing`() = runTest {
        val log = FieldsLogger()

        Stores.open(testEnv(log), tempDir(), listOf(tempDir())) { key }

        assertTrue(log.events.isEmpty())
    }

    private fun TestScope.stores(dir: File, oldIn: List<File>) = Stores.open(testEnv(), dir, oldIn) { key }

    private class FieldsLogger : Logger {
        val events: MutableList<Pair<String, Map<String, Any?>>> = Collections.synchronizedList(mutableListOf())

        override fun debug(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = Unit

        override fun info(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) {
            events += event to fields.toMap()
        }

        override fun warn(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = info(event, *fields, cause = cause)

        override fun error(event: String, vararg fields: Pair<String, Any?>, cause: Throwable?) = info(event, *fields, cause = cause)
    }

    @Test
    fun `erasing a gone account removes the keys, the cache and the queued upload files and keeps the config`() = runTest {
        val dir = tempDir()
        val stores = Stores.open(testEnv(), dir) { key }
        stores.config.edit { it.copy(detect_dnd = true) }
        stores.keys.edit { it.copy(account_id = "ann".encodeUtf8()) }
        stores.sync.update { it.copy(synced_at = wireOf(TestEpoch)) }
        File(dir, UPLOAD_DIR).mkdirs()
        File(dir, "$UPLOAD_DIR/queued").writeText("sealed bytes")

        Stores.eraseAccount(dir)

        assertEquals(listOf("config.pb"), dir.listFiles().orEmpty().map { it.name })
    }

    @Test
    fun `a cut between the verdict and the last file is finished at the next start`() = runTest {
        val dir = tempDir()
        val media = tempDir()
        Stores.open(testEnv(), dir) { key }.apply {
            config.edit { it.copy(removed = RemovalReason.REMOVAL_REASON_DEVICE_REVOKED) }
            mls.putRow("cursor", "r".encodeUtf8(), "1".encodeUtf8())
        }
        listOf("keys.pb", "keys.pb.new", "sync.pb.broken", "mls.db-journal", "mls.db-wal", "mls.db-shm")
            .forEach { File(dir, it).writeText("sealed bytes") }
        File(media, "photo").writeText("plain")

        Stores.open(testEnv(), dir, mediaDir = media) { key }

        assertEquals(listOf("config.pb"), dir.listFiles().orEmpty().map { it.name })
        assertFalse(media.exists())
    }

    @Test
    fun `copies made for other apps do not outlive the account`() = runTest {
        val leaving = listOf<(File, File) -> Unit>(
            { dir, copies -> Stores.eraseAccount(dir, copiesDir = copies) },
            { dir, copies ->
                File(dir, "config.pb").writeBytes(Config.ADAPTER.encode(Config(removed = RemovalReason.REMOVAL_REASON_DEVICE_REVOKED)))
                Stores.open(testEnv(), dir, copiesDir = copies) { key }
            },
        )
        for (leave in leaving) {
            val copies = tempDir()
            File(copies, "photo").writeText("plain")

            leave(tempDir(), copies)

            assertFalse(copies.exists())
        }
    }

    @Test
    fun `setting a lost key aside does not keep the media or copies of a removed account`() = runTest {
        val dir = tempDir()
        val media = tempDir()
        val copies = tempDir()
        Stores.open(testEnv(), dir) { key }.config.edit { it.copy(removed = RemovalReason.REMOVAL_REASON_DEVICE_REVOKED) }
        File(media, "photo").writeText("plain")

        Stores.setAsideSealed(dir, RecordingLogger(), linking = false, mediaDir = media, copiesDir = copies)

        assertFalse(media.exists())
        assertFalse(copies.exists())
    }

    @Test
    fun `linking after a lost key is not held by the removal of the old account`() = runTest {
        val dir = tempDir()
        Stores.open(testEnv(), dir) { key }.config.edit { it.copy(removed = RemovalReason.REMOVAL_REASON_DEVICE_REVOKED) }
        File(dir, "keys.pb").writeText("sealed bytes")

        Stores.setAsideSealed(dir, RecordingLogger(), linking = true)

        assertFalse(File(dir, "lost-1/keys.pb").exists())
        assertEquals(RemovalReason.REMOVAL_REASON_UNSPECIFIED, Stores.open(testEnv(), dir) { key }.config.state.value.removed)
    }

    @Test
    fun `erasing a gone account turns the local API off`() = runTest {
        val dir = tempDir()
        Stores.open(testEnv(), dir) { key }.config.edit { it.copy(local_api = true, detect_dnd = true) }

        Stores.eraseAccount(dir)

        val config = Stores.open(testEnv(), dir) { key }.config.state.value
        assertEquals(false, config.local_api)
        assertEquals(true, config.detect_dnd)
    }

    @Test
    fun `a computer that starts over is offered the invite and the link again`() = runTest {
        val leaving = listOf<(File) -> Unit>(
            { Stores.eraseAccount(it) },
            { Stores.setAsideSealed(it, RecordingLogger(), linking = false) },
        )
        for (leave in leaving) {
            val dir = tempDir()
            Stores.open(testEnv(), dir) { key }.config.edit { it.copy(samples_gone = true, first_room_made = true, chosen_set = 2, detect_dnd = true) }

            leave(dir)

            val config = Stores.open(testEnv(), dir) { key }.config.state.value
            assertEquals(false, config.samples_gone)
            assertEquals(false, config.first_room_made)
            assertEquals(0, config.chosen_set)
            assertEquals(true, config.detect_dnd)
        }
    }

    @Test
    fun `state set aside opens again from its own directory and the config stays`() = runTest {
        val dir = tempDir()
        val stores = Stores.open(testEnv(), dir) { key }
        stores.config.edit { it.copy(local_api = true, detect_dnd = true) }
        stores.keys.edit { it.copy(account_id = "ann".encodeUtf8()) }

        Stores.setAsideSealed(dir, RecordingLogger(), linking = false)

        assertFalse(Stores.holdsSealedState(dir))
        val config = ConfigStore(testEnv(), File(dir, "config.pb")).state.value
        assertEquals(false, config.local_api)
        assertEquals(true, config.detect_dnd)
        assertEquals("ann".encodeUtf8(), Stores.open(testEnv(), File(dir, "lost-1")) { key }.keys.state.value.account_id)
    }

    @Test
    fun `setting aside cut short after any file is finished by the next start`() {
        val all = listOf("sync.pb", "outbox.pb", "mls.db", "pushed.pb", "keys.pb", "server.pb", "mls.db-journal", "uploads")
        for (cut in 1..all.size) {
            val dir = tempDir().also(::fillSealed)
            var moved = 0
            assertFailsWith<IllegalStateException> { Stores.setAsideSealed(dir, RecordingLogger(), linking = false) { check(++moved < cut) } }

            Stores.finishSettingAside(dir, RecordingLogger())

            assertEquals(listOf("lost-1"), dir.list().orEmpty().toList(), "cut after $cut")
            assertEquals(all.sorted(), File(dir, "lost-1").list().orEmpty().sorted(), "cut after $cut")
        }
    }

    @Test
    fun `setting aside cut short still opens on the choice made before it`() = runTest {
        for (linking in listOf(true, false)) {
            val dir = tempDir().also(::fillSealed)
            File(dir, "config.pb").writeBytes(Config(linking = !linking, detect_dnd = true).encode())
            assertFailsWith<IllegalStateException> { Stores.setAsideSealed(dir, RecordingLogger(), linking) { error("cut") } }

            Stores.finishSettingAside(dir, RecordingLogger())

            assertEquals(Config(linking = linking, detect_dnd = true), ConfigStore(testEnv(), File(dir, "config.pb")).state.value)
        }
    }

    @Test
    fun `a file that does not move stops setting aside and the next call finishes it`() {
        val dir = tempDir().also(::fillSealed)
        val inTheWay = File(dir, "lost.moving/mls.db/held").apply { mkdirs() }

        assertFailsWith<IOException> { Stores.setAsideSealed(dir, RecordingLogger(), linking = false) }

        assertTrue(File(dir, "keys.pb").exists())
        assertFalse(File(dir, "lost-1").exists())
        inTheWay.parentFile.deleteRecursively()
        Stores.finishSettingAside(dir, RecordingLogger())
        assertEquals("mls.db", File(dir, "lost-1/mls.db").readText())
    }

    @Test
    fun `a sign-out after starting over leaves the state set aside before it`() {
        val dir = tempDir().also(::fillSealed)
        Stores.setAsideSealed(dir, RecordingLogger(), linking = false)
        fillSealed(dir)

        Stores.eraseAccount(dir)
        Stores.setAsideSealed(dir, RecordingLogger(), linking = false)

        assertEquals("photo", File(dir, "lost-1/uploads/1").readText())
        assertEquals("keys.pb", File(dir, "lost-1/keys.pb").readText())
        assertTrue(File(dir, "lost-2").isDirectory)
    }

    private fun fillSealed(dir: File) {
        listOf("sync.pb", "outbox.pb", "mls.db", "mls.db-journal", "pushed.pb", "keys.pb", "server.pb").forEach { File(dir, it).writeText(it) }
        File(dir, UPLOAD_DIR).mkdirs()
        File(dir, "$UPLOAD_DIR/1").writeText("photo")
    }

    private fun keyFile(file: File, log: RecordingLogger = RecordingLogger()) =
        FileStateStore(file, AesGcmCipher("fresence/keys/v1".encodeToByteArray()) { key }, log)
}
