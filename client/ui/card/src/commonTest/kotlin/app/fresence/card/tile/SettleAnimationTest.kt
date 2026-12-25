package app.fresence.card.tile

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class SettleAnimationTest {
    private val limit = 15.seconds

    @Test
    fun animatedResultSettlesAfterLimitWhateverItsCacheKey() = runTest {
        val settled = mutableListOf<Boolean>()
        launch { settleAnimation(animated = true, limit = limit, onSettled = settled::add) }
        runCurrent()
        advanceTimeBy(limit - 1.seconds)
        assertEquals(emptyList(), settled)
        advanceTimeBy(2.seconds)
        runCurrent()
        assertEquals(listOf(true), settled)
    }

    @Test
    fun staticResultNeverSettles() = runTest {
        val settled = mutableListOf<Boolean>()
        launch { settleAnimation(animated = false, limit = limit, onSettled = settled::add) }
        advanceTimeBy(limit * 2)
        runCurrent()
        assertEquals(emptyList(), settled)
    }

    @Test
    fun withoutLimitAnimationKeepsPlaying() = runTest {
        val settled = mutableListOf<Boolean>()
        launch { settleAnimation(animated = true, limit = null, onSettled = settled::add) }
        advanceTimeBy(3600.seconds)
        runCurrent()
        assertEquals(listOf(false), settled)
    }
}
