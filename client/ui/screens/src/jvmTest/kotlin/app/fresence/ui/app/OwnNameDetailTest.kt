package app.fresence.ui.app

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import app.fresence.demo.DemoClock
import app.fresence.demo.OnboardingAgent
import app.fresence.uikit.ChevronTurn
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class OwnNameDetailTest : MainClockTest() {
    @Test
    fun spaceAndEnterKeysInTheOwnNameFieldDoNotCollapseTheOpenCardDetail() = runEagerOnMainClock {
        val agent = OnboardingAgent(DemoClock())
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            TestShell(state, BarePlatform(), actions, computer = false)
        }
        waitUntil(timeoutMillis = UI_WAIT_MS) { agent.model.value.me != null && showsDescription("Change name") }
        fun turn() = onAllNodesWithContentDescription("Details").fetchSemanticsNodes().map { it.config.getOrNull(ChevronTurn)!!.invoke() }
        val open = turn()
        onNodeWithTag("own_name").performClick()
        for (key in listOf(Key.Spacebar, Key.Spacebar, Key.Enter)) {
            onNodeWithTag("own_name_field").performKeyInput { pressKey(key) }
            waitForIdle()
            assertEquals(open, turn(), "the card detail changed after $key in the own name field")
        }
    }
}
