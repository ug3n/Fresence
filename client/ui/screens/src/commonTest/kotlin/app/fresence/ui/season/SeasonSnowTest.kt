package app.fresence.ui.season

import androidx.compose.runtime.MonotonicFrameClock
import androidx.compose.runtime.mutableFloatStateOf
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FRAME_NANOS = 16_666_667L

class SeasonSnowTest {
    private class CountingClock : MonotonicFrameClock {
        var frames = 0
        private var now = 0L

        override suspend fun <R> withFrameNanos(onFrame: (frameTimeNanos: Long) -> R): R {
            frames++
            now += FRAME_NANOS
            return onFrame(now)
        }
    }

    @Test
    fun snowAsksForNoFramesAfterTenSeconds() = runTest {
        val clock = CountingClock()
        val seconds = mutableFloatStateOf(0f)
        withContext(clock) { fall(seconds) }
        assertEquals(SNOW_SETTLE_S, seconds.floatValue)
        val tenSeconds = (SNOW_SETTLE_S * 1_000_000_000f / FRAME_NANOS).toInt() + 2
        assertTrue(clock.frames <= tenSeconds, "${clock.frames} frames for a 10 s fall")
    }
}
