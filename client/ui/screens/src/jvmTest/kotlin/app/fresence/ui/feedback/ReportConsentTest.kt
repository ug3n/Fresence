package app.fresence.ui.feedback

import io.sentry.Hint
import io.sentry.ITransportFactory
import io.sentry.JsonSerializer
import io.sentry.SendFireAndForgetEnvelopeSender
import io.sentry.Sentry
import io.sentry.SentryEnvelope
import io.sentry.SentryEvent
import io.sentry.SentryItemType
import io.sentry.SentryOptions
import io.sentry.protocol.Feedback
import io.sentry.transport.ITransport
import io.sentry.transport.RateLimiter
import java.io.File
import java.nio.file.Files
import java.util.Date
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val TURNED_ON_AGAIN = 4_000_000_000_000L

class ReportConsentTest {
    private val sent = CopyOnWriteArrayList<SentryEnvelope>()

    private val recording = ITransportFactory { _, _ ->
        object : ITransport {
            override fun send(envelope: SentryEnvelope, hint: Hint) {
                sent += envelope
            }

            override fun flush(timeoutMillis: Long) = Unit

            override fun getRateLimiter(): RateLimiter? = null

            override fun close(isRestarting: Boolean) = Unit

            override fun close() = Unit
        }
    }

    @AfterTest
    fun stop() = Sentry.close()

    private fun start(consent: ReportConsent) = Sentry.init { options ->
        options.reportCrashesOnly("https://key@sentry.invalid/1", "1.2.3", "desktop-linux", consent, recording)
    }

    private fun items() = sent.flatMap { it.items }.map { it.header.type }

    private fun off() = ReportConsent().apply { set(false) }

    private fun everythingUnasked() {
        Sentry.startSession()
        Sentry.captureException(IllegalStateException("boom"))
        Sentry.captureEvent(logEvent("rpc_failed", emptyArray()))
        Sentry.endSession()
    }

    @Test
    fun reportsAreOnByDefault() {
        val consent = ReportConsent()
        start(consent)

        everythingUnasked()

        assertTrue(consent.enabled.value)
        assertTrue(SentryItemType.Event in items())
        assertTrue(SentryItemType.Session in items())
    }

    @Test
    fun nothingLeavesUnaskedWhileOffButWrittenFeedbackDoes() {
        start(off())

        everythingUnasked()
        assertEquals(emptyList(), items())

        Sentry.feedback().capture(Feedback("cards do not update"))
        assertEquals(listOf(SentryItemType.Feedback), items())
    }

    @Test
    fun turningOffTakesEffectAtOnce() {
        val consent = ReportConsent()
        start(consent)

        consent.set(false)
        everythingUnasked()

        assertEquals(emptyList(), items())
    }

    @Test
    fun whatWasGatheredWhileOffIsNotSentAfterTurningOn() {
        val consent = ReportConsent(now = { TURNED_ON_AGAIN })
        consent.set(false)
        start(consent)
        Sentry.startSession()

        consent.set(true)
        Sentry.captureEvent(SentryEvent(Date(TURNED_ON_AGAIN - 1)))
        Sentry.endSession()
        assertEquals(emptyList(), items())

        Sentry.captureEvent(SentryEvent(Date(TURNED_ON_AGAIN)))
        assertEquals(listOf(SentryItemType.Event), items())
    }

    @Test
    fun aCachedReportIsDroppedAndDeletedWhileOff() {
        val cache = Files.createTempDirectory("sentry").toFile()
        val serializer = JsonSerializer(SentryOptions())
        val cached = File(cache, "report.envelope")
        cached.outputStream().use { serializer.serialize(SentryEnvelope.from(serializer, SentryEvent(), null), it) }
        start(off())
        val scopes = Sentry.getCurrentScopes()

        checkNotNull(SendFireAndForgetEnvelopeSender { cache.path }.create(scopes, scopes.options)).send()

        assertFalse(cached.exists())
        assertEquals(emptyList(), items())
        cache.deleteRecursively()
    }

    @Test
    fun theChoiceOutlivesTheProcess() {
        var stored = 0L
        ReportConsent(save = { stored = it }).set(false)

        assertFalse(ReportConsent(since = stored).enabled.value)
    }
}
