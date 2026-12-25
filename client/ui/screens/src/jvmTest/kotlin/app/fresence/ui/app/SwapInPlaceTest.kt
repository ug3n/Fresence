package app.fresence.ui.app

import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import app.fresence.uikit.runComposeUiTest
import app.fresence.uikit.swapInPlace
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val HOST = "swap_host"
private const val FRAME_MS = 16L
private const val SWAP_OUT_MS = 90L

@OptIn(ExperimentalTestApi::class)
class SwapInPlaceTest {
    private class Run(val heights: List<Int>) {
        val start get() = heights.first()
        val end get() = heights.last()

        fun heightAt(ms: Long) = heights[(ms / FRAME_MS).toInt()]
    }

    private fun swap(from: Int, to: Int, withMs: Long = 1000L): Run {
        val heights = mutableListOf<Int>()
        runComposeUiTest {
            var tall by mutableIntStateOf(from)
            setContent {
                Box(Modifier.testTag(HOST)) {
                    AnimatedContent(tall, transitionSpec = { swapInPlace() }) { Box(Modifier.height(it.dp)) }
                }
            }
            waitForIdle()
            mainClock.autoAdvance = false
            fun height() = onNodeWithTag(HOST).fetchSemanticsNode().size.height
            heights += height()
            tall = to
            repeat((withMs / FRAME_MS).toInt()) {
                mainClock.advanceTimeBy(FRAME_MS)
                heights += height()
            }
        }
        return Run(heights)
    }

    @Test
    fun aShrinkHoldsTheSizeWhileTheOldContentFadesOutThenRunsThePanelSpring() {
        val run = swap(from = 200, to = 80)
        assertTrue(run.end < run.start, "no shrink: ${run.heights}")
        val held = (0L..SWAP_OUT_MS - FRAME_MS step FRAME_MS).map { run.heightAt(it) }
        assertTrue(held.all { it == run.start }, "the size moved during the fade-out: ${run.heights}")
        assertTrue(run.heightAt(SWAP_OUT_MS + 4 * FRAME_MS) < run.start, "no shrink after the fade-out: ${run.heights}")
        assertEquals(run.end, run.heights.min(), "the shrink passed its target: ${run.heights}")
    }

    @Test
    fun aGrowthStartsAtOnce() {
        val run = swap(from = 80, to = 200)
        assertTrue(run.end > run.start, "no growth: ${run.heights}")
        assertTrue(run.heightAt(3 * FRAME_MS) > run.start, "the growth waited: ${run.heights}")
        assertEquals(run.end, run.heights.max(), "the growth passed its target: ${run.heights}")
    }
}
