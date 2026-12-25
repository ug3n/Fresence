package app.fresence.client.collect

import app.fresence.client.RecordingLog
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.runTest
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds

class SourceGuardTest {
    private val log = RecordingLog("test")

    @Test
    fun `a failure streak is logged once and again after the source recovers`() = runTest {
        val guard = SourceGuard(log)
        var fails = true
        val read = suspend { if (fails) throw IOException("gone") else 42 }

        assertNull(guard.read("battery", read))
        assertNull(guard.read("battery", read))
        assertEquals(1, log.count("collect_source_failed"))
        fails = false
        assertEquals(42, guard.read("battery", read))
        fails = true
        guard.read("battery", read)
        assertEquals(2, log.count("collect_source_failed"))
    }

    @Test
    fun `another kind of failure is logged again`() = runTest {
        val guard = SourceGuard(log)

        guard.read<Int>("steps") { throw IOException("gone") }
        guard.read<Int>("steps") { error("broken") }
        assertEquals(2, log.count("collect_source_failed"))
    }

    @Test
    fun `sources are tracked apart`() = runTest {
        val guard = SourceGuard(log)

        guard.read<Int>("steps") { throw IOException("gone") }
        guard.read<Int>("sleep") { throw IOException("gone") }
        assertEquals(2, log.count("collect_source_failed"))
    }

    @Test
    fun `a stuck source gives no reading after the timeout`() = runTest {
        val guard = SourceGuard(log, timeout = 3.seconds)

        assertNull(guard.read<Int>("window") { awaitCancellation() })
        assertEquals(1, log.count("collect_timeout"))
        assertEquals(emptyList(), log.errors)
    }
}
