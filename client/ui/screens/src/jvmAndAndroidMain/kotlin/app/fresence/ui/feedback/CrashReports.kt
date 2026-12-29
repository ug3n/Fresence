package app.fresence.ui.feedback

import app.fresence.ui.report.FeedbackReport
import app.fresence.uikit.InspectedScreen
import app.fresence.uikit.json
import app.fresence.uikit.now
import io.sentry.AsyncHttpTransportFactory
import io.sentry.Attachment
import io.sentry.Hint
import io.sentry.ITransportFactory
import io.sentry.Sentry
import io.sentry.SentryEvent
import io.sentry.SentryLevel
import io.sentry.SentryOptions
import io.sentry.SpanContext
import io.sentry.SpanId
import io.sentry.protocol.Feedback
import io.sentry.protocol.Message
import io.sentry.protocol.SentryId
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

internal const val EXCEPTION_TEXT_LIMIT = 200

// Serialization errors quote the JSON they failed on, which carries titles, tracks and room names.
private const val QUOTING_PACKAGE = "kotlinx.serialization"

private const val LOG_EVENT_TAG = "log_event"
private const val LOG_CONTEXT = "log"
private val LOG_REPORT_INTERVAL = 1.hours
private const val TRACE_ID_FIELD = "trace_id"
private val TRACE_ID = Regex("[0-9a-f]{32}")

private const val FEEDBACK_LOG_FILE = "fresence.log"
private const val FEEDBACK_SCREENSHOT_FILE = "screenshot.jpg"
private const val FEEDBACK_SCREEN_FILE = "screen.json"

// The /_e tunnel on the box caps a request at 1 MB, the screenshot takes the rest.
private const val FEEDBACK_LOG_CHARS = 400_000
private val FEEDBACK_FLUSH_TIMEOUT = 10.seconds
private const val FEEDBACK_SCREENSHOT_MAX_SIDE = 1600
const val FEEDBACK_SCREENSHOT_QUALITY = 80

// Other fields carry what the user shares: titles, artists, chess names, commands.
@Suppress("ktlint:standard:max-line-length")
internal val REPORTED_FIELDS = setOf(
    "device", "device_id", "provider", "own", "wait_seconds", "revoked", "check", "account_id", "room_id", "item_id", "kind", "key_no", "held", "available", "metered", "moved",
    "counter", "last", "seq", "slot", "rev", "candidates", "status", "code", "waiting_s", "waiting_for", "error", "audio_state",
    "rss_mb", "private_mb", "private_first_mb", "private_peak_mb", "heap_mb", "heap_committed_mb", "nonheap_mb", "direct_mb",
    "threads", "uptime_min", "render_api", "window", "image_cache_mb", "animated_images", "animated_mb", "clips", "os", "ram_mb",
    "expires_at", "media_id", "retry_in", "attempt", "known", "type", "icon", "author", "version", "source", "parts",
    "sent", "failed", "prev_key_no", "reason", "saved", "key_age_s", "sent_to", "rooms", "peers", "call", "types", "extensions",
    "camera", "camera_id", "hardware_level", "video_sizes", "size", "crop", "mime", "encoder", "preview_stabilization", "video_stabilization", "cause", "collector", "running", "rollback_error", "wait_ms", "file", "wm_class", "queue", "step", "cuttable",
    "duration_s", "files", "length", "attempts", "failures", "host", "server_protocol", "count", "median_session_s", "format", "bytes", "bitrate", "limit",
    "duration_ms", "phase", "phase_ms", "max_ms", "frames", "over_16", "over_33", "p95_ms", "screen", "expanded_cards", "tiles", "animated_tiles", "action", "accessibility", "upload_id", "fields", "away",
    "rule", "generation", "members", "hour", "changed_bytes", "sender_active", "key_size", "dropped", "section_id", "armed", "cancelled", "exact",
    "cleared", "until", "deleted", "evicted", "finished", "replaced", "waiting", "offset", "layout_at", "owner", "service", "server", "device_ids", "tray", "via", "written", "recorded_nanos", "exit", "pid", "server_message", "trace_id", "at",
    "ops", "write_ms", "read_ms", "fold_ms", "open_ms", "entries_ms", "priority", "original_priority", "media", "alarms_synced",
    "key", "group", "group_id", "diverged", "suppressed", "suppressed_event", "wanted", "live", "sync_once", "ready", "halted",
    "stage", "hostOf", "holds", "hosts", "at_ms", "waited_ms", "width", "height", "frame_rate", "display_hz", "class", "rate_hz", "plays", "felt", "peak_mg", "tail_ms", "agent",
    "connected", "restored", "left",
    "hours", "starts", "open_min", "open_cpu_ms", "open_received_kb", "open_sent_kb", "open_packets",
    "on_min", "on_cpu_ms", "on_received_kb", "on_sent_kb", "on_packets", "off_min", "off_cpu_ms", "off_received_kb", "off_sent_kb", "off_packets",
    "source_reads", "source_cpu_ms", "unrestricted", "background_sharing", "power_save", "standby_bucket", "widgets", "conditions_changed",
)

private val URL = Regex(
    """\b[a-z][a-z0-9+.-]*://(?:[^\s/\\"'<>?#@]*@)?(\[[0-9a-f:.]+]|[^\s/\\"'<>?#:~,;()]+)(?::\d+)?(?:[/?#][^\s"'<>\\]*)?""",
    RegexOption.IGNORE_CASE,
)
private val EMAIL = Regex("""[\p{L}\p{N}._%+-]+@(?:[\p{L}\p{N}-]+\.)+\p{L}{2,}""")
private const val MASKED_EMAIL = "<email>"

// A path is also written with doubled backslashes: the line format and JSON escape them.
private const val PATH_SEPARATOR = """(?:/|\\+)"""

fun scrub(text: String, home: String = System.getProperty("user.home").orEmpty()): String {
    val clean = EMAIL.replace(URL.replace(text) { it.groupValues[1] }, MASKED_EMAIL)
    val parts = home.split('/', '\\').filter { it.isNotEmpty() }
    if (parts.isEmpty()) return clean
    val root = if (home.startsWith('/')) PATH_SEPARATOR else ""
    val path = root + parts.joinToString(PATH_SEPARATOR) { Regex.escape(it) } + """(?![\p{L}\p{N}_-])"""
    val windows = home.getOrNull(1) == ':'
    return Regex(path, if (windows) setOf(RegexOption.IGNORE_CASE) else emptySet()).replace(clean, "~")
}

// A trace id names a request, not a person, and the server join needs it whole. Nanoseconds are a measurement.
private val LONG_HEX = Regex("""($TRACE_ID_FIELD"?[=:]"?|_nanos"?[=:]"?(?=\d+(?![\p{L}\p{N}])))?[0-9a-fA-F]{16,}""")
private const val ID_CHARS_KEPT = 8

internal fun cutIds(text: String): String = LONG_HEX.replace(text) { if (it.groups[1] != null) it.value else it.value.take(ID_CHARS_KEPT) }

/** What a value or a line becomes on leaving the device. */
internal fun outbound(text: String): String = cutIds(scrub(text))

fun SentryOptions.reportCrashesOnly(
    dsn: String,
    release: String,
    environment: String,
    consent: ReportConsent,
    transport: ITransportFactory = AsyncHttpTransportFactory(),
) {
    this.dsn = dsn
    setTransportFactory { options, request -> ConsentTransport(transport.create(options, request), consent, options.serializer) }
    isSendClientReports = false
    this.release = release
    this.environment = environment
    isAttachServerName = false
    maxBreadcrumbs = 0
    isEnableAutoSessionTracking = true
    addInAppInclude("app.fresence")
    beforeSend = SentryOptions.BeforeSendCallback { event, _ -> event.takeIf { consent.allows(it.timestamp) }?.withoutContent() }
    beforeSendFeedback = SentryOptions.BeforeSendCallback { event, _ -> event.withoutTrail() }
}

internal fun SentryEvent.withoutContent(): SentryEvent = apply {
    if (getTag(LOG_EVENT_TAG) == null) message = null
    val quoting = exceptions.orEmpty().any { it.module.orEmpty().startsWith(QUOTING_PACKAGE) }
    exceptions?.forEach { it.value = if (quoting) null else it.value?.let { text -> outbound(text).take(EXCEPTION_TEXT_LIMIT) } }
    (contexts[LOG_CONTEXT] as? Map<*, *>)?.let { log ->
        contexts.put(LOG_CONTEXT, log.entries.associate { (key, value) -> key to if (key != TRACE_ID_FIELD && value is String) cutIds(value) else value })
    }
    withoutTrail()
}

internal fun SentryEvent.withoutTrail(): SentryEvent = apply {
    breadcrumbs = null
    user = null
    request = null
    extras = null
    serverName = null
}

fun sendFeedback(report: FeedbackReport, log: String?, screenshotJpeg: ByteArray?): String {
    val attachments = listOfNotNull(
        log?.let(::feedbackLog),
        screenshotJpeg?.let { Attachment(it, FEEDBACK_SCREENSHOT_FILE, "image/jpeg") },
        report.screen?.let(::feedbackScreen),
    )
    val code = feedbackCode()
    @Suppress("DEPRECATION")
    Sentry.captureFeedback(feedback(report), Hint.withAttachments(attachments)) { scope ->
        feedbackTags(report, code).forEach(scope::setTag)
    }
    Sentry.flush(FEEDBACK_FLUSH_TIMEOUT.inWholeMilliseconds)
    return code
}

fun feedbackScreenshotScale(width: Int, height: Int): Float = minOf(1f, FEEDBACK_SCREENSHOT_MAX_SIDE.toFloat() / maxOf(width, height))

internal fun feedback(report: FeedbackReport): Feedback = Feedback(report.message).apply { name = report.accountId?.let(::cutIds) }

internal fun feedbackTags(report: FeedbackReport, code: String): Map<String, String> = mapOf(
    "code" to code,
    "kind" to report.kind.name.lowercase(),
    "after_crash" to report.afterCrash.toString(),
)

internal fun feedbackScreen(screen: InspectedScreen): Attachment = Attachment(outbound(screen.json()).toByteArray(), FEEDBACK_SCREEN_FILE, "application/json")

internal fun feedbackLog(log: String): Attachment = Attachment(newestLines(log, FEEDBACK_LOG_CHARS).toByteArray(), FEEDBACK_LOG_FILE, "text/plain")

private fun newestLines(log: String, limit: Int): String {
    if (log.length <= limit) return log
    val session = log.substringBefore('\n') + "\n"
    return session + log.takeLast(limit - session.length).substringAfter('\n').lineSequence().dropWhile { it.startsWith(CONTINUATION) }.joinToString("\n")
}

class LogReports(private val now: () -> Instant) {
    private val sent = mutableMapOf<String, Instant>()

    fun report(event: String, fields: Array<out Pair<String, Any?>>, cause: Throwable? = null, level: SentryLevel = SentryLevel.ERROR) {
        if (!Sentry.isEnabled() || !due(event)) return
        Sentry.captureEvent(logEvent(event, fields, cause).also { it.level = level })
    }

    internal fun due(event: String): Boolean = synchronized(sent) {
        val at = now()
        if (sent[event]?.let { at - it < LOG_REPORT_INTERVAL } == true) return false
        sent[event] = at
        true
    }
}

internal fun logEvent(event: String, fields: Array<out Pair<String, Any?>>, cause: Throwable? = null): SentryEvent = SentryEvent().apply {
    level = SentryLevel.ERROR
    message = Message().apply { formatted = event }
    fingerprints = listOf(event)
    setTag(LOG_EVENT_TAG, event)
    throwable = cause
    contexts.put(LOG_CONTEXT, reportedFields(fields))
    traceIdOf(fields)?.let { contexts.setTrace(SpanContext(SentryId(it), SpanId(), LOG_EVENT_TAG, null, null)) }
}

private fun traceIdOf(fields: Array<out Pair<String, Any?>>): String? =
    fields.firstOrNull { it.first == TRACE_ID_FIELD }?.second?.toString()?.takeIf { it.matches(TRACE_ID) }

internal fun reportedFields(fields: Array<out Pair<String, Any?>>): Map<String, Any?> =
    fields.filter { it.first in REPORTED_FIELDS }.associate { (key, value) -> key to reportedValue(value) }

// Throwable(cause) copies cause.toString() into its own message, so such a wrapper would spend the text limit on a repeat.
private fun Throwable.unwrapped(): Throwable = generateSequence(this) { it.cause }.first { it.cause == null || it.message != it.cause.toString() }

internal fun quotesContent(e: Throwable): Boolean = generateSequence(e) { it.cause }.any { it::class.qualifiedName.orEmpty().startsWith(QUOTING_PACKAGE) }

private fun reportedValue(value: Any?): Any? = when (value) {
    null, is Number, is Boolean -> value
    is Throwable -> value.unwrapped().let { e ->
        val type = e::class.qualifiedName.orEmpty()
        if (quotesContent(value)) type else scrub("$type: ${e.message}").take(EXCEPTION_TEXT_LIMIT)
    }
    else -> scrub(value.toString()).take(EXCEPTION_TEXT_LIMIT)
}
