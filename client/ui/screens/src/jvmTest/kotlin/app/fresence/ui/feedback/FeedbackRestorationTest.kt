package app.fresence.ui.feedback

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.Recreation
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.platform.FeedbackChannel
import app.fresence.ui.report.FeedbackReport
import kotlin.test.Test

private const val FEEDBACK_PLACEHOLDER = "What happened? What were you doing?"

private object ReportingPlatform : BarePlatform() {
    override val feedback = object : FeedbackChannel {
        override suspend fun send(report: FeedbackReport): String = error("not sent")
    }
}

@OptIn(ExperimentalTestApi::class)
class FeedbackRestorationTest : MainClockTest() {
    @Test
    fun theOpenFeedbackSheetKeepsItsTextWhenTheActivityIsRecreated() = runOnMainClock {
        val recreation = Recreation()
        val agent = SampleAgent(DemoClock())
        setContent {
            val appActions = rememberCoroutineScope()
            recreation.Host {
                val state = remember { AppState(agent, "test", appActions) {} }
                TestShell(state, ReportingPlatform, appActions, computer = false)
            }
        }
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText("About Fresence").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Report a problem").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText(FEEDBACK_PLACEHOLDER).performTextInput("Cannot send")
        waitForIdle()

        recreation.recreate(this)

        onNodeWithText("Cannot send").assertExists()
    }
}
