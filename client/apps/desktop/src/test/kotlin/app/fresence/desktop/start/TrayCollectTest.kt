package app.fresence.desktop.start

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours

@OptIn(ExperimentalCoroutinesApi::class)
class TrayCollectTest {
    @Test
    fun anIdleTrayIsCollectedOnceAndATrayWhoseWindowOpenedIsNot() = runTest {
        var idle = 0
        var opened = 0
        launch { collectOnceAfterTrayStart({ false }) { idle++ } }
        launch { collectOnceAfterTrayStart({ true }) { opened++ } }
        advanceUntilIdle()
        assertEquals(1, idle)
        assertEquals(0, opened)
    }

    @Test
    fun aTrayThatNeverShowedItsWindowIsNotWarmedAndOneThatDidWarmsOnceHidden() = runTest {
        val shown = MutableStateFlow(false)
        var warmed = 0
        backgroundScope.launch { hiddenAfterUse(shown) {}.also { warmed++ } }
        advanceTimeBy(1.hours)
        assertEquals(0, warmed)
        shown.value = true
        advanceTimeBy(1.hours)
        assertEquals(0, warmed)
        shown.value = false
        runCurrent()
        assertEquals(1, warmed)
    }
}
