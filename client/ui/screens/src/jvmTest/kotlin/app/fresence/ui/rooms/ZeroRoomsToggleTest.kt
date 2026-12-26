package app.fresence.ui.rooms

import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.getUnclippedBoundsInRoot
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import app.fresence.card.media.MediaScreenLayout
import app.fresence.card.motion.LocalTileMotion
import app.fresence.demo.DemoClock
import app.fresence.model.Connection
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.connection.ConnectionPanelHost
import app.fresence.ui.connection.ConnectionState
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.status.StatusState
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalZone
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.update
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration

@OptIn(ExperimentalTestApi::class)
class ZeroRoomsToggleTest : MainClockTest() {
    private val clock = DemoClock()
    private val stage = RoomlessStage(clock).apply {
        state.update { it.copy(connection = Connection.Connected, config = it.config.copy(samples_gone = false)) }
    }
    private val scope = CoroutineScope(Dispatchers.Unconfined)
    private val host by lazy { ConnectionPanelHost(closing(ConnectionState(stage, clock, grace = Duration.ZERO))) }
    private val state by lazy { closing(RoomsState(stage, clock, awaitedJoin = AwaitedJoin())) }

    private fun ComposeUiTest.home() {
        setContent {
            MaterialTheme {
                val actions = rememberCoroutineScope()
                val runner = rememberRunner(actions)
                val zone = LocalZone.current
                val status = remember { closing(StatusState(stage, clock, zone)) }
                val now = remember { mutableStateOf(clock.now()) }
                TileTime(
                    now,
                    LocalRunner provides runner,
                    LocalMinute provides rememberMinute(now),
                    LocalTileMotion provides false,
                    LocalSeenMedia provides MemorySeenMedia(),
                ) {
                    MediaScreenLayout(Modifier.size(PhoneWidth, PhoneHeight)) {
                        RoomsScreen(state, BarePlatform(), onSettings = {}, onRoomPage = {}, status = status, onEditCard = {}, onUpdate = {}, connection = host)
                    }
                }
            }
        }
        waitForIdle()
    }

    @Test
    fun theHomeWithNoRoomsOpensAtTheOwnCardHeaderInAShortWindow() = runSkikoOnMainClock(size = Size(900f, 560f)) {
        val mine = sampleModel(clock.now()).cards.values.firstNotNullOf { it[Sample.me] }
        stage.state.update { it.copy(cards = mapOf(Sample.friends to mapOf(Sample.me to mine))) }
        setContent {
            val actions = rememberCoroutineScope()
            val app = remember { AppState(stage, "test", actions) {} }
            TestShell(app, BarePlatform(), actions, computer = true, clock = clock)
        }
        waitForIdle()
        val header = onAllNodesWithText(Sample.ME_NAME).onFirst()
        assertEquals(header.getUnclippedBoundsInRoot(), header.getBoundsInRoot())
    }

    private class Frame(val card: DpRect, val shown: DpRect, val chevronBottom: Float, val sampleTop: Float)

    private fun ComposeUiTest.toggleFrames(): List<Frame> {
        val chevron = onAllNodesWithContentDescription("Details").onFirst()
        val cardId = checkNotNull(chevron.fetchSemanticsNode().parent).id
        val card = onNode(SemanticsMatcher("own card") { it.id == cardId })
        val sample = { onAllNodesWithText("Example friend").onFirst().getUnclippedBoundsInRoot().top.value }
        mainClock.autoAdvance = false
        chevron.performClick()
        return List(TOGGLE_FRAMES) {
            mainClock.advanceTimeByFrame()
            Frame(card.getUnclippedBoundsInRoot(), card.getBoundsInRoot(), chevron.getUnclippedBoundsInRoot().bottom.value, sample())
        }
    }

    private fun gaps(frames: List<Frame>) = frames.map { it.sampleTop - it.chevronBottom }

    @Test
    fun theSamplesMoveInStepWithTheOwnCardWhenItCloses() = runOnMainClock {
        home()
        val gaps = gaps(toggleFrames())
        assertTrue(gaps.all { abs(it - gaps.last()) <= 0.5f }, "the gap between the own card and the first sample went through $gaps")
    }

    @Test
    fun theSamplesMoveInStepWithTheOwnCardWhenItOpens() = runOnMainClock {
        home()
        toggleFrames()
        mainClock.autoAdvance = true
        waitForIdle()
        val gaps = gaps(toggleFrames())
        assertTrue(gaps.all { abs(it - gaps.last()) <= 0.5f }, "the gap between the own card and the first sample went through $gaps")
    }

    @Test
    fun theOwnCardIsNeverCutWhileItOpens() = runOnMainClock {
        home()
        toggleFrames()
        mainClock.autoAdvance = true
        waitForIdle()
        val cut = toggleFrames().map { it.card.bottom.value - it.shown.bottom.value }
        assertTrue(cut.all { it <= 0.5f }, "the bottom of the own card was cut by $cut")
    }
}

private const val TOGGLE_FRAMES = 40
private val PhoneWidth = 400.dp
private val PhoneHeight = 860.dp
