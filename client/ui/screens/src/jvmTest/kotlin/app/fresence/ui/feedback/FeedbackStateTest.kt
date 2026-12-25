package app.fresence.ui.feedback

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.toInstant
import app.fresence.model.toWire
import app.fresence.protocol.FeedbackReportStatus
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.ui.report.FeedbackDraft
import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.report.FeedbackReport
import app.fresence.ui.report.MemorySentReports
import app.fresence.ui.report.SentReport
import app.fresence.ui.report.SentReports
import app.fresence.ui.report.add
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FeedbackStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val sent = MemorySentReports()

    private fun TestScope.state(reports: SentReports? = sent) = closing(FeedbackState(agent, reports, "0.30.1")).also { runCurrent() }

    private fun content() = assertNotNull(agent.model.value.me).content

    @Test
    fun theFormKnowsTheAccountAndTheDeviceItIsSentFrom() = runTestOnMain {
        val state = state()

        assertNotNull(state.ui.value.identity.accountId)
        assertEquals("Work PC", state.ui.value.identity.deviceName)
        assertEquals("0.30.1", state.account.version)
    }

    @Test
    fun aSentReportIsKeptClaimedAndNamesTheDeviceOnTheAccount() = runTestOnMain {
        val state = state()
        sent.saveDraft(FeedbackDraft(message = "half typed"))

        state.recordSent(SentReport("ZZ99", FeedbackKind.BUG, "It crashed", clock.now()))
        runCurrent()

        val kept = state.ui.value.reports.single { it.code == "ZZ99" }
        assertTrue(kept.claimed)
        assertEquals("Work PC", content().feedback_devices["ZZ99"])
        assertEquals("Work PC", state.ui.value.devices["ZZ99"])
        assertNull(sent.draft.value)
    }

    private fun sending(send: suspend () -> String) = object : BarePlatform() {
        override val feedback = object : FeedbackChannel {
            override suspend fun send(report: FeedbackReport) = send()
        }
    }

    private val written = FeedbackReport(FeedbackKind.BUG, "It crashed", false, null, false, null, null)

    @Test
    fun aReportGoesFromSendingThroughItsArrivedNumberToTheThanks() = runTestOnMain {
        val state = state()
        val form = state.openForm()

        state.send(form, written, sending { "ZZ99" }, clock::now) { action -> launch { action() } }
        assertEquals(ReportDelivery.Sending, state.delivery(form))
        runCurrent()
        assertEquals(ReportDelivery.Arrived("ZZ99"), state.delivery(form))
        state.formLeft(form)

        assertEquals(ReportDelivery.Sent("ZZ99"), state.delivery(form))
        assertEquals("It crashed", sent.all.value.single { it.code == "ZZ99" }.message)
    }

    @Test
    fun aSendThatOutlivesItsFormLeavesTheNextOneWritingAndDismissible() = runTestOnMain {
        val state = state()
        state.send(state.openForm(), written, sending { "ZZ99" }, clock::now) { action -> launch { action() } }
        val next = state.openForm()

        runCurrent()

        assertEquals(ReportDelivery.Writing, state.delivery(next))
        assertFalse(state.sending)
    }

    @Test
    fun aFailedSendReturnsToTheForm() = runTestOnMain {
        val state = state()
        val form = state.openForm()

        state.send(form, written, sending { error("offline") }, clock::now) { action -> launch { runCatching { action() } } }
        runCurrent()

        assertEquals(ReportDelivery.Writing, state.delivery(form))
        assertTrue(sent.all.value.isEmpty())
    }

    @Test
    fun withoutAStoreNothingIsRecorded() = runTestOnMain {
        val state = state(reports = null)
        val before = content()

        state.recordSent(SentReport("ZZ99", FeedbackKind.BUG, "It crashed", clock.now()))

        assertEquals(before, content())
        assertTrue(state.ui.value.reports.isEmpty())
    }

    @Test
    fun syncClaimsWhatWasSentBeforeAndPullsTheServerAnswers() = runTestOnMain {
        sent.add(SentReport("P9WD", FeedbackKind.BUG, "Photo does not open", clock.now()))
        sent.add(SentReport("LATE", FeedbackKind.IDEA, "An idea", clock.now()))
        val state = state()

        state.sync()
        runCurrent()

        assertTrue(content().feedback_devices.containsKey("LATE"))
        val answered = state.ui.value.reports.single { it.code == "P9WD" }
        assertEquals(FeedbackReportStatus.IN_PROGRESS, answered.server?.status)
        assertTrue(state.ui.value.reports.all { it.claimed })
        assertTrue(state.ui.value.reports.size > 2)
    }

    @Test
    fun aDoneReportKeepsTheVersionThatFixedIt() = runTestOnMain {
        val state = state()

        state.sync()
        runCurrent()

        val done = state.ui.value.reports.single { it.code == "K7QX" }
        assertEquals(FeedbackReportStatus.DONE, done.server?.status)
        assertEquals("0.11.0", done.server?.fix?.version)
        assertTrue(done.closed)
    }

    @Test
    fun readingAReportClearsItsNewsOnEveryDevice() = runTestOnMain {
        val state = state()
        state.sync()
        runCurrent()
        val news = state.ui.value.reports.filter { it.hasNews }.map { it.code }
        assertTrue(news.isNotEmpty())

        state.markSeen(news)
        runCurrent()

        assertEquals(0, state.ui.value.news)
        assertFalse(state.ui.value.reports.any { it.hasNews })
        val seen = content().feedback_seen
        assertEquals(news.toSet(), seen.keys)
        news.forEach { code -> assertEquals(state.ui.value.reports.single { it.code == code }.server?.updatedAt, seen.getValue(code).toInstant()) }
    }

    @Test
    fun newsReadOnAnotherDeviceOfTheSameAccountIsAlreadyRead() = runTestOnMain {
        val state = state()
        state.sync()
        runCurrent()
        val first = state.ui.value.reports.first { it.hasNews }
        val updatedAt = assertNotNull(first.server).updatedAt

        agent.editAccount(null) { it.copy(feedback_seen = it.feedback_seen + (first.code to updatedAt.toWire())) }
        runCurrent()

        assertFalse(state.ui.value.reports.first { it.code == first.code }.hasNews)
    }
}
