package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTilesShown
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.protocol.DefaultAnimationLimit
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.onboarding.sample.regularModel
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.status.StatusState
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalZone
import app.fresence.uikit.framesRequested
import app.fresence.uikit.rememberMinute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SETTLE_MS = 1_500L
private const val WINDOW_MS = 2_000L
private const val LONGEST_CYCLE_MS = 1_000L

@OptIn(ExperimentalTestApi::class)
class RoomRestFramesTest : MainClockTest() {
    private fun ComposeUiTest.regularRoom(tilesShown: Boolean = true) {
        mainClock.autoAdvance = false
        val clock = DemoClock()
        val agent = SampleAgent(clock, regularModel(clock.now()))
        val source = object : Agent by agent {}
        setContent {
            val scope = rememberCoroutineScope()
            MaterialTheme {
                WithRunner {
                    val rooms = remember { closing(RoomsState(source, clock, awaitedJoin = AwaitedJoin())) }
                    val zone = LocalZone.current
                    val status = remember { closing(StatusState(source, clock, zone)) }
                    val time = remember { mutableStateOf(clock.now()) }
                    val shown = remember(tilesShown) { mutableStateOf(tilesShown) }
                    CompositionLocalProvider(LocalTilesShown provides shown) {
                        TileTime(time, LocalMinute provides rememberMinute(time)) {
                            Box(Modifier.size(360.dp, 760.dp)) {
                                RoomsScreen(rooms, CountingPlatform(), onSettings = {}, onRoomPage = {}, status = status, onEditCard = {}, onUpdate = {})
                            }
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    @Test
    fun aRegularRoomWithAPlayingTrackMovesItsProgressBarAtFirst() = runOnMainClock {
        regularRoom()
        assertTrue(framesRequested(WINDOW_MS) > 0, "the wavy progress bar of the playing track does not move")
    }

    @Test
    fun aRegularRoomRequestsNoFramePastTheAnimationLimit() = runOnMainClock {
        regularRoom()
        mainClock.advanceTimeBy(DefaultAnimationLimit.inWholeMilliseconds + LONGEST_CYCLE_MS)
        assertEquals(0, framesRequested(WINDOW_MS))
    }

    @Test
    fun aRegularRoomCoveredByAFullScreenPageRequestsNoFrame() = runOnMainClock {
        regularRoom(tilesShown = false)
        assertEquals(0, framesRequested(WINDOW_MS))
    }
}
