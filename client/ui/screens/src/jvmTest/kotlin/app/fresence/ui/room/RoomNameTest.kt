package app.fresence.ui.room

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.remember
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.pressKey
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.RoomName
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.rooms.RoomPageScreen
import app.fresence.ui.rooms.RoomPageState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

@OptIn(ExperimentalTestApi::class)
class RoomNameTest : MainClockTest() {
    private lateinit var agent: SampleAgent
    private lateinit var state: RoomPageState

    private fun ComposeUiTest.renaming() {
        val clock = DemoClock()
        val model = sampleModel(clock.now())
        val room = model.rooms.first().copy(name = RoomName("Ka"))
        agent = SampleAgent(clock, model.copy(rooms = listOf(room)))
        setContent {
            state = remember { closing(RoomPageState(agent, room.id, clock)).also { it.startRename() } }
            MaterialTheme {
                WithRunner {
                    TileTime(clock.now()) { RoomPageScreen(state, BarePlatform(), onBack = {}) }
                }
            }
        }
        waitForIdle()
        onNode(hasSetTextAction()).assertIsFocused()
    }

    private fun name() = agent.model.value.rooms.single().name.value

    @Test
    fun enterSavesTheNameTypedRightAfterOpening() = runOnMainClock {
        renaming()
        onNode(hasSetTextAction()).performTextInput("Kafe")
        onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Enter) }
        waitForIdle()
        assertEquals("Kafe", name())
        assertFalse(state.ui.renaming)
    }

    @Test
    fun escapeKeepsTheOldRoomName() = runOnMainClock {
        renaming()
        onNode(hasSetTextAction()).performTextInput("Kafe")
        onNode(hasSetTextAction()).performKeyInput { pressKey(Key.Escape) }
        waitForIdle()
        assertFalse(state.ui.renaming)
        assertEquals("Ka", name())
        onNodeWithText("Ka").assertExists()
    }

    @Test
    fun aTouchOutsideSavesTheRoomNameAndDoesNotReachWhatIsUnderIt() = runOnMainClock {
        renaming()
        onNode(hasSetTextAction()).performTextInput("Kafe")
        onNodeWithText("Mute").performClick()
        waitForIdle()
        assertEquals("Kafe", name())
        assertFalse(state.ui.page!!.muted)
    }

    @Test
    fun theCheckMarkSavesTheRoomName() = runOnMainClock {
        renaming()
        onNode(hasSetTextAction()).performTextInput("Kafe")
        onNodeWithContentDescription("Done").performClick()
        waitForIdle()
        assertEquals("Kafe", name())
        assertFalse(state.ui.renaming)
    }
}
