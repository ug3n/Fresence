package app.fresence.desktop

import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalCoroutinesApi::class)
class InternetProbeTest {
    @Test
    fun theProbeRunsOnlyWhileActive() = runTest {
        val active = MutableStateFlow(false)
        var probes = 0
        val watch = launch {
            probedWhile(active, 10.seconds) {
                probes++
                true
            }.collect {}
        }
        advanceTimeBy(60.seconds)
        runCurrent()
        assertEquals(0, probes)
        active.value = true
        runCurrent()
        assertEquals(1, probes)
        advanceTimeBy(25.seconds)
        runCurrent()
        assertEquals(3, probes)
        active.value = false
        advanceTimeBy(60.seconds)
        runCurrent()
        assertEquals(3, probes)
        active.value = true
        runCurrent()
        assertEquals(4, probes)
        watch.cancel()
    }
}
