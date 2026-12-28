package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasProgressBarRangeInfo
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTilesShown
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.RoomId
import app.fresence.protocol.DefaultAnimationLimit
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.onboarding.sample.DemoScenario
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.status.StatusState
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalZone
import app.fresence.uikit.PROBE_STEP_MS
import app.fresence.uikit.framesRequested
import app.fresence.uikit.rememberMinute
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private const val SETTLE_MS = 1_500L
private const val WINDOW_MS = 2_000L
private const val LONGEST_CYCLE_MS = 1_000L
private const val SECONDS_WATCHED = 3
private const val TICK_MOVE_MS = 100
private val endlessMark = hasProgressBarRangeInfo(ProgressBarRangeInfo.Indeterminate)

@OptIn(ExperimentalTestApi::class)
class RoomRestFramesTest : MainClockTest() {
    private val clock = DemoClock()
    private val time = mutableStateOf(clock.now())

    private fun ComposeUiTest.demoRoom(scenario: DemoScenario = DemoScenario.REGULAR, tilesShown: Boolean = true, room: RoomId? = null) {
        mainClock.autoAdvance = false
        val agent = SampleAgent(clock, scenario.model(clock.now()))
        val source = object : Agent by agent {}
        setContent {
            val scope = rememberCoroutineScope()
            MaterialTheme {
                WithRunner {
                    val rooms = remember { closing(RoomsState(source, clock, awaitedJoin = AwaitedJoin())).also { state -> room?.let(state::select) } }
                    val zone = LocalZone.current
                    val status = remember { closing(StatusState(source, clock, zone)) }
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
        demoRoom()
        assertTrue(framesRequested(WINDOW_MS) > 0, "the wavy progress bar of the playing track does not move")
    }

    @Test
    fun aRegularRoomRequestsNoFramePastTheAnimationLimit() = runOnMainClock {
        demoRoom()
        mainClock.advanceTimeBy(DefaultAnimationLimit.inWholeMilliseconds + LONGEST_CYCLE_MS)
        assertEquals(0, framesRequested(WINDOW_MS))
    }

    private fun ComposeUiTest.assertRestsBetweenTicks(scenario: DemoScenario, room: RoomId? = null) {
        demoRoom(scenario, room = room)
        mainClock.advanceTimeBy(DefaultAnimationLimit.inWholeMilliseconds + LONGEST_CYCLE_MS)
        val moved = List(SECONDS_WATCHED) {
            clock.advance(1.seconds)
            time.value = clock.now()
            framesRequested(1.seconds.inWholeMilliseconds) * PROBE_STEP_MS
        }
        assertTrue(moved.all { it <= TICK_MOVE_MS }, "ms of every second the room asks for frames: $moved")
    }

    @Test
    fun aRegularRoomPastTheAnimationLimitRestsBetweenTheTicksOfTheClock() = runOnMainClock { assertRestsBetweenTicks(DemoScenario.REGULAR) }

    @Test
    fun aHeavyRoomPastTheAnimationLimitRestsBetweenTheTicksOfTheClock() = runOnMainClock { assertRestsBetweenTicks(DemoScenario.EDGE) }

    @Test
    fun aRoomWhereAFriendsCardStaysUnopenedRestsPastTheAnimationLimit() = runOnMainClock {
        assertRestsBetweenTicks(DemoScenario.EDGE, Sample.bookClub)
        onNodeWithText("Opening their card").assertExists()
        onNode(endlessMark).assertDoesNotExist()
    }

    @Test
    fun theMarkOfAnOpeningCardShowsAtFirst() = runOnMainClock {
        demoRoom(DemoScenario.EDGE, room = Sample.bookClub)
        onNode(endlessMark).assertExists()
    }

    @Test
    fun aHiddenRoomWithAnOpeningCardRequestsNoFrame() = runOnMainClock {
        demoRoom(DemoScenario.EDGE, tilesShown = false, room = Sample.bookClub)
        assertEquals(0, framesRequested(WINDOW_MS))
    }

    @Test
    fun aRegularRoomCoveredByAFullScreenPageRequestsNoFrame() = runOnMainClock {
        demoRoom(tilesShown = false)
        assertEquals(0, framesRequested(WINDOW_MS))
    }
}
