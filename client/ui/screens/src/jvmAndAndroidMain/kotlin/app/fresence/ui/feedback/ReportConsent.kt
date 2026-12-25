package app.fresence.ui.feedback

import app.fresence.ui.platform.DeviceToggle
import io.sentry.Hint
import io.sentry.ISerializer
import io.sentry.SentryEnvelope
import io.sentry.SentryEnvelopeItem
import io.sentry.SentryItemType
import io.sentry.Session
import io.sentry.hints.DiskFlushNotification
import io.sentry.hints.SubmissionResult
import io.sentry.transport.ITransport
import io.sentry.util.HintUtils
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.Date

private const val REPORTS_OFF = Long.MAX_VALUE

/**
 * Whether reports may leave unasked. [since] is when they were last turned on, so that nothing gathered before is sent:
 * 0 if they were never off.
 */
class ReportConsent(since: Long = 0, private val now: () -> Long = System::currentTimeMillis, private val save: (Long) -> Unit = {}) : DeviceToggle {
    @Volatile
    private var since = since
    private val state = MutableStateFlow(since != REPORTS_OFF)

    override val enabled: StateFlow<Boolean> = state

    override fun set(enabled: Boolean) {
        if (enabled == state.value) return
        since = if (enabled) now() else REPORTS_OFF
        state.value = enabled
        save(since)
    }

    fun allows(gathered: Date): Boolean = state.value && gathered.time >= since
}

// Sessions, cached envelopes and native outbox files never reach beforeSend. All of them pass through the transport.
internal class ConsentTransport(private val delegate: ITransport, private val consent: ReportConsent, private val serializer: ISerializer) :
    ITransport by delegate {
    override fun send(envelope: SentryEnvelope) = send(envelope, Hint())

    override fun send(envelope: SentryEnvelope, hint: Hint) {
        val items = envelope.items.toList()
        val written = items.any { it.header.type == SentryItemType.Feedback }
        val allowed = if (written) items else items.filter { consent.enabled.value && !startedBeforeConsent(it) }
        when (allowed.size) {
            items.size -> delegate.send(envelope, hint)
            0 -> discard(hint)
            else -> delegate.send(SentryEnvelope(envelope.header, allowed), hint)
        }
    }

    private fun startedBeforeConsent(item: SentryEnvelopeItem): Boolean {
        if (item.header.type != SentryItemType.Session) return false
        val session = item.data.inputStream().bufferedReader().use { serializer.deserialize(it, Session::class.java) }
        return session?.started?.let { !consent.allows(it) } == true
    }

    // The sender of a cached envelope or a dying process waits for this answer, and then deletes the file.
    private fun discard(hint: Hint) {
        HintUtils.runIfHasType(hint, SubmissionResult::class.java) { it.setResult(true) }
        HintUtils.runIfHasType(hint, DiskFlushNotification::class.java) { it.markFlushed() }
    }
}
