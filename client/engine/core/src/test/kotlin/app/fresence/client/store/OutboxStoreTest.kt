package app.fresence.client.store

import app.fresence.client.RecordingLogger
import app.fresence.client.aesKey
import app.fresence.client.tempDir
import app.fresence.client.testEnv
import app.fresence.model.ClientError
import fresence.local.v1.MediaOp
import fresence.local.v1.Outbox
import fresence.local.v1.RememberedJoin
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse

private val key = aesKey()

class OutboxStoreTest {
    @Test
    fun anOutboxEditIsOnDiskWhenItReturns() = runTest {
        val dir = tempDir()
        val join = RememberedJoin(link = "https://example.test/j#secret-secret", room_id = "room".encodeUtf8(), room_name = "Flat")

        Stores.open(testEnv(), dir) { key }.outbox.edit { it.copy(joins = it.joins + join) }

        assertFalse(String(File(dir, "outbox.pb").readBytes(), Charsets.ISO_8859_1).contains("secret-secret"))
        assertEquals(listOf(join), Stores.open(testEnv(), dir) { key }.outbox.state.value.joins)
    }

    @Test
    fun aFailedOutboxWriteThrowsAndPublishesNothing() = runTest {
        val notADir = File(tempDir(), "file").apply { writeText("x") }
        val log = RecordingLogger()
        val store = OutboxStore(testEnv(log), outboxFile(File(notADir, "outbox.pb"), log))

        assertFailsWith<ClientError.Failed> { store.edit { it.copy(media_ops = listOf(deletion("post"))) } }

        assertEquals(Outbox(), store.state.value)
        assertEquals(listOf("error:store_outbox_write_failed"), log.events)
    }

    @Test
    fun concurrentOutboxEditsAllLand() = runTest {
        val file = File(tempDir(), "outbox.pb")
        val store = OutboxStore(testEnv(), outboxFile(file))

        (1..20).map { n -> async { store.edit { it.copy(media_ops = it.media_ops + deletion("post-$n")) } } }.forEach { it.await() }

        assertEquals(20, OutboxStore(testEnv(), outboxFile(file)).state.value.media_ops.toSet().size)
    }

    @Test
    fun erasingTheAccountRemovesTheOutbox() = runTest {
        val dir = tempDir()
        Stores.open(testEnv(), dir) { key }.outbox.edit { it.copy(media_ops = listOf(deletion("post"))) }

        Stores.eraseAccount(dir)

        assertFalse(File(dir, "outbox.pb").exists())
    }

    private fun deletion(media: String) = MediaOp(media_id = media.encodeUtf8(), delete = true)

    private fun outboxFile(file: File, log: RecordingLogger = RecordingLogger()) =
        FileStateStore(file, AesGcmCipher("fresence/outbox/v1".encodeToByteArray()) { key }, log)
}
