package app.fresence.ui.rooms

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.status.StatusState
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import kotlin.test.Test
import kotlin.test.assertEquals

@OptIn(ExperimentalTestApi::class)
class RoomPanelClosesOnLeaveTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val rooms by lazy { closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin())) }
    private val page by lazy { closing(RoomPageState(agent, Sample.friends, clock)) }
    private var closes = 0

    private fun ComposeUiTest.desktop() {
        setContent {
            MaterialTheme {
                val actions = rememberCoroutineScope()
                val runner = rememberRunner(actions)
                val zone = LocalZone.current
                val status = remember { closing(StatusState(agent, clock, zone)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(
                    now,
                    LocalRunner provides runner,
                    LocalMinute provides rememberMinute(now),
                    LocalTileMotion provides false,
                    LocalSeenMedia provides MemorySeenMedia(),
                ) {
                    MediaScreenLayout {
                        RoomsWithPanel(
                            rooms, page, BarePlatform(), onSettings = {}, onRoomPage = {}, status = status, onEditCard = {},
                            onClosePage = { closes++ }, onUpdate = {}, layout = LayoutClass.DESKTOP,
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun leavingTheRoomFromTheSidepanelClosesThePanel() = runSkikoOnMainClock {
        desktop()
        assertEquals(0, closes, "the panel stays while the room is there")

        page.leave()
        waitForIdle()

        assertEquals(1, closes, "the panel of a room the account left is closed")
    }
}
