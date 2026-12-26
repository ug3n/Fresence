package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountCodeStep
import app.fresence.model.Agent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.connection.MovingAgent
import app.fresence.ui.onboarding.AccountScanState
import app.fresence.ui.onboarding.AccountShowState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class LinkStepsInSettingsTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)

    private fun accountCode(steps: Flow<AccountCodeStep>) = object : Agent by agent {
        override fun accountCode() = steps
    }

    private fun ComposeUiTest.shown(content: @Composable () -> Unit) {
        setContent { MaterialTheme { WithRunner { content() } } }
        waitForIdle()
    }

    private fun ComposeUiTest.shownCode(computer: Boolean, of: Agent) = shown {
        ShownAccountCode(remember { closing(AccountShowState(of)) }, computer, DevicesEvents())
    }

    private fun ComposeUiTest.pressEnterOn(text: String) {
        onNodeWithText(text).assertIsFocused()
        onNodeWithText(text).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
    }

    private fun ComposeUiTest.backArrows() = onAllNodesWithContentDescription("Back").fetchSemanticsNodes().size

    @Test
    fun aPhoneThatShowedTheCodeHasOneBackArrowOnceLinked() = runOnMainClock {
        shownCode(computer = false, accountCode(emptyFlow()))

        onNodeWithText("Done").assertExists()
        assertEquals(1, backArrows())
    }

    @Test
    fun theLinkedDialogIsAsTallAsItsContent() = runOnMainClock {
        shownCode(computer = true, accountCode(emptyFlow()))

        assertEquals(0, backArrows())
        val body = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).getBoundsInRoot().height
        assertTrue(body < 300.dp, "the dialog body is $body tall")
    }

    @Test
    fun enterLinksAndThenClosesTheShownCodeDialog() = runOnMainClock {
        val confirmed = CompletableDeferred<Unit>()
        val asked = flow {
            emit(AccountCodeStep.Request("check") { confirmed.complete(Unit) })
            confirmed.await()
        }
        shownCode(computer = true, accountCode(asked))

        pressEnterOn("Link")

        onNodeWithText("Done").assertIsFocused()
    }

    @Test
    fun enterLinksAndThenClosesThePastedCodeDialog() = runOnMainClock {
        val code = runBlocking { OnboardingAgent(clock).newDeviceCode().first() }
        shown { PasteComputerCode(remember { closing(AccountScanState(agent)) }, DevicesEvents()) }
        onNode(hasSetTextAction()).performTextInput(code)
        onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()

        pressEnterOn("Link")

        onNodeWithText("Done").assertIsFocused()
    }

    @Test
    fun cancelInThePastedCodeDialogIsDisabledWhileTheServerMoves() = runOnMainClock {
        val moving = MovingAgent(agent)
        val code = runBlocking { OnboardingAgent(clock).newDeviceCode().first() }
        shown { PasteComputerCode(remember { closing(AccountScanState(moving, code)) }, DevicesEvents()) }
        onNodeWithText("Cancel").assertIsEnabled()

        moving.startLeaving()
        mainClock.advanceTimeByFrame()
        waitForIdle()

        onNodeWithText("Cancel").assertIsNotEnabled()
    }

    @Test
    fun typingClearsTheCodeErrorAndTheSameCodeSentAgainSaysItAgain() = runOnMainClock {
        shown { PasteComputerCode(remember { closing(AccountScanState(agent)) }, DevicesEvents()) }
        val field = onNode(hasSetTextAction())
        val refused = SemanticsMatcher.keyIsDefined(SemanticsProperties.Error)

        fun send() {
            field.performKeyInput { pressKey(Key.Enter) }
            waitForIdle()
        }
        field.performTextInput("not-a-code")
        send()
        field.assert(refused)

        field.performTextInput("x")
        waitForIdle()
        field.assert(!refused)

        field.performTextReplacement("not-a-code")
        send()
        field.assert(refused)
    }
}
