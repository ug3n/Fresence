package app.fresence.desktop.journey

import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.ui.report.FeedbackReport
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val FAILED = "Fresence could not open"
private const val WAITING = "Still starting"
private const val FAILURE_LOGGED = "desktop_start_failed"
private const val COMPLAINT = "It never opens"
private val TryAgain = hasText("Try again") and hasClickAction()
private val Report = hasText("Report a problem") and hasClickAction()
private val SendReport = hasText("Send") and hasClickAction()
private val SentReportsPage = hasText("My reports")
private val Done = hasText("Done") and hasClickAction()

class StartFailedJourneyTest {
    @Test
    fun aStartThatFailsIsShownReportedAndOpensOnRetry() {
        val reports = ReceivedReports()
        journey("a start that fails", computer("ann", reportsFailedStartsTo = reports)) { (ann) ->
            ann.breaksItsBuild()
            ann.launchesTheApp()
            ann.seesTheFailedStart()

            ann.retriesTwiceInVain()
            ann.opensTheReportAndGoesBack()
            ann.sendsAReport(reports)

            ann.mendsItsBuild()
            ann.clicksTwice(TryAgain)
            ann.reachesHome()
            ann.stopsSeeing(FAILED)
            assertEquals(1, ann.builds)
            ann.isCalled("Ann")

            ann.closesTheApp()
            ann.breaksItsBuild()
            ann.launchesTheApp()
            ann.seesTheFailedStart()
            ann.mendsItsBuild()
            ann.press(TryAgain)
            ann.reachesHome()
            ann.sees("Ann")
        }
    }
}

private fun Device.seesTheFailedStart() {
    sees(FAILED)
    stopsSeeing(WAITING)
}

private fun Device.retriesTwiceInVain() = step("retries while the build still fails") {
    repeat(2) {
        val failures = log.count(FAILURE_LOGGED)
        clicksTwice(TryAgain)
        await("another failed start") { log.count(FAILURE_LOGGED) > failures }
        seesTheFailedStart()
    }
}

private fun Device.opensTheReportAndGoesBack() = step("opens the report and goes back") {
    press(Report)
    await("report form") { shows(SendReport) }
    goesBack()
    await("closed report form") { !shows(SendReport) }
    seesTheFailedStart()
}

private fun Device.sendsAReport(reports: ReceivedReports) = step("reports the failed start") {
    press(Report)
    replacesText(hasSetTextAction(), COMPLAINT)
    press(SendReport)
    sees("Mention this number")
    val report = reports.received.single()
    assertEquals(COMPLAINT, report.message)
    assertNull(report.accountId)
    assertEquals(false, shows(SentReportsPage), "no core, so no page of sent reports")
    press(Done)
    await("closed report form") { !shows(hasText("Mention this number", substring = true)) }
    seesTheFailedStart()
}

private class ReceivedReports : FeedbackChannel {
    val received = CopyOnWriteArrayList<FeedbackReport>()

    override suspend fun send(report: FeedbackReport): String {
        received += report
        return "K7QX"
    }
}
