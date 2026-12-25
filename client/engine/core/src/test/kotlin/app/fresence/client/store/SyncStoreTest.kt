package app.fresence.client.store

import app.fresence.client.RecordingLogger
import app.fresence.client.TestEpoch
import app.fresence.client.aesKey
import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireOf
import app.fresence.client.tempDir
import app.fresence.client.testEnv
import fresence.local.v1.SyncCache
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val key = aesKey()

private fun TestScope.open(file: File, log: RecordingLogger = RecordingLogger()) =
    SyncStore(testEnv(log), FileStateStore(file, AesGcmCipher("fresence/sync/v1".encodeToByteArray()) { key }, log))

private fun mark(n: Int) = { cache: SyncCache -> cache.copy(synced_at = wireOf(TestEpoch + n.seconds)) }

private fun at(n: Int) = wireOf(TestEpoch + n.seconds)

class SyncStoreTest {
    @Test
    fun `a change is written five seconds after it, not before`() = runTest {
        val file = File(tempDir(), "sync.pb")
        val store = open(file)
        runCurrent()

        store.update(mark(1))
        advanceTimeBy(4.seconds + 900.milliseconds)
        assertFalse(file.exists())

        advanceTimeBy(200.milliseconds)
        runCurrent()
        assertEquals(at(1), open(file).state.value.synced_at)
    }

    @Test
    fun `changes in the window go out in one write of the latest state`() = runTest {
        val file = File(tempDir(), "sync.pb")
        val store = open(file)
        runCurrent()

        store.update(mark(1))
        advanceTimeBy(2.seconds)
        store.update(mark(2))
        advanceTimeBy(2.seconds)
        store.update(mark(3))
        advanceTimeBy(1.seconds + 1.milliseconds)
        runCurrent()

        assertEquals(at(3), open(file).state.value.synced_at)
        store.update(mark(4))
        advanceTimeBy(4.seconds + 900.milliseconds)
        assertEquals(at(3), open(file).state.value.synced_at)
    }

    @Test
    fun `a steady stream of changes still reaches the disk every five seconds`() = runTest {
        val file = File(tempDir(), "sync.pb")
        val store = open(file)
        runCurrent()

        repeat(12) {
            store.update(mark(it))
            advanceTimeBy(1.seconds)
        }
        runCurrent()

        assertTrue(file.exists())
        val onDisk = instantOf(checkNotNull(open(file).state.value.synced_at)) - TestEpoch
        assertTrue(onDisk >= 4.seconds, onDisk.toString())
    }

    @Test
    fun `a change after a write is written again`() = runTest {
        val file = File(tempDir(), "sync.pb")
        val store = open(file)
        runCurrent()

        store.update(mark(1))
        advanceTimeBy(5.seconds + 1.milliseconds)
        runCurrent()
        store.update(mark(2))
        advanceTimeBy(5.seconds + 1.milliseconds)
        runCurrent()

        assertEquals(at(2), open(file).state.value.synced_at)
    }

    @Test
    fun `flush writes at once`() = runTest {
        val file = File(tempDir(), "sync.pb")
        val store = open(file)

        store.update(mark(1))
        store.flush()

        assertEquals(at(1), open(file).state.value.synced_at)
    }

    @Test
    fun `a cancelled update leaves neither memory nor disk changed`() = runTest {
        val file = File(tempDir(), "sync.pb")
        val store = open(file)
        store.update(mark(1))
        store.flush()

        launch { store.update(mark(2)) }.cancel()
        advanceTimeBy(10.seconds)
        runCurrent()

        assertEquals(at(1), store.state.value.synced_at)
        assertEquals(at(1), open(file).state.value.synced_at)
    }

    @Test
    fun `a flush cancelled before its write still leaves the change to be written`() = runTest {
        val file = File(tempDir(), "sync.pb")
        val store = open(file)

        store.update(mark(1))
        launch(start = CoroutineStart.UNDISPATCHED) { store.flush() }.cancel()
        advanceTimeBy(5.seconds + 1.milliseconds)
        runCurrent()

        assertEquals(at(1), open(file).state.value.synced_at)
    }

    @Test
    fun `an unreadable cache is empty`() = runTest {
        val file = File(tempDir(), "sync.pb").apply { writeBytes(ByteArray(64) { 7 }) }
        val log = RecordingLogger()

        assertEquals(SyncCache(), open(file, log).state.value)
        assertEquals(listOf("error:store_decrypt_failed"), log.events)
    }

    @Test
    fun `a closed store writes nothing more`() = runTest {
        val file = File(tempDir(), "sync.pb")
        val store = open(file)
        runCurrent()

        store.update(mark(1))
        store.close()
        store.close()
        advanceTimeBy(10.seconds)
        runCurrent()

        assertFalse(file.exists())
    }
}
