@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.jumpProblem
import kotlinx.coroutines.runBlocking
import kotlin.math.absoluteValue
import kotlin.test.Test
import kotlin.test.fail

private const val PHONE_PX_WIDTH = 393
private const val PHONE_PX_HEIGHT = 620
private const val REST_FRAMES = 40
private const val PULL_STEPS = 10
private const val CARD_ROWS = 5
private const val CARD_COLS = 4

@OptIn(ExperimentalTestApi::class)
class EditorSheetCloseTest : EditorCatalogScenes() {
    private fun card(): SampleAgent {
        val agent = SampleAgent(DemoClock())
        runBlocking {
            agent.setLayout(
                detail = (0 until CARD_ROWS).flatMap { r -> (0 until CARD_COLS).map { c -> Clock1.at(col = c, row = r, cols = 1, rows = 1) } },
            )
        }
        return agent
    }

    private class Trace(val frame: () -> Unit)

    private fun closeAndTrace(setup: ComposeUiTest.(Trace) -> Unit = {}, close: ComposeUiTest.(Trace) -> Unit): List<Float> {
        val tops = mutableListOf<Float>()
        runDesktopOnMainClock(PHONE_PX_WIDTH, PHONE_PX_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(card())
            val low = tileBounds().filter { it.bottom < PHONE_PX_HEIGHT - 20f }.maxBy { it.top }
            onRoot().performTouchInput { click(low.center) }
            mainClock.advanceTimeBy(HOVER_MS)
            fun cardTop(previous: Float) = tileBounds().filter { it.left == low.left }.minBy { (it.top - previous).absoluteValue }.top
            tops += cardTop(low.top)
            val trace = Trace {
                mainClock.advanceTimeBy(FRAME_MS)
                tops += cardTop(tops.last())
            }
            setup(trace)
            tops.subList(0, tops.size - 1).clear()
            close(trace)
            repeat(REST_FRAMES) { trace.frame() }
        }
        return tops
    }

    private fun ComposeUiTest.pullHandle(dy: Float, trace: Trace) {
        val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { down(handle) }
        repeat(PULL_STEPS) {
            onRoot().performTouchInput { moveBy(Offset(0f, dy / PULL_STEPS)) }
            trace.frame()
        }
        onRoot().performTouchInput { up() }
        repeat(REST_FRAMES) { trace.frame() }
    }

    private fun noJump(tops: List<Float>) = jumpProblem("card top", tops.zipWithNext { a, b -> (b - a).absoluteValue })?.let { fail(it) }

    @Test
    fun closingThePanelByTheBackdropDoesNotJumpTheCard() {
        noJump(closeAndTrace { onRoot().performTouchInput { click(Offset(PHONE_PX_WIDTH - 2f, 120f)) } })
    }

    @Test
    fun closingThePeekedGalleryByTheBackdropDoesNotJumpTheCard() {
        val tops = mutableListOf<Float>()
        runDesktopOnMainClock(PHONE_PX_WIDTH, PHONE_PX_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(card())
            onRoot().performTouchInput { click(grids().row.cellCenter(col = 3, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val peek = Offset(PHONE_PX_WIDTH / 2f, 330f)
            onRoot().performTouchInput { down(peek) }
            repeat(PULL_STEPS) {
                onRoot().performTouchInput { moveBy(Offset(0f, -12f)) }
                mainClock.advanceTimeBy(FRAME_MS)
            }
            onRoot().performTouchInput { up() }
            mainClock.advanceTimeBy(HOVER_MS * 4)
            fun top() = tileBounds().minOf { it.top }
            tops += top()
            onRoot().performTouchInput { click(Offset(PHONE_PX_WIDTH - 2f, 120f)) }
            repeat(REST_FRAMES) {
                mainClock.advanceTimeBy(FRAME_MS)
                tops += top()
            }
        }
        noJump(tops)
    }

    @Test
    fun closingATallPanelByTheBackdropDoesNotJumpTheCard() {
        noJump(
            closeAndTrace({ trace -> pullHandle(-PHONE_PX_HEIGHT.toFloat(), trace) }) {
                onRoot().performTouchInput { click(Offset(PHONE_PX_WIDTH - 2f, 120f)) }
            },
        )
    }

    @Test
    fun closingThePanelByTheHandleDoesNotJumpTheCard() {
        noJump(
            closeAndTrace { trace ->
                pullHandle(PHONE_PX_HEIGHT.toFloat(), trace)
                pullHandle(PHONE_PX_HEIGHT.toFloat(), trace)
            },
        )
    }
}
