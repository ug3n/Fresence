package app.fresence.ui.feedback

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.toInstant
import app.fresence.protocol.FeedbackFix
import app.fresence.protocol.FeedbackReport
import app.fresence.protocol.FeedbackReportStatus
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.report.FeedbackDraft
import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.report.MemorySentReports
import app.fresence.ui.report.SentReport
import app.fresence.ui.report.add
import app.fresence.ui.report.grouped
import app.fresence.ui.report.mergeReports
import app.fresence.ui.report.seenOn
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

class SentReportsFileTest : MainClockTest() {
    private val path = Files.createTempDirectory("feedback").resolve("nested").resolve("feedback.json")
    private val bug = SentReport("K7QX", FeedbackKind.BUG, "Card stuck", Instant.parse("2026-09-12T10:00:00Z"))
    private val idea = SentReport("M4TR", FeedbackKind.IDEA, "Show time left", Instant.parse("2026-09-13T10:00:00Z"))

    @Test
    fun sentReportsSurviveARestartNewestFirst() = runTestOnMain {
        val reports = SentReportsFile(path) { throw it }
        reports.add(bug)
        reports.add(idea)

        assertEquals(listOf(idea, bug), reports.all.value)
        assertEquals(listOf(idea, bug), SentReportsFile(path) { throw it }.all.value)
    }

    @Test
    fun anUnsentDraftSurvivesARestartAndSendingOthers() = runTestOnMain {
        val draft = FeedbackDraft(FeedbackKind.IDEA, "Show who is typing")
        SentReportsFile(path) { throw it }.saveDraft(draft)
        SentReportsFile(path) { throw it }.add(bug)

        val restarted = SentReportsFile(path) { throw it }
        assertEquals(draft, restarted.draft.value)
        assertEquals(listOf(bug), restarted.all.value)
    }

    @Test
    fun anUnreadableFileIsReportedAndReplacedOnTheNextSend() = runTestOnMain {
        Files.createDirectories(path.parent)
        Files.writeString(path, "{not json")
        val failures = mutableListOf<Throwable>()
        val reports = SentReportsFile(path) { failures += it }

        assertTrue(reports.all.value.isEmpty())
        assertEquals(1, failures.size)

        reports.add(bug)
        assertEquals(listOf(bug), SentReportsFile(path) { throw it }.all.value)
    }

    @Test
    fun fieldsFromANewerVersionAreIgnored() {
        Files.createDirectories(path.parent)
        Files.writeString(path, """{"reports":[{"code":"K7QX","kind":"BUG","message":"Card stuck","sentAt":"2026-09-12T10:00:00Z","replies":[]}],"seen":1}""")

        assertEquals(listOf(bug), SentReportsFile(path) { throw it }.all.value)
    }

    private fun answer(code: String, status: FeedbackReportStatus, updatedAt: String, kind: String = "bug", title: String = "Card stuck") = FeedbackReport(
        code = code,
        kind = kind,
        title = title,
        status = status,
        createdAt = Instant.parse("2026-09-12T10:00:05Z"),
        updatedAt = Instant.parse(updatedAt),
    )

    @Test
    fun theServerStatusJoinsTheLocalReportAndReportsFromElsewhereAreAdded() {
        val done = answer("K7QX", FeedbackReportStatus.DONE, "2026-09-20T08:00:00Z")
        val elsewhere = answer("P9WD", FeedbackReportStatus.IN_PROGRESS, "2026-09-29T08:00:00Z", kind = "idea", title = "Dark widget")

        val merged = mergeReports(listOf(idea, bug), claimed = setOf("M4TR"), server = listOf(done, elsewhere))

        assertEquals(
            listOf(
                idea.copy(claimed = true),
                bug.copy(claimed = true, server = done),
                SentReport("P9WD", FeedbackKind.IDEA, "Dark widget", elsewhere.createdAt, claimed = true, server = elsewhere),
            ).sortedByDescending { it.sentAt },
            merged,
        )
    }

    @Test
    fun reportsGroupByStageNewestFirstWithClosedApart() {
        fun report(code: String, sentAt: String, status: FeedbackReportStatus?) = SentReport(
            code,
            FeedbackKind.BUG,
            code,
            Instant.parse(sentAt),
            server = status?.let { answer(code, it, "2026-09-30T00:00:00Z") },
            seenAt = Instant.parse("2026-09-30T00:00:00Z"),
        )
        val oldPlanned = report("A", "2026-09-01T00:00:00Z", FeedbackReportStatus.PLANNED)
        val newDone = report("B", "2026-09-05T00:00:00Z", FeedbackReportStatus.DONE)
        val newWontDo = report("C", "2026-09-04T00:00:00Z", FeedbackReportStatus.WONT_DO)
        val newReceived = report("D", "2026-09-03T00:00:00Z", FeedbackReportStatus.RECEIVED)
        val unsynced = report("E", "2026-09-06T00:00:00Z", null)
        val inProgress = report("F", "2026-09-02T00:00:00Z", FeedbackReportStatus.IN_PROGRESS)
        val newPlanned = report("G", "2026-09-07T00:00:00Z", FeedbackReportStatus.PLANNED)
        val answeredToday = report("H", "2026-09-08T00:00:00Z", FeedbackReportStatus.PLANNED).copy(seenAt = null)

        val groups = listOf(oldPlanned, newDone, newWontDo, newReceived, unsynced, inProgress, newPlanned, answeredToday).grouped()

        assertEquals(listOf(answeredToday), groups.news)
        assertEquals(
            listOf(
                FeedbackReportStatus.IN_PROGRESS to listOf(inProgress),
                FeedbackReportStatus.PLANNED to listOf(newPlanned, oldPlanned),
                FeedbackReportStatus.RECEIVED to listOf(newReceived),
                null to listOf(unsynced),
            ),
            groups.stages.toList(),
        )
        assertEquals(listOf(newDone, newWontDo), groups.closed)
    }

    @Test
    fun anUnreachableServerKeepsTheLastKnownStatus() {
        val done = answer("K7QX", FeedbackReportStatus.DONE, "2026-09-20T08:00:00Z")
        val known = bug.copy(claimed = true, server = done)

        assertEquals(listOf(known), mergeReports(listOf(known), claimed = emptySet(), server = null))
    }

    @Test
    fun theReleaseWithTheFixIsKeptAndIsNews() = runTestOnMain {
        val reports = SentReportsFile(path) { throw it }
        reports.add(bug)
        val fixed = answer("K7QX", FeedbackReportStatus.DONE, "2026-09-20T08:00:00Z").copy(fix = FeedbackFix())
        reports.update { mergeReports(it, emptySet(), listOf(fixed)) }
        FeedbackState(SampleAgent(DemoClock()), reports, "test").run {
            try {
                markSeen(listOf("K7QX"))
            } finally {
                close()
            }
        }

        val released = fixed.copy(fix = FeedbackFix("0.11.0"), updatedAt = Instant.parse("2026-09-25T08:00:00Z"))
        reports.update { mergeReports(it, emptySet(), listOf(released)) }

        val stored = SentReportsFile(path) { throw it }.all.value.single()
        assertEquals("0.11.0", stored.server?.fix?.version)
        assertTrue(stored.hasNews)
    }

    @Test
    fun aStatusChangeIsNewsUntilTheReportIsOpened() = runTestOnMain {
        val reports = SentReportsFile(path) { throw it }
        reports.add(bug)

        reports.update { mergeReports(it, emptySet(), listOf(answer("K7QX", FeedbackReportStatus.RECEIVED, "2026-09-12T10:00:05Z"))) }
        assertFalse(reports.all.value.single().hasNews)

        reports.update { mergeReports(it, emptySet(), listOf(answer("K7QX", FeedbackReportStatus.IN_PROGRESS, "2026-09-14T08:00:00Z"))) }
        assertTrue(reports.all.value.single().hasNews)

        FeedbackState(SampleAgent(DemoClock()), reports, "test").run {
            try {
                markSeen(listOf("K7QX"))
            } finally {
                close()
            }
        }
        assertFalse(SentReportsFile(path) { throw it }.all.value.single().hasNews)

        reports.update { mergeReports(it, emptySet(), listOf(answer("K7QX", FeedbackReportStatus.DONE, "2026-09-20T08:00:00Z"))) }
        assertTrue(reports.all.value.single().hasNews)
        assertTrue(reports.all.value.single().closed)
    }

    @Test
    fun readingAllClearsTheNewsOfEveryShownReport() = runTestOnMain {
        val reports = SentReportsFile(path) { throw it }
        reports.add(bug)
        reports.add(idea)
        val answered = listOf(
            answer("K7QX", FeedbackReportStatus.DONE, "2026-09-20T08:00:00Z"),
            answer("M4TR", FeedbackReportStatus.PLANNED, "2026-09-20T09:00:00Z", kind = "idea", title = "Show time left"),
        )
        reports.update { mergeReports(it, emptySet(), answered) }
        val shown = reports.all.value.filter { it.hasNews }.map { it.code }

        FeedbackState(SampleAgent(DemoClock()), reports, "test").run {
            try {
                markSeen(shown)
            } finally {
                close()
            }
        }

        assertEquals(listOf("M4TR", "K7QX"), shown)
        assertTrue(SentReportsFile(path) { throw it }.all.value.none { it.hasNews })
    }

    @Test
    fun aReportReadOnAnotherDeviceIsNoLongerNewsUntilItChangesAgain() = runTestOnMain {
        val agent = SampleAgent(DemoClock())
        val phone = MemorySentReports()
        val desktop = MemorySentReports()
        val planned = answer("K7QX", FeedbackReportStatus.PLANNED, "2026-09-14T08:00:00Z")
        for (device in listOf(phone, desktop)) device.update { mergeReports(listOf(bug), emptySet(), listOf(planned)) }

        FeedbackState(agent, phone, "test").run {
            try {
                markSeen(listOf("K7QX"))
            } finally {
                close()
            }
        }
        val account = agent.model.value.me?.content?.feedback_seen?.mapValues { it.value.toInstant() }

        assertFalse(desktop.all.value.seenOn(account).single().hasNews)
        desktop.update { mergeReports(it, emptySet(), listOf(answer("K7QX", FeedbackReportStatus.DONE, "2026-09-20T08:00:00Z"))) }
        assertTrue(desktop.all.value.seenOn(account).single().hasNews)
    }

    @Test
    fun aReportWithAStatusFromANewerVersionIsDroppedAndTheRestIsKept() {
        Files.createDirectories(path.parent)
        Files.writeString(
            path,
            """{"reports":[{"code":"M4TR","kind":"IDEA","message":"Show time left","sentAt":"2026-09-13T10:00:00Z","server":{"code":"M4TR",""" +
                """"kind":"idea","title":"Show time left","status":"fixed_in","created_at":"2026-09-13T10:00:00Z","updated_at":"2026-09-13T10:00:00Z"}},""" +
                """{"code":"K7QX","kind":"BUG","message":"Card stuck","sentAt":"2026-09-12T10:00:00Z"}]}""",
        )

        assertEquals(listOf(bug), SentReportsFile(path) { throw it }.all.value)
    }

    @Test
    fun theDemoAgentShowsEveryStatusWithNews() = runTestOnMain {
        val demo = MemorySentReports()

        FeedbackState(SampleAgent(DemoClock()), demo, "test").run {
            try {
                sync()
            } finally {
                close()
            }
        }

        assertEquals(FeedbackReportStatus.entries.toSet(), demo.all.value.mapNotNull { it.server?.status }.toSet())
        assertTrue(demo.all.value.any { it.hasNews })
    }
}
