package app.fresence.ui.settings

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runOnMainClock
import kotlin.test.Test

private const val ABOUT = "About Fresence"

private object TallSettingsPlatform : BarePlatform() {
    @Composable
    override fun DeviceSettings(title: String) {
        Spacer(Modifier.height(3000.dp))
    }
}

@OptIn(ExperimentalTestApi::class)
class SettingsScrollTest : MainClockTest() {
    private fun ComposeUiTest.showMain() {
        val clock = DemoClock()
        val agent = SampleAgent(clock)
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, TallSettingsPlatform, actions, computer = false, clock = clock)
        }
        waitForIdle()
    }

    private fun ComposeUiTest.openSettingsAtBottom() {
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText(ABOUT).performScrollTo()
        waitForIdle()
    }

    private fun ComposeUiTest.back() {
        onNodeWithContentDescription("Back").performClick()
        waitForIdle()
    }

    @Test
    fun settingsKeepScrollAfterReturningFromSubscreen() = runOnMainClock {
        showMain()
        openSettingsAtBottom()
        onNodeWithText(ABOUT).performClick()
        waitForIdle()
        back()
        onNodeWithText(ABOUT).assertIsDisplayed()
    }

    @Test
    fun settingsOpenAtTopAfterLeavingToRoom() = runOnMainClock {
        showMain()
        openSettingsAtBottom()
        back()
        onNodeWithContentDescription("Settings").performClick()
        waitForIdle()
        onNodeWithText(ABOUT).assertIsNotDisplayed()
    }
}
