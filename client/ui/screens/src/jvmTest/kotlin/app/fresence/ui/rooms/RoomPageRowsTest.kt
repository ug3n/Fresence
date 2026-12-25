package app.fresence.ui.rooms

import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.getBoundsInRoot
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onRoot
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.uikit.captureToImage
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

@OptIn(ExperimentalTestApi::class)
class RoomPageRowsTest : MainClockTest() {
    private fun ComposeUiTest.adminPage(panel: Boolean = false): Pair<RoomPageState, SampleAgent> {
        val clock = DemoClock()
        val agent = SampleAgent(clock, sampleModel(clock.now()))
        val state = closing(RoomPageState(agent, Sample.friends, clock))
        setContent {
            WithRunner {
                TileTime(clock.now()) {
                    if (panel) RoomPagePanel(state, BarePlatform(), onBack = {}) else RoomPageScreen(state, BarePlatform(), onBack = {})
                }
            }
        }
        return state to agent
    }

    private fun ComposeUiTest.contentBottom(): Float {
        val column = onRoot().captureToImage().toPixelMap(startX = TALL_WINDOW.width.toInt() / 2, startY = 0, width = 1, height = BUTTON_TOP)
        val page = column[0, 0]
        return (BUTTON_TOP - 1 downTo 0).first { abs(column[0, it].red - page.red) > TINT || abs(column[0, it].blue - page.blue) > TINT }.toFloat()
    }

    private fun ComposeUiTest.followTop(change: () -> Unit): List<Float> {
        mainClock.autoAdvance = true
        waitForIdle()
        mainClock.autoAdvance = false
        val tops = mutableListOf(contentBottom())
        change()
        repeat(FRAMES) {
            mainClock.advanceTimeByFrame()
            tops += contentBottom()
        }
        return tops
    }

    private fun ComposeUiTest.followButton(change: () -> Unit): List<Float> {
        mainClock.autoAdvance = true
        waitForIdle()
        mainClock.autoAdvance = false
        fun top() = onAllNodes(hasClickAction()).onLast().getBoundsInRoot().top.value
        val tops = mutableListOf(top())
        change()
        repeat(FRAMES) {
            mainClock.advanceTimeByFrame()
            tops += top()
        }
        return tops
    }

    private fun assertMovesOverFrames(tops: List<Float>) {
        val shift = abs(tops.last() - tops.first())
        assertTrue(shift > MIN_SHIFT, "the row did not move: $tops")
        val steps = tops.zipWithNext { a, b -> abs(b - a) }
        assertTrue(steps.max() < shift * WHOLE_SHIFT_IN_ONE_FRAME, "the rows below jumped $shift px in one frame: $tops")
        assertTrue(steps.count { it > 0f } >= MIN_MOVING_FRAMES, "the rows below moved in under $MIN_MOVING_FRAMES frames: $tops")
    }

    @Test
    fun aRemovedMemberLeavesTheListWithoutTheRowsBelowJumping() = runSkikoOnMainClock(size = TALL_WINDOW) {
        val (state, _) = adminPage()
        val tops = followTop {
            state.askRemove(Sample.jonas)
            state.confirmRemove()
        }
        assertMovesOverFrames(tops)
    }

    @Test
    fun aRevokedInviteLeavesTheListWithoutTheRowsBelowJumping() = runSkikoOnMainClock(size = TALL_WINDOW) {
        val (state, _) = adminPage()
        val seq = checkNotNull(state.ui.page).invites.first().seq
        val tops = followTop { state.revoke(seq) }
        assertMovesOverFrames(tops)
    }

    @Test
    fun theInviteButtonUnderThePanelListFollowsARevokedInviteInsteadOfSnapping() = runSkikoOnMainClock(size = Size(PANEL_WIDTH, 1400f)) {
        val (state, _) = adminPage(panel = true)
        val seq = checkNotNull(state.ui.page).invites.last().seq
        val tops = followButton { state.revoke(seq) }
        assertMovesOverFrames(tops)
    }

    private companion object {
        const val PANEL_WIDTH = 480f
        val TALL_WINDOW = Size(PHONE_WIDTH, 1400f)
        const val PHONE_WIDTH = 390f
        const val BUTTON_TOP = 1300
        const val TINT = 0.005f
        const val FRAMES = 60
        const val MIN_SHIFT = 20f
        const val WHOLE_SHIFT_IN_ONE_FRAME = 0.7f
        const val MIN_MOVING_FRAMES = 4
    }
}
