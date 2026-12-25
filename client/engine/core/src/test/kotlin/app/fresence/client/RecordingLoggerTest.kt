package app.fresence.client

import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class RecordingLoggerTest {
    @Test
    fun aLoggedCauseIsReadableFromAScenario() {
        val device = RecordingLogger()
        val log = RecordingLog("test")
        val cause = IllegalStateException("boom")

        device.warn("failed", cause = cause)
        log.error("failed", "kind" to "a", cause = cause)

        assertEquals(listOf<Throwable?>(cause), device.causes("warn:failed"))
        assertEquals(listOf<Throwable?>(cause), log.causes("failed"))
        assertEquals(listOf(mapOf("kind" to "a")), log.fields("failed"))
    }

    @Test
    fun anExceptionPassedAsAFieldFailsTheScenario() {
        val failure = IllegalStateException("boom")

        assertFailsWith<IllegalArgumentException> { RecordingLog("test").info("failed", "kind" to failure) }
        assertFailsWith<IllegalArgumentException> { RecordingLogger().info("failed", "kind" to failure) }
    }

    @Test
    fun countingEventsWhileAnotherThreadLogsDoesNotThrowAConcurrentModification() {
        val log = RecordingLogger()
        val writer = thread { repeat(WRITES) { log.info("tick") } }
        var failure: Throwable? = null
        try {
            while (writer.isAlive) log.events.count { it == "info:tick" }
        } catch (e: ConcurrentModificationException) {
            failure = e
        }
        writer.join()
        assertEquals(null, failure)
        assertEquals(WRITES, log.events.count { it == "info:tick" })
    }

    private companion object {
        const val WRITES = 20_000
    }
}
