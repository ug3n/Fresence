package app.fresence.ui.rooms

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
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
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.rememberMinute
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.traceFrames
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

private const val COLUMN = 1200f
private const val NAME_IN_COLUMN = 80f
private const val HEIGHT = 900f
private const val FULL_HD = 1920f
private const val WIDE = 2560f
private const val PANEL_FRAMES = 60

@OptIn(ExperimentalTestApi::class)
class HomeColumnTest : MainClockTest() {
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val rooms by lazy { closing(RoomsState(agent, clock, awaitedJoin = AwaitedJoin())) }
    private val page by lazy { closing(RoomPageState(agent, Sample.friends, clock)) }
    private var panel by mutableStateOf(false)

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
                            rooms, page.takeIf { panel }, BarePlatform(), onSettings = {}, onRoomPage = {}, status = status, onEditCard = {},
                            onClosePage = {}, onUpdate = {}, layout = LayoutClass.DESKTOP,
                        )
                    }
                }
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.cardLeft() = onAllNodesWithText("Nika").onFirst().fetchSemanticsNode().boundsInRoot.left

    private fun ComposeUiTest.toggled(open: Boolean): List<Float> {
        mainClock.autoAdvance = false
        val trace = traceFrames(PANEL_FRAMES, probes = mapOf("card" to { cardLeft() })) { frame -> if (frame == 0) panel = open }
        mainClock.autoAdvance = true
        waitForIdle()
        return trace.series.getValue("card")
    }

    @Test
    fun theColumnIsCenteredInAFullHdWindow() = centered(FULL_HD)

    @Test
    fun theColumnIsCenteredInAWideWindow() = centered(WIDE)

    private fun centered(window: Float) = runSkikoOnMainClock(size = Size(window, HEIGHT)) {
        desktop()

        assertEquals((window - COLUMN) / 2 + NAME_IN_COLUMN, cardLeft(), 1f)
    }

    @Test
    fun theCardsGlideBesideTheSidePanelInAFullHdWindow() = glides(FULL_HD)

    @Test
    fun theCardsGlideBesideTheSidePanelInAWideWindow() = glides(WIDE)

    private fun glides(window: Float) = runSkikoOnMainClock(size = Size(window, HEIGHT)) {
        desktop()
        for (open in listOf(true, false)) {
            val path = toggled(open)

            assertNull(jumpProblem("card", path.zipWithNext { a, b -> abs(b - a) }))
        }
    }
}
