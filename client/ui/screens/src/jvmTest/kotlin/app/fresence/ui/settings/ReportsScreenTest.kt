package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import app.fresence.protocol.FeedbackReport
import app.fresence.protocol.FeedbackReportStatus
import app.fresence.ui.app.TileTime
import app.fresence.ui.report.FeedbackKind
import app.fresence.ui.report.SentReport
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Instant

private val Now = Instant.parse("2026-10-01T12:00:00Z")

private fun report(code: String, message: String, status: FeedbackReportStatus) = SentReport(
    code,
    FeedbackKind.BUG,
    message,
    Now,
    claimed = true,
    seenAt = Now,
    server = FeedbackReport(code = code, kind = "bug", title = message, status = status, createdAt = Now, updatedAt = Now),
)

@OptIn(ExperimentalTestApi::class)
class ReportsScreenTest {
    @Test
    fun closedReportsStayFoldedUntilOpened() = runComposeUiTest {
        val planned = report("M4TR", "Show the track end", FeedbackReportStatus.PLANNED)
        val fixed = report("K7QX", "Card stuck", FeedbackReportStatus.DONE)
        setContent {
            MaterialTheme {
                TileTime(Now) {
                    ReportsScreen(listOf(planned, fixed), onOpen = {}, onReadAll = {}, onBack = {})
                }
            }
        }

        onNodeWithText("Planned · 1").assertIsDisplayed()
        onNodeWithText(planned.message).assertIsDisplayed()
        onNodeWithText(fixed.message).assertDoesNotExist()

        onNodeWithText("Closed").performClick()

        onNodeWithText(fixed.message).assertIsDisplayed()
    }

    @Test
    fun theClosedGroupRowCarriesACountSummaryAndTheRowOpensIt() = runComposeUiTest {
        val fixed = listOf(report("K7QX", "Card stuck", FeedbackReportStatus.DONE), report("P2WD", "Clip frozen", FeedbackReportStatus.DONE))
        setContent {
            MaterialTheme {
                TileTime(Now) {
                    ReportsScreen(fixed, onOpen = {}, onReadAll = {}, onBack = {})
                }
            }
        }

        onNodeWithText("2 reports").assertIsDisplayed()
        onNodeWithText("Closed").performClick()
        onNodeWithText("Card stuck").assertIsDisplayed()
        onNodeWithText("2 reports").assertIsDisplayed()
    }

    @Test
    fun longReportsAreShownInFull() = runComposeUiTest {
        val message = List(40) { "word$it" }.joinToString(" ")
        val long = report("LONG", message, FeedbackReportStatus.PLANNED)
        setContent {
            MaterialTheme {
                TileTime(Now) {
                    ReportsScreen(listOf(long), onOpen = {}, onReadAll = {}, onBack = {})
                }
            }
        }

        val layouts = mutableListOf<TextLayoutResult>()
        onNodeWithText(message).fetchSemanticsNode().config.getOrNull(SemanticsActions.GetTextLayoutResult)!!.action!!(layouts)
        val layout = layouts.single()
        assertTrue(layout.lineCount > 2)
        assertFalse(layout.hasVisualOverflow)
        assertEquals(message, layout.layoutInput.text.text)
    }
}
