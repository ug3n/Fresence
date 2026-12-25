package app.fresence.ui.app

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.avatar.initial
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.uikit.framesRequested
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class SheetIdleTest : MainClockTest() {
    @Test
    fun theRestingSampleRoomRequestsNoAnimationFramesAfterTheLimit() = runOnMainClock {
        val clock = DemoClock()
        val initial = sampleModel(clock.now()).let { it.copy(rooms = it.rooms.filter { room -> room.id == Sample.friends }) }
        val agent = SampleAgent(clock, initial)
        mainClock.autoAdvance = false
        setContent {
            val scope = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", scope) {} }
            TestShell(state, object : BarePlatform() {}, scope, computer = false, clock = clock)
        }
        mainClock.advanceTimeBy(30_000)
        assertEquals(0, framesRequested(5_000), "the room still requests animation frames at rest")
    }
}
