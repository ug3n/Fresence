package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.RoomView
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.model.PersonUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.ui.rooms.RoomsState
import app.fresence.ui.rooms.roomUi
import app.fresence.ui.status.StatusState
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private val Now = Instant.parse("2026-10-12T12:00:00Z")
private const val SETTLE_MS = 600L
private val WIDE_WINDOW = 2000.dp
private val ROOM_HEIGHT = 700.dp

@OptIn(ExperimentalTestApi::class)
class RoomScreenStateTest : MainClockTest() {
    private val clock = DemoClock(Now)
    private val base = sampleModel(Now)
    private val first = base.rooms.first()
    private val second = first.copy(id = Sample.weekend)
    private val rooms = listOf(first, second)
    private val model = base.copy(rooms = rooms, cards = rooms.associate { it.id to base.cards.getValue(first.id) })
    private val agent = SampleAgent(clock, model)
    private lateinit var home: RoomsState
    private val selected get() = home.ui.current

    private fun ComposeUiTest.show(width: Dp = 400.dp) = setContent {
        MaterialTheme {
            val actions = rememberCoroutineScope()
            val runner = rememberRunner(actions)
            home = remember { closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin())) }
            val zone = LocalZone.current
            val status = remember { closing(StatusState(agent, clock, zone)) }
            val now = remember { mutableStateOf(Now) }
            TileTime(now, LocalRunner provides runner, LocalMinute provides rememberMinute(now), LocalTileMotion provides false) {
                Box(Modifier.size(width, ROOM_HEIGHT)) {
                    RoomsScreen(home, CountingPlatform(), onSettings = {}, onRoomPage = {}, status = status, onEditCard = {}, onUpdate = {})
                }
            }
        }
    }

    private fun ComposeUiTest.firstFriendTop(room: RoomView) =
        onAllNodesWithText(roomUi(model, room.id, Now)!!.cards.filterIsInstance<PersonUi>().first { !it.me }.card.name.value)
            .onFirst().fetchSemanticsNode().boundsInRoot.top

    private fun ComposeUiTest.firstFriendLeft(room: RoomView) =
        onAllNodesWithText(roomUi(model, room.id, Now)!!.cards.filterIsInstance<PersonUi>().first { !it.me }.card.name.value)
            .onFirst().fetchSemanticsNode().boundsInRoot.left

    private fun ComposeUiTest.settle() {
        waitForIdle()
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    @Test
    fun aRoomOpensAtTheTopAfterTheOneBeforeItWasScrolled() = runOnMainClock {
        show()
        settle()
        val resting = firstFriendTop(first)
        onAllNodes(hasScrollAction()).onFirst().performTouchInput { swipeUp() }
        settle()
        val scrolled = firstFriendTop(first)
        assertNotEquals(resting, scrolled)

        onRoot().performKeyInput {
            keyDown(Key.CtrlLeft)
            pressKey(Key.PageDown)
            keyUp(Key.CtrlLeft)
        }
        settle()

        assertEquals(second.id, selected)
        assertTrue(firstFriendTop(second) > scrolled, "the second room opens scrolled like the first one")
    }

    @Test
    fun theRoomStaysCenteredInAWindowWiderThanItsMaxWidth() = runSkikoOnMainClock(size = Size(WIDE_WINDOW.value, ROOM_HEIGHT.value)) {
        show(width = WIDE_WINDOW)
        settle()

        assertTrue(firstFriendLeft(first) > (WIDE_WINDOW.value - 1232f) / 2)
    }
}
