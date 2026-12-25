package app.fresence.ui.app

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import kotlin.math.abs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

private const val FRAME_MS = 16L
private const val EASE_MS = 1000L
private const val MIN_STEPS = 4
private const val MAX_ARRIVAL_PX = 2
private const val MAX_ARRIVAL_SHARE = 8

@OptIn(ExperimentalTestApi::class)
fun ComposeUiTest.heightsAfter(tag: String, act: () -> Unit): List<Int> {
    waitForIdle()
    mainClock.autoAdvance = false
    fun height() = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().size.height
    val heights = mutableListOf(height())
    act()
    repeat((EASE_MS / FRAME_MS).toInt()) {
        mainClock.advanceTimeBy(FRAME_MS)
        heights += height()
    }
    mainClock.autoAdvance = true
    return heights
}

fun assertEases(heights: List<Int>) {
    val start = heights.first()
    val end = heights.last()
    assertNotEquals(start, end, "the height did not change: $heights")
    val low = minOf(start, end)
    val high = maxOf(start, end)
    val between = heights.distinct().count { it in low + 1 until high }
    assertTrue(between >= MIN_STEPS, "the height jumped instead of easing: $heights")
    assertTrue(heights.all { it in low..high }, "the height passed its target: $heights")
    val arrival = abs(end - heights.last { it != end })
    assertTrue(arrival <= maxOf(MAX_ARRIVAL_PX, (high - low) / MAX_ARRIVAL_SHARE), "the height snapped by $arrival px on arrival: $heights")
}
