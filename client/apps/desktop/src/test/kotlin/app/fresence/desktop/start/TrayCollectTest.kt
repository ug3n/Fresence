package app.fresence.desktop.start

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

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
}
