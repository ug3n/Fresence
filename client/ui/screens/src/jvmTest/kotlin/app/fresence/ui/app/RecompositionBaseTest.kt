package app.fresence.ui.app

import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.ui.editor.GRID_TILE_TAG
import app.fresence.ui.model.MediaTarget
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.Recompositions
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlin.test.Test
import kotlin.test.assertTrue

private const val SETTLE_MS = 1_500L
private const val FRAME_MS = 16L
private const val MOVES = 12

@OptIn(ExperimentalTestApi::class)
class RecompositionBaseTest : MainClockTest() {
    private val watches = MutableSharedFlow<MediaTarget>(extraBufferCapacity = 1)
    private val editRequests = Channel<Unit>(Channel.CONFLATED)
    private val counts = Recompositions()

    private fun ComposeUiTest.shell(agent: Agent) {
        val clock = DemoClock()
        mainClock.autoAdvance = false
        setContent {
            val actions = rememberCoroutineScope()
            val state = remember { AppState(agent, "test", actions) {} }
            counts.Observe()
            TestShell(state, BarePlatform(), actions, computer = false, clock = clock, mediaWatches = watches, editCards = editRequests.receiveAsFlow())
        }
        mainClock.advanceTimeBy(SETTLE_MS)
    }

    private fun ComposeUiTest.measure(label: String, file: String, gesture: () -> Unit) {
        counts.start()
        gesture()
        mainClock.advanceTimeBy(SETTLE_MS)
        counts.stop()
        counts.report(label, file)
        assertTrue(counts.passes > 0, "the gesture $label recomposed nothing; the probe or the gesture is dead")
    }

    @Test
    fun settingsOpen() = runSkikoOnMainClock {
        shell(SampleAgent(DemoClock()))
        measure("settings open", "settings-open.txt") { onNodeWithContentDescription("Settings").performClick() }
    }

    @Test
    fun roomSwitch() = runSkikoOnMainClock {
        shell(SampleAgent(DemoClock()))
        measure("room switch", "room-switch.txt") {
            onAllNodesWithText("Friends").onFirst().performMouseInput {
                moveTo(center)
                scroll(1f)
            }
        }
    }

    @Test
    fun personCardOpen() = runSkikoOnMainClock {
        shell(SampleAgent(DemoClock()))
        measure("person card open", "person-card-open.txt") { onAllNodesWithText("Maya").onFirst().performClick() }
    }

    @Test
    fun viewerOpen() = runSkikoOnMainClock {
        val agent = SampleAgent(DemoClock())
        shell(agent)
        val item = agent.model.value.media.items.getValue(Sample.friends).first { it.owner == Sample.maya }
        measure("viewer open", "viewer-open.txt") { check(watches.tryEmit(MediaTarget(Sample.friends, item.owner, item.ref.id))) }
    }

    @Test
    fun editorDrag() = runSkikoOnMainClock {
        shell(SampleAgent(DemoClock()))
        editRequests.trySend(Unit)
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("All rooms").assertExists()
        measure("editor drag", "editor-drag.txt") {
            val start = onAllNodes(hasTestTag(GRID_TILE_TAG)).fetchSemanticsNodes().first().boundsInRoot.center
            onRoot().performTouchInput { down(start) }
            mainClock.advanceTimeBy(800)
            repeat(MOVES) { step ->
                onRoot().performTouchInput { moveTo(start + Offset(step * 8f, step * 6f)) }
                mainClock.advanceTimeBy(FRAME_MS)
            }
            onRoot().performTouchInput { up() }
        }
    }
}
