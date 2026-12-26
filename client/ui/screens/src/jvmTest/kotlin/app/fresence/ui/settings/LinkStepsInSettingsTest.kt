package app.fresence.ui.settings

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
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
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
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
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.FeltHaptics
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.connection.MovingAgent
import app.fresence.ui.onboarding.AccountScanScreen
import app.fresence.ui.onboarding.AccountScanState
import app.fresence.ui.onboarding.AccountShowState
import app.fresence.ui.platform.Platform
import app.fresence.ui.platform.QrScanner
import app.fresence.uikit.Haptic
import app.fresence.uikit.LocalHaptics
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private class ViewfinderPlatform(private val reads: String?) : BarePlatform() {
    override val qrScanner = object : QrScanner {
        override suspend fun scan(): String? = null

        @Composable
        override fun Viewfinder(onText: (String) -> Unit, onUnavailable: () -> Unit, modifier: Modifier) {
            val read by rememberUpdatedState(onText)
            val fail by rememberUpdatedState(onUnavailable)
            LaunchedEffect(Unit) { reads?.let(read) ?: fail() }
        }
    }
}

@OptIn(ExperimentalTestApi::class)
class LinkStepsInSettingsTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val felt = FeltHaptics()

    private fun devices() = agent.model.value.me!!.devices.size

    private fun ComposeUiTest.scanning(platform: Platform) = shown {
        CompositionLocalProvider(LocalHaptics provides felt.haptics) {
            AccountScanScreen(remember { closing(AccountScanState(agent)) }, platform, onBack = {}, onDone = {})
        }
    }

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

    @Test
    fun aScannedCodeAddsTheNewDeviceOnceConfirmed() = runOnMainClock {
        val before = devices()
        scanning(ViewfinderPlatform(runBlocking { OnboardingAgent(clock).newDeviceCode().first() }))
        assertEquals(before, devices())

        onNodeWithText("Link").performClick()
        waitForIdle()

        onNodeWithText("Your other device is linked").assertExists()
        assertEquals(before + 1, devices())
        assertEquals(listOf(Haptic.JOINED), felt.played)
    }

    @Test
    fun aForeignScannedCodeIsRejectedWithoutAddingADevice() = runOnMainClock {
        val before = devices()
        scanning(ViewfinderPlatform("https://example.com/menu"))

        onNodeWithText("This code does not work").assertExists()
        onNodeWithText("Paste a code").assertExists()
        assertEquals(listOf(Haptic.JOIN_FAILED), felt.played)
        assertEquals(before, devices())
    }

    @Test
    fun aDesktopCanEnterACodeWithoutACamera() = runOnMainClock {
        val code = runBlocking { OnboardingAgent(clock).newDeviceCode().first() }
        val before = devices()
        scanning(BarePlatform())
        onNodeWithText("Scan your other device's code").assertDoesNotExist()
        onNode(hasSetTextAction()).performTextInput(code)
        onNodeWithText("Link").performClick()
        waitForIdle()

        onAllNodesWithText("Link").onLast().performClick()
        waitForIdle()

        onNodeWithText("Your other device is linked").assertExists()
        assertEquals(before + 1, devices())
    }

    @Test
    fun anUnavailableCameraFallsBackToTheCodeField() = runOnMainClock {
        scanning(ViewfinderPlatform(null))

        onNode(hasSetTextAction()).assertExists()
        onNodeWithText("Scan your other device's code").assertDoesNotExist()
    }
}
