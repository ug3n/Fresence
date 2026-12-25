package app.fresence.platform.collect

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class StepsTrackerTest {
    @Test
    fun theFirstReadAlwaysFlushesTheSensor() {
        assertTrue(shouldFlushSteps(null, interactive = true))
        assertTrue(shouldFlushSteps(null, interactive = false))
    }

    @Test
    fun aBurstOfCollectsFlushesOnce() {
        assertFalse(shouldFlushSteps(1.seconds, interactive = true))
        assertTrue(shouldFlushSteps(30.seconds, interactive = true))
    }

    @Test
    fun theScreenOffNeverFlushesAfterTheFirstRead() {
        assertFalse(shouldFlushSteps(5.minutes, interactive = false))
    }
}
