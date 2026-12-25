package app.fresence.ui.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.report.SentReport
import app.fresence.ui.settings.ReportScreen
import app.fresence.ui.settings.ReportsScreen
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Instant

private val Sent = Instant.parse("2026-10-06T09:00:00Z")
private val Now = Instant.parse("2026-10-06T10:00:00Z")

@OptIn(ExperimentalTestApi::class)
class ReportDeviceTest {
    private val named = SentReport("K7QX", FeedbackKind.BUG, "Card stuck", Sent)
    private val unnamed = SentReport("M4TR", FeedbackKind.BUG, "Photo is blurry", Sent)
    private val devices = mapOf("K7QX" to "Pixel 8")

    private fun ComposeUiTest.screen(content: @Composable () -> Unit) = setContent {
        TileTime(Now) { MaterialTheme { content() } }
    }

    @Test
    fun theListNamesTheDeviceEachReportCameFrom() = runComposeUiTest {
        screen { ReportsScreen(listOf(named, unnamed), onOpen = {}, onReadAll = {}, onBack = {}, devices = devices) }

        onNodeWithText("Pixel 8").assertIsDisplayed()
        onNodeWithText("Photo is blurry").assertIsDisplayed()
        assertEquals(1, onAllNodesWithText("Pixel 8").fetchSemanticsNodes().size)
    }

    @Test
    fun theReportNamesItsDevice() = runComposeUiTest {
        screen { ReportScreen(named, onBack = {}, device = "Pixel 8") }

        onNodeWithText("from Pixel 8", substring = true).assertIsDisplayed()
    }

    @Test
    fun aReportWithoutADeviceShowsOnlyWhenItWasSent() = runComposeUiTest {
        screen { ReportScreen(unnamed, onBack = {}) }

        onNodeWithText("Sent", substring = true).assertIsDisplayed()
        assertEquals(0, onAllNodesWithText("from", substring = true).fetchSemanticsNodes().size)
    }
}
