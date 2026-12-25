package app.fresence.uikit

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.uikit.runComposeUiTest
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

@OptIn(ExperimentalTestApi::class, ExperimentalCoroutinesApi::class)
class SignalsTest {
    @Test
    fun aWaiterResumesWhenTheSignalIsRaised() = runTest {
        val signal = Signal()
        var resumed = false
        launch(start = CoroutineStart.UNDISPATCHED) {
            signal.await()
            resumed = true
        }
        runCurrent()
        assertFalse(resumed)
        signal.raise()
        runCurrent()
        assertTrue(resumed)
    }

    @Test
    fun aRaisedSignalLetsALateWaiterThrough() = runTest {
        val signal = Signal()
        signal.raise()
        signal.await()
        assertTrue(signal.isRaised)
    }

    @Test
    fun aLoweredSignalHoldsTheNextWaiter() = runTest {
        val signal = Signal()
        signal.raise()
        signal.lower()
        var resumed = false
        launch {
            signal.await()
            resumed = true
        }
        advanceUntilIdle()
        assertFalse(resumed)
        signal.raise()
        advanceUntilIdle()
        assertTrue(resumed)
    }

    @Test
    fun severalKindsAreAwaitedInAnyOrderOfRaising() = runTest {
        val signals = Signals()
        var resumed = false
        launch {
            signals.await(Awaited.LaidOut, Awaited.Settled)
            resumed = true
        }
        signals[Awaited.Settled].raise()
        advanceUntilIdle()
        assertFalse(resumed)
        signals[Awaited.LaidOut].raise()
        advanceUntilIdle()
        assertTrue(resumed)
    }

    @Test
    fun lowerAllClearsEveryKind() {
        val signals = Signals()
        Awaited.entries.forEach { signals[it].raise() }
        signals.lowerAll()
        assertEquals(emptyList(), Awaited.entries.filter { signals[it].isRaised })
    }

    @Test
    fun theLayoutModifierRaisesOnlyForARealSize() = runComposeUiTest {
        val signal = Signal()
        var side by mutableIntStateOf(0)
        setContent { Box(Modifier.size(side.dp).raisesWhenLaidOut(signal)) }
        waitForIdle()
        assertFalse(signal.isRaised)
        side = 20
        waitForIdle()
        assertTrue(signal.isRaised)
    }

    @Test
    fun awaitDrawnHoldsForTheFramesAsked() = runComposeUiTest {
        var resumed = false
        mainClock.autoAdvance = false
        setContent {
            LaunchedEffect(Unit) {
                awaitDrawn(3)
                resumed = true
            }
        }
        mainClock.advanceTimeByFrame()
        mainClock.advanceTimeByFrame()
        assertFalse(resumed)
        repeat(4) { mainClock.advanceTimeByFrame() }
        assertTrue(resumed)
    }

    @Test
    fun awaitUntilGivesUpAfterTheTimeoutInFrameTime() = runComposeUiTest {
        var answer: Boolean? = null
        mainClock.autoAdvance = false
        setContent { LaunchedEffect(Unit) { answer = awaitUntil(100.milliseconds) { false } } }
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(null, answer)
        repeat(12) { mainClock.advanceTimeByFrame() }
        assertEquals(false, answer)
    }

    @Test
    fun awaitUntilReturnsWhenTheStateChanges() = runComposeUiTest {
        var ready by mutableStateOf(false)
        var answer: Boolean? = null
        mainClock.autoAdvance = false
        setContent { LaunchedEffect(Unit) { answer = awaitUntil(1.seconds) { ready } } }
        repeat(5) { mainClock.advanceTimeByFrame() }
        assertEquals(null, answer)
        ready = true
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(true, answer)
    }

    @Test
    fun awaitSteadyFramesEndsAfterTheCountOfQuickFrames() = runComposeUiTest {
        var at: Duration? = null
        mainClock.autoAdvance = false
        setContent { LaunchedEffect(Unit) { at = awaitSteadyFrames(4, 25.milliseconds, 1.seconds) } }
        repeat(3) { mainClock.advanceTimeByFrame() }
        assertEquals(null, at)
        repeat(8) { mainClock.advanceTimeByFrame() }
        assertTrue(at != null)
    }

    @Test
    fun raisedWhenFollowsTheCondition() = runComposeUiTest {
        val signal = Signal()
        var condition by mutableStateOf(false)
        setContent { signal.raisedWhen(condition) }
        waitForIdle()
        assertFalse(signal.isRaised)
        condition = true
        waitForIdle()
        assertTrue(signal.isRaised)
        condition = false
        waitForIdle()
        assertFalse(signal.isRaised)
    }
}
