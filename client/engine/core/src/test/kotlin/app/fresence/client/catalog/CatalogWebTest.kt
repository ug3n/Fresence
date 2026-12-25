package app.fresence.client.catalog

import app.fresence.client.FakeHost
import app.fresence.client.RecordingLogger
import app.fresence.model.ClientError
import app.fresence.model.FeedbackReport
import app.fresence.model.FeedbackStatus
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.time.Instant

class CatalogWebTest {
    private val host = FakeHost()
    private val log = RecordingLogger()
    private val http = OkHttpClient()

    @AfterTest
    fun stop() = host.close()

    private fun report(created: String, status: String, extra: String = "") =
        """{"code": "x", "created_at": "$created", "updated_at": "2026-11-07T10:00:00Z", "kind": "bug", "title": "T", "status": "$status"$extra}"""

    @Test
    fun feedbackReportsOfTheKnownIdsNewestFirstAndUnknownIdsAreSkipped() = runTest {
        host.serve("/feedback/old", report("2026-10-01T09:00:00Z", "received"))
        host.serve("/feedback/new", report("2026-11-01T09:00:00Z", "done", """, "note": "fixed", "fix": {"version": "0.30.0"}"""))
        val reports = FeedbackReports(http, host.url, log)

        val got = reports.fetch(setOf("old", "new", "pending"))

        assertEquals(
            listOf(
                FeedbackReport(
                    code = "new",
                    createdAt = Instant.parse("2026-11-01T09:00:00Z"),
                    updatedAt = Instant.parse("2026-11-07T10:00:00Z"),
                    kind = "bug",
                    title = "T",
                    note = "fixed",
                    status = FeedbackStatus.Done,
                    fixVersion = "0.30.0",
                ),
                FeedbackReport(
                    code = "old",
                    createdAt = Instant.parse("2026-10-01T09:00:00Z"),
                    updatedAt = Instant.parse("2026-11-07T10:00:00Z"),
                    kind = "bug",
                    title = "T",
                    note = null,
                    status = FeedbackStatus.Received,
                    fixVersion = null,
                ),
            ),
            got,
        )
        assertNull(got.firstOrNull { it.code == "pending" })
    }

    @Test
    fun feedbackOutageAndUnreadableAnswerAreReported() = runTest {
        host.statuses["/feedback/down"] = 500
        host.serve("/feedback/odd", "{}")
        val reports = FeedbackReports(http, host.url, log)

        assertEquals(ClientError.Offline, assertFailsWith<ClientError> { reports.fetch(setOf("down")) })
        assertEquals("feedback_answer", assertFailsWith<ClientError.Failed> { reports.fetch(setOf("odd")) }.reason)
    }
}
