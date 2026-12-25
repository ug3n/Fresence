package app.fresence.client

import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class CrashPointTest {
    private suspend fun CrashPoint.write(times: Int) = during { runCatching { repeat(times) { hook() } } }

    @Test
    fun aRoundWithFewerWritesThanItsCrashPointIsACompletedRunNotARed() = runTest {
        val crashed = mutableListOf<Int>()

        sweepCrashPoints { index, point ->
            point.write(times = if (index == 0) 5 else 4)
            if (point.crashed) crashed += index
        }

        assertEquals(listOf(1, 2, 3, 4), crashed)
    }

    @Test
    fun theSharesOfASweepTogetherCrashAtEveryWriteOnce() = runTest {
        val crashed = mutableListOf<Int>()

        for (share in 0..1) {
            sweepCrashPoints(share = share, shares = 2) { index, point ->
                point.write(times = 5)
                if (point.crashed) crashed += index
            }
        }

        assertEquals(listOf(2, 4, 1, 3, 5), crashed)
    }

    @Test
    fun aSweepThatReachesFewOfItsPointsIsRed() = runTest {
        assertFailsWith<AssertionError> { sweepCrashPoints { index, point -> point.write(times = if (index == 0) 9 else 1) } }
    }
}
