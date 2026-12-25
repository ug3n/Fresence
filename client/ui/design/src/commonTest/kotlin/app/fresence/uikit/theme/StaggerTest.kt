package app.fresence.uikit.theme

import androidx.compose.animation.core.spring
import kotlinx.coroutines.launch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FRAME_NANOS = 1_000_000L

class StaggerTest {
    private val clock = ManualClock()
    private val effects = spring<Float>(dampingRatio = 1f, stiffness = 1000f)
    private val stagger = Stagger(startMs = 50, stepMs = 120)

    private fun start(scale: Float = 1f) {
        testScope(clock, scale).launch { stagger.play(parts = 3, began = 0, effects = effects) }
        clock.tick(FRAME_NANOS)
    }

    private fun startTimes(frames: Int): List<Int> {
        val started = IntArray(3) { -1 }
        for (ms in 1..frames) {
            clock.tick(FRAME_NANOS)
            repeat(3) { if (started[it] < 0 && stagger.alpha(it) > 0f) started[it] = ms }
        }
        return started.toList()
    }

    @Test
    fun partsStartInOrderOneStepApart() {
        start()
        val started = startTimes(600)
        assertTrue(started.all { it > 0 }, "every part starts: $started")
        assertEquals(120f, (started[1] - started[0]).toFloat(), 3f)
        assertEquals(120f, (started[2] - started[1]).toFloat(), 3f)
        assertEquals(50f, started[0].toFloat(), 4f)
    }

    @Test
    fun aPartIsHiddenUntilItsStart() {
        start()
        repeat(100) { clock.tick(FRAME_NANOS) }
        assertTrue(stagger.alpha(0) > 0f)
        assertEquals(0f, stagger.alpha(2))
        assertEquals(0f, stagger.rise(2))
    }

    @Test
    fun atScaleZeroEveryPartIsDoneInOneFrame() {
        start(scale = 0f)
        clock.tick(FRAME_NANOS)
        assertTrue(stagger.done)
        assertEquals(1f, stagger.alpha(2))
        assertEquals(1f, stagger.rise(2))
        assertEquals(false, stagger.moving)
    }

    @Test
    fun theEntryEndsAfterTheLastPartRests() {
        start()
        repeat(2000) { clock.tick(FRAME_NANOS) }
        assertTrue(stagger.done)
        assertEquals(false, stagger.moving)
    }
}
