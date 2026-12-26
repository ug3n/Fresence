@file:OptIn(ExperimentalTestApi::class, ExperimentalComposeUiApi::class)

package app.fresence.ui.onboarding

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.asAwtTransferable
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.REASON_PROVISION_EXPIRED
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Runner
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import java.awt.datatransfer.DataFlavor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private class KeptClipboard : Clipboard {
    private var entry: ClipEntry? = null

    val text get() = entry?.asAwtTransferable?.getTransferData(DataFlavor.stringFlavor)

    override val nativeClipboard: NativeClipboard get() = error("only the shared entry is written")

    override suspend fun getClipEntry(): ClipEntry? = entry

    override suspend fun setClipEntry(clipEntry: ClipEntry?) {
        entry = clipEntry
    }
}

class LinkShowActionsTest {
    @Test
    fun copyingTheNewDeviceCodeTurnsItsIconIntoACheckInsteadOfACopiedPill() = runSkikoOnMainClock {
        lateinit var runner: Runner
        setContent {
            val state = remember { closing(NewShowState(OnboardingAgent(DemoClock()))) }
            CompositionLocalProvider(LocalClipboard provides KeptClipboard()) {
                MaterialTheme {
                    WithRunner {
                        runner = LocalRunner.current
                        NewShowScreen(state, computer = true, onBack = {}, done = {})
                    }
                }
            }
        }
        waitUntil { onAllNodesWithContentDescription("Copy code").fetchSemanticsNodes().isNotEmpty() }

        onNodeWithContentDescription("Copy code").performClick()
        waitUntil { onAllNodesWithContentDescription("Copied").fetchSemanticsNodes().isNotEmpty() }

        assertNull(runner.notices.shown)
    }

    @Test
    fun copyTheCodeCopiesTheShownOneAndNewCodeAsksForAnother() = runSkikoOnMainClock {
        val expired = CompletableDeferred<Unit>()
        var asked = 0
        val agent = object : Agent by OnboardingAgent(DemoClock()) {
            override fun newDeviceCode(): Flow<String> = flow {
                emit("code-${++asked}")
                expired.await()
                if (asked == 1) throw ClientError.InvalidCode(REASON_PROVISION_EXPIRED)
                kotlinx.coroutines.awaitCancellation()
            }
        }
        val clipboard = KeptClipboard()
        setContent {
            val state = remember { closing(NewShowState(agent)) }
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                MaterialTheme { WithRunner { NewShowScreen(state, computer = true, onBack = {}, done = {}) } }
            }
        }
        waitForIdle()

        onNodeWithContentDescription("Copy code").performClick()
        waitForIdle()
        assertEquals("code-1", clipboard.text)

        expired.complete(Unit)
        waitUntil { onAllNodesWithText("New code").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText("New code").performClick()
        waitForIdle()
        assertEquals(2, asked)

        waitUntil { onAllNodesWithContentDescription("Copy code").fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription("Copy code").performClick()
        waitForIdle()
        assertEquals("code-2", clipboard.text)
    }

    @Test
    fun aComputerWithTheAccountGivesItsCodeToAPhoneWithoutACamera() = copiesTheAccountCode(computer = true)

    @Test
    fun aPhoneWithTheAccountGivesItsCodeToADeviceWithoutACamera() = copiesTheAccountCode(computer = false)

    private fun copiesTheAccountCode(computer: Boolean) = runSkikoOnMainClock {
        val clipboard = KeptClipboard()
        setContent {
            CompositionLocalProvider(LocalClipboard provides clipboard) {
                MaterialTheme {
                    WithRunner {
                        AccountShowFrame(AccountShowUi.Showing("code-1"), computer, onClose = {}, onRetry = {}, confirm = {}, done = {})
                    }
                }
            }
        }
        waitForIdle()

        onNodeWithContentDescription("Copy code").performClick()
        waitForIdle()

        assertEquals("code-1", clipboard.text)
    }
}
