package app.fresence.ui.app

import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.uikit.TICK_MS
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class MainClockParkTest : MainClockTest() {
    @Test
    fun aTickerLeftOnTheMainSchedulerByAnEarlierTestDoesNotRunOnTheSchedulerOfTheNextTest() {
        val ticks = AtomicInteger()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val leaked = CoroutineScope(Dispatchers.Main).launch {
            while (true) {
                delay(TICK_MS)
                ticks.incrementAndGet()
            }
        }
        try {
            parkMainDispatcher()
            val next = StandardTestDispatcher().scheduler
            next.advanceTimeBy(TICK_MS * TICKS)
            next.runCurrent()
            assertEquals(0, ticks.get(), "the next test's scheduler ran a ticker an earlier test left on Dispatchers.Main")
        } finally {
            leaked.cancel()
        }
    }

    @Test
    fun aTickerThatWakesOnMainAfterTheParkDoesNotRunOnTheSchedulerOfTheNextTest() {
        val ticks = AtomicInteger()
        val wake = CompletableDeferred<Unit>()
        Dispatchers.setMain(UnconfinedTestDispatcher())
        val leaked = CoroutineScope(Dispatchers.Main).launch {
            wake.await()
            while (true) {
                delay(TICK_MS)
                ticks.incrementAndGet()
            }
        }
        try {
            parkMainDispatcher()
            wake.complete(Unit)
            val next = StandardTestDispatcher().scheduler
            next.advanceTimeBy(TICK_MS * TICKS)
            next.runCurrent()
            assertEquals(0, ticks.get(), "the next test's scheduler ran a ticker that woke on Dispatchers.Main after the park")
        } finally {
            leaked.cancel()
        }
    }

    @Test
    fun aViewModelLeftOpenByATestFailsTheClassUntilItIsClosed() {
        Dispatchers.setMain(StandardTestDispatcher(TestCoroutineScheduler()))
        val models = openModelsFlow()
        val leaked = object : UiViewModel() {}
        try {
            assertFailsWith<AssertionError> { models.assertClosed("a view model made by the test is still open") }
        } finally {
            leaked.close()
        }
        models.assertClosed("the leaked view model is closed")
    }

    private companion object {
        const val TICK_MS = 1000L
        const val TICKS = 5
    }
}
