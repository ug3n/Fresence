package app.fresence.ui.rooms

import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.app.showsText
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RoomPageOfflineTest : MainClockTest() {
    @Test
    fun renameOfflineKeepsTheInputAndRetries() = runSkikoOnMainClock {
        val clock = DemoClock()
        val sample = SampleAgent(clock, sampleModel(clock.now()))
        var renames = 0
        val agent = object : Agent by sample {
            override suspend fun setRoomName(room: RoomId, name: String) {
                if (renames++ == 0) throw ClientError.Offline
                sample.setRoomName(room, name)
            }
        }
        val state = closing(RoomPageState(agent, Sample.friends, clock))
        setContent {
            WithRunner {
                TileTime(clock.now()) { RoomPageScreen(state, BarePlatform(), onBack = {}) }
            }
        }

        onNodeWithContentDescription("Room name").performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextReplacement("Lisbon trip")
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Done").performClick()

        waitUntil(timeoutMillis = UI_WAIT_MS) {
            mainClock.advanceTimeByFrame()
            showsText("Retry")
        }
        assertTrue(showsText("No connection to the server"))
        onNodeWithText("Lisbon trip").assertExists()
        assertEquals("Friends", state.ui.page!!.name)

        onNodeWithText("Retry").performSemanticsAction(androidx.compose.ui.semantics.SemanticsActions.OnClick)
        waitUntil(timeoutMillis = UI_WAIT_MS) {
            mainClock.advanceTimeByFrame()
            state.ui.page!!.name == "Lisbon trip" && !state.ui.renaming
        }
        assertEquals(2, renames)
    }

    @Test
    fun retryUnderTheRoomNameKeepsTheFieldOffline() = runSkikoOnMainClock {
        val clock = DemoClock()
        val sample = SampleAgent(clock, sampleModel(clock.now()))
        var renames = 0
        var online = false
        val agent = object : Agent by sample {
            override suspend fun setRoomName(room: RoomId, name: String) {
                renames++
                if (!online) throw ClientError.Offline
                sample.setRoomName(room, name)
            }
        }
        val state = closing(RoomPageState(agent, Sample.friends, clock))
        setContent {
            WithRunner {
                TileTime(clock.now()) { RoomPageScreen(state, BarePlatform(), onBack = {}) }
            }
        }

        onNodeWithContentDescription("Room name").performClick()
        waitForIdle()
        onNode(hasSetTextAction()).performTextReplacement("Lisbon trip")
        waitForIdle()
        mainClock.autoAdvance = false
        onNodeWithContentDescription("Done").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) {
            mainClock.advanceTimeByFrame()
            showsText("Retry")
        }

        onNodeWithText("Retry").performClick()
        repeat(RETRY_FRAMES) { mainClock.advanceTimeByFrame() }
        assertTrue(state.ui.renaming)
        onNodeWithText("Lisbon trip").assertExists()
        assertEquals(2, renames)
        assertTrue(showsText("Retry"))
        assertTrue(showsText("No connection to the server"))

        online = true
        onNodeWithText("Retry").performClick()
        waitUntil(timeoutMillis = UI_WAIT_MS) {
            mainClock.advanceTimeByFrame()
            state.ui.page!!.name == "Lisbon trip" && !state.ui.renaming
        }
        assertEquals(3, renames)
    }
}

private const val RETRY_FRAMES = 20
