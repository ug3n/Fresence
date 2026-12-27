package app.fresence.card.media

import androidx.compose.runtime.BroadcastFrameClock
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalCoroutinesApi::class)
class DiscSpinTest {
    private val clock = BroadcastFrameClock()
    private val disc = DiscSpin()

    private fun TestScope.angles(ms: Int): List<Float> = List(ms / FRAME_MS) {
        clock.sendFrame(currentTime * NANOS_PER_MS)
        advanceTimeBy(FRAME_MS.toLong())
        runCurrent()
        disc.angle
    }

    @Test
    fun aPlayingDiscMovesThirtyTimesASecondAtItsOwnSpeed() = runTest {
        val play = backgroundScope.launch(clock) { disc.play() }
        runCurrent()
        angles(1_000)
        val second = angles(1_000)
        assertTrue(second.distinct().size in 28..32, "${second.distinct().size} moves in a second")
        assertEquals(DISC_DEGREES_PER_S, second.last() - second.first(), 1.5f)
        play.cancelAndJoin()
    }

    @Test
    fun aPausedDiscCoastsToRestWithoutAJump() = runTest {
        val play = backgroundScope.launch(clock) { disc.play() }
        runCurrent()
        angles(2_000)
        val from = disc.angle
        play.cancelAndJoin()
        backgroundScope.launch(clock) { disc.coast() }
        runCurrent()
        val coast = listOf(from) + angles(1_500)
        val steps = coast.zipWithNext { a, b -> b - a }
        assertTrue(steps.all { it in 0f..DISC_DEGREES_PER_S * FRAME_MS / 1000 * 1.1f }, "a step of ${steps.maxBy(::abs)}")
        assertTrue(steps.first { it > 0f } > steps.last { it > 0f })
        assertEquals(1, coast.takeLast(20).distinct().size)
    }

    private companion object {
        const val FRAME_MS = 8
        const val NANOS_PER_MS = 1_000_000L
    }
}
