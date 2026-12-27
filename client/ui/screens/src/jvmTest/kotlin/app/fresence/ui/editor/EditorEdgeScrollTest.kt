package app.fresence.ui.editor

import androidx.compose.foundation.ScrollState
import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

private const val EDGE = 72f
private const val SPEED = 640f
private const val AREA = 800f
private const val FRAME_NANOS = 16_000_000L
private const val LEAP_NANOS = 300_000_000_000L

@OptIn(ExperimentalCoroutinesApi::class)
class EditorEdgeScrollTest {
    @Test
    fun aTileHeldAtTheBottomEdgeScrollsOneStepAfterTheFrameClockLeaps() = runTest {
        val scroll = ScrollState(0)
        val clock = BroadcastFrameClock()
        backgroundScope.launch(clock) { scrollAtEdges(scroll, EDGE, SPEED, { AREA }) { AREA } }
        var now = 0L
        fun frame(after: Long) {
            now += after
            clock.sendFrame(now)
            runCurrent()
        }
        runCurrent()
        frame(FRAME_NANOS)
        frame(FRAME_NANOS)
        val before = scroll.value

        frame(LEAP_NANOS)

        assertEquals((SPEED * 0.1f).toInt(), scroll.value - before)
    }
}
