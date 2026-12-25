package app.fresence.ui.feedback

import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.report.FeedbackReport
import app.fresence.uikit.InspectedScreen
import app.fresence.uikit.InspectedTile
import app.fresence.uikit.now
import io.sentry.Breadcrumb
import io.sentry.Hint
import io.sentry.Scope
import io.sentry.SentryClient
import io.sentry.SentryEvent
import io.sentry.SentryOptions
import io.sentry.protocol.Message
import io.sentry.protocol.SentryException
import io.sentry.protocol.SentryStackFrame
import io.sentry.protocol.SentryStackTrace
import io.sentry.protocol.User
import kotlinx.serialization.SerializationException
import java.io.IOException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val TEST_DSN = "https://key@sentry.invalid/1"

class CrashReportsTest {
    @Test
    fun aBuildWithoutValuesHasNoCrashReportsDsnAndNoFirebase() {
        val empty = BuildValues.parse(null)

        assertNull(empty.sentryDsn)
        assertNull(empty.firebase)
        assertNull(BuildValues.parse("FRESENCE_SENTRY_DSN=\nFRESENCE_FIREBASE_APP_ID=\n".byteInputStream()).sentryDsn)
    }

    @Test
    fun aFixtureFileGivesItsValues() {
        val values = BuildValues.parse(
            """
            FRESENCE_SENTRY_DSN=https://key@sentry.invalid/1
            FRESENCE_FIREBASE_APP_ID=1:2:android:3
            FRESENCE_FIREBASE_PROJECT_ID=proj
            FRESENCE_FIREBASE_API_KEY=key
            FRESENCE_FIREBASE_SENDER_ID=2
            """.trimIndent().byteInputStream(),
        )

        assertEquals("https://key@sentry.invalid/1", values.sentryDsn)
        assertEquals("proj", values.firebase?.projectId)
        assertEquals("1:2:android:3", values.firebase?.appId)
    }

    @Test
    fun aPartialFirebaseSetIsAbsent() {
        assertNull(BuildValues.parse("FRESENCE_FIREBASE_APP_ID=x\n".byteInputStream()).firebase)
    }

    private val options = SentryOptions().apply {
        reportCrashesOnly(dsn = TEST_DSN, release = "1.2.3", environment = "desktop-linux", consent = ReportConsent())
    }

    @Test
    fun anEventKeepsTheCrashButNotWhatTheAppWasShowing() {
        val frame = SentryStackFrame().apply {
            module = "app.fresence.ui.room.RoomScreen"
            function = "render"
        }
        val crash = SentryException().apply {
            type = "SerializationException"
            module = "kotlinx.serialization"
            value = "Unexpected JSON token at offset 12: {\"title\":\"Room of Alice\"}"
            stacktrace = SentryStackTrace(listOf(frame))
        }
        val event = SentryEvent().apply {
            exceptions = listOf(crash)
            message = Message().apply { formatted = "Now playing Song by Artist" }
            breadcrumbs = listOf(Breadcrumb("window Project - Editor"))
            user = User().apply { id = "installation" }
            setExtra("track", "Song by Artist")
            serverName = "alice-laptop"
        }

        val sent = assertNotNull(options.beforeSend?.execute(event, Hint()))

        val exception = sent.exceptions!!.single()
        assertEquals("SerializationException", exception.type)
        assertNull(exception.value)
        assertEquals(listOf(frame), exception.stacktrace?.frames)
        assertNull(sent.message)
        assertNull(sent.breadcrumbs)
        assertNull(sent.user)
        assertNull(sent.extras)
        assertNull(sent.serverName)
    }

    @Test
    fun otherExceptionsKeepTheirTextUpToALimit() {
        val crash = SentryException().apply {
            type = "RuntimeException"
            module = "java.lang"
            value = "Can't wrap nullptr" + "x".repeat(300)
        }

        val sent = assertNotNull(options.beforeSend?.execute(SentryEvent().apply { exceptions = listOf(crash) }, Hint()))

        assertEquals(("Can't wrap nullptr" + "x".repeat(300)).take(200), sent.exceptions!!.single().value)
    }

    @Test
    fun anExceptionValueLeavesWithoutThePathUrlAndEmail() {
        val home = System.getProperty("user.home")
        val event = SentryEvent().apply {
            exceptions = listOf(SentryException().apply { value = "$home/a.db https://example.org/u/42?k=v bob@example.org" })
        }

        assertEquals("~/a.db example.org <email>", captured(event).single().exceptions!!.single().value)
    }

    @Test
    fun anEventCarriesOnlyTheStartOfAnIdAndTheWholeTraceId() {
        val id = "0123456789abcdef0123456789abcdef"
        val trace = "fedcba9876543210fedcba9876543210"
        val cause = IllegalStateException("no key for device $id")
        val event = logEvent("rpc_failed", arrayOf("room_id" to id, "device_ids" to listOf(id, id), "trace_id" to trace), cause)

        val sent = captured(event).single()

        assertEquals(mapOf("room_id" to "01234567", "device_ids" to "[01234567, 01234567]", "trace_id" to trace), sent.contexts["log"])
        assertEquals("no key for device 01234567", sent.exceptions!!.single().value)
    }

    @Test
    fun theReporterNameAndTheScreenListCarryOnlyTheStartOfAnId() {
        val id = "0123456789abcdef0123456789abcdef"
        val report = FeedbackReport(FeedbackKind.BUG, "broken", attachLog = false, screenshot = null, afterCrash = false, accountId = id)
        val screen = InspectedScreen(1, 1, listOf(InspectedTile(device = id, grid = "card", index = 0, type = "music", place = "room")))

        assertEquals("01234567", feedback(report).name)
        val attached = feedbackScreen(screen).bytes!!.decodeToString()
        assertTrue("\"01234567\"" in attached, attached)
        assertFalse(id.take(9) in attached, attached)
    }

    @Test
    fun aLogEventKeepsItsCodeAndOnlyTheDiagnosticFields() {
        val quoting = IllegalStateException("protocol_malformed: Unexpected JSON {\"title\":\"Room of Alice\"}", SerializationException("quote"))
        val event = logEvent(
            "core_blob_invalid",
            arrayOf("device_id" to "dev1", "key_no" to 5L, "title" to "Song by Artist"),
            quoting,
        )

        val sent = assertNotNull(options.beforeSend?.execute(event, Hint()))

        assertEquals("core_blob_invalid", sent.message?.formatted)
        assertEquals(listOf("core_blob_invalid"), sent.fingerprints)
        assertEquals(mapOf("device_id" to "dev1", "key_no" to 5L), sent.contexts["log"])
    }

    @Test
    fun twoExceptionTypesOfOneEventShareTheFingerprintAndKeepTheirOwnStacks() {
        val sent = captured(
            logEvent("media_fetch_failed", emptyArray(), IOException("gone")),
            logEvent("media_fetch_failed", emptyArray(), IllegalStateException("closed")),
        )

        assertEquals(listOf(listOf("media_fetch_failed"), listOf("media_fetch_failed")), sent.map { it.fingerprints })
        assertEquals(listOf("IOException", "IllegalStateException"), sent.map { it.exceptions!!.single().type })
        assertTrue(sent.all { it.exceptions!!.single().stacktrace!!.frames!!.isNotEmpty() })
    }

    @Test
    fun aWrappedSerializationFailureSendsNoExceptionText() {
        val failure = IllegalStateException("unreadable {\"title\":\"Room of Alice\"}", SerializationException("at {\"title\":\"Room of Alice\"}"))

        val exceptions = captured(logEvent("core_blob_invalid", emptyArray(), failure)).single().exceptions!!

        assertEquals(setOf("IllegalStateException", "SerializationException"), exceptions.map { it.type }.toSet())
        assertEquals(listOf(null, null), exceptions.map { it.value })
    }

    @Test
    fun oneFailureLoggedUnderTwoEventNamesIsOneSentryEvent() {
        val failure = IOException("gone")

        val sent = captured(logEvent("media_fetch_failed", emptyArray(), failure), logEvent("media_operation_failed", emptyArray(), failure))

        assertEquals(listOf("media_fetch_failed"), sent.map { it.message?.formatted })
    }

    private fun captured(vararg events: SentryEvent): List<SentryEvent> {
        val sent = mutableListOf<SentryEvent>()
        val capturing = SentryOptions().apply {
            reportCrashesOnly(dsn = TEST_DSN, release = "1.2.3", environment = "desktop-linux", consent = ReportConsent())
            val strip = beforeSend
            beforeSend = SentryOptions.BeforeSendCallback { event, hint ->
                strip?.execute(event, hint)?.let(sent::add)
                null
            }
        }
        val client = SentryClient(capturing)
        events.forEach { client.captureEvent(it, Scope(capturing), null) }
        return sent
    }

    @Test
    fun aFailedRequestIsReportedUnderItsTrace() {
        val traceId = "4bf92f3577b34da6a3ce929d0e0e4736"

        val sent = captured(logEvent("rpc_failed", arrayOf("reason" to "internal", "trace_id" to traceId))).single()

        assertEquals(traceId, sent.contexts.trace?.traceId?.toString())
        assertEquals(mapOf("reason" to "internal", "trace_id" to traceId), sent.contexts["log"])
    }

    @Test
    fun feedbackKeepsTheMessageButNotTheTrail() {
        val event = SentryEvent().apply {
            contexts.setFeedback(feedback(report("cards do not update")))
            breadcrumbs = listOf(Breadcrumb("window Project - Editor"))
            user = User().apply { id = "installation" }
            setExtra("title", "Project - Editor")
        }

        val sent = assertNotNull(options.beforeSendFeedback?.execute(event, Hint()))

        assertEquals("cards do not update", sent.contexts.feedback?.message)
        assertEquals("acc1", sent.contexts.feedback?.name)
        assertNull(sent.breadcrumbs)
        assertNull(sent.user)
        assertNull(sent.extras)
    }

    @Test
    fun sessionsAreCountedUnderTheReleaseSoACrashFreeRateExists() {
        assertTrue(options.isEnableAutoSessionTracking)
        assertEquals("1.2.3", options.release)
        assertEquals("desktop-linux", options.environment)
    }

    @Test
    fun feedbackIsTaggedWithItsCodeKindAndCrash() {
        val tags = feedbackTags(report("app closed", FeedbackKind.BUG, afterCrash = true), "K7QX")

        assertEquals(mapOf("code" to "K7QX", "kind" to "bug", "after_crash" to "true"), tags)
    }

    @Test
    fun aFeedbackCodeIsShortAndUnambiguous() {
        val codes = (1..1000).map { feedbackCode(Random(it)) }

        assertTrue(codes.all { it.length == 4 && it.none { c -> c in "01OI" } })
        assertTrue(codes.toSet().size > 900)
    }

    @Test
    fun aFeedbackLogGoesAsATextAttachment() {
        val attachment = feedbackLog("2026-10-01T00:00:00Z info core_session_restored key_no=2\n")

        assertEquals("text/plain", attachment.contentType)
        assertEquals("2026-10-01T00:00:00Z info core_session_restored key_no=2\n", attachment.bytes?.decodeToString())
    }

    @Test
    fun aLongLogIsCutToTheNewestWholeLinesAfterTheSessionLine() {
        val session = "2026-10-01T00:00:00Z info session version=1.0 os=Linux device=PC"
        val log = "$session\n" + (1..100_000).joinToString("") { "2026-10-01T00:00:00Z info core_line n=$it\n" }

        val sent = assertNotNull(feedbackLog(log).bytes).decodeToString()

        assertTrue(sent.length <= 400_000)
        assertTrue(sent.startsWith("$session\n2026-10-01T00:00:00Z info core_line n="), sent.take(200))
        assertTrue(sent.endsWith("n=100000\n"))
    }

    @Test
    fun aLogEventIsSentOncePerHour() {
        var now = Instant.fromEpochSeconds(1790500000)
        val reports = LogReports { now }

        assertTrue(reports.due("core_blob_invalid"))
        now += 59.minutes
        assertFalse(reports.due("core_blob_invalid"))
        assertTrue(reports.due("core_mail_invalid"))
        now += 1.minutes
        assertTrue(reports.due("core_blob_invalid"))
    }

    @Test
    fun aWrappedErrorIsReportedByTheCauseThatSaysWhatHappened() {
        val root = IllegalArgumentException("No supported surface combination is found for camera device - Id : 1")
        val wrapped = IllegalArgumentException(IllegalStateException(root))

        assertEquals(mapOf("error" to "java.lang.IllegalArgumentException: ${root.message}"), reportedFields(arrayOf("error" to wrapped)))
    }
}

private fun report(message: String, kind: FeedbackKind = FeedbackKind.BUG, afterCrash: Boolean = false) =
    FeedbackReport(kind, message, attachLog = true, screenshot = null, afterCrash = afterCrash, accountId = "acc1")
