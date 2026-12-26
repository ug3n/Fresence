package app.fresence.ui.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.media.Live
import app.fresence.media.LiveCounters
import app.fresence.ui.rooms.AwaitedJoin
import app.fresence.ui.viewmodel.UiViewModel
import app.fresence.ui.viewmodel.viewModelOf
import app.fresence.uikit.confirm.InPlace
import app.fresence.uikit.runComposeUiTest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.datetime.TimeZone
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

private class Ticker : UiViewModel() {
    var ticks = 0

    init {
        work.launch {
            repeat(TICKS) {
                delay(STEP)
                ticks++
            }
        }
    }

    fun clear() = onCleared()
}

private const val STEP = 160L
private const val TICKS = 100

private object Onboarding {
    class Screen : UiViewModel()
}

private object Presence {
    class Screen : UiViewModel()
}

@OptIn(ExperimentalTestApi::class)
class UiViewModelTest : MainClockTest() {
    @Test
    fun aViewModelCreatedWithoutMainOnTheTestClockFailsAtCreation() = runComposeUiTest {
        Dispatchers.setMain(StandardTestDispatcher())
        Dispatchers.resetMain()
        assertFailsWith<IllegalStateException> { Ticker() }
    }

    @Test
    fun viewModelWorkFollowsTheComposeClockUnderRunOnMainClock() = runOnMainClock {
        mainClock.autoAdvance = false
        val ticker = closing(Ticker())
        mainClock.advanceTimeBy(STEP * 5)
        assertEquals(5, ticker.ticks)
    }

    @Test
    fun viewModelWorkFollowsTheTestClockUnderRunTestOnMain() = runTestOnMain {
        val ticker = closing(Ticker())
        testScheduler.advanceTimeBy(STEP * 5 + 1)
        testScheduler.runCurrent()
        assertEquals(5, ticker.ticks)
    }

    @Test
    fun aGraphFactoryGivesOneViewModelPerStoreAcrossRecompositions() = runOnMainClock {
        val clock = DemoClock()
        val factory = AppGraph(SampleAgent(clock), clock, TimeZone.UTC, "test", InPlace, AwaitedJoin()).factory { Ticker() }
        val made = mutableSetOf<Ticker>()
        var tick by mutableIntStateOf(0)
        val owner = storeOwnerClearedAtEnd()
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                tick.hashCode()
                made += viewModelOf<Ticker>(factory)
            }
        }
        tick++
        waitForIdle()
        assertEquals(1, made.size)
    }

    @Test
    fun aNewGraphGetsItsOwnViewModelsFromTheSameStore() = runOnMainClock {
        val clock = DemoClock()
        val first = AppGraph(SampleAgent(clock), clock, TimeZone.UTC, "test", InPlace, AwaitedJoin())
        val second = AppGraph(SampleAgent(clock), clock, TimeZone.UTC, "test", InPlace, AwaitedJoin())
        var graph by mutableStateOf(first)
        val made = mutableListOf<Ticker>()
        val owner = storeOwnerClearedAtEnd()
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) { made += viewModelOf<Ticker>(graph.factory { Ticker() }) }
        }
        graph = second
        waitForIdle()
        assertEquals(2, made.distinct().size)
    }

    @Test
    fun viewModelsOfTheSameSimpleNameDoNotReplaceEachOther() = runOnMainClock {
        val clock = DemoClock()
        val graph = AppGraph(SampleAgent(clock), clock, TimeZone.UTC, "test", InPlace, AwaitedJoin())
        val made = mutableSetOf<UiViewModel>()
        var tick by mutableIntStateOf(0)
        val owner = storeOwnerClearedAtEnd()
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                tick.hashCode()
                made += viewModelOf<Onboarding.Screen>(graph.factory { Onboarding.Screen() })
                made += viewModelOf<Presence.Screen>(graph.factory { Presence.Screen() })
            }
        }
        tick++
        waitForIdle()
        assertEquals(2, made.size)
    }

    @Test
    fun keyedViewModelsOfTheSameSimpleNameKeepTheirOwnSlots() = runOnMainClock {
        val clock = DemoClock()
        val graph = AppGraph(SampleAgent(clock), clock, TimeZone.UTC, "test", InPlace, AwaitedJoin())
        val made = mutableSetOf<UiViewModel>()
        var tick by mutableIntStateOf(0)
        val owner = storeOwnerClearedAtEnd()
        setContent {
            CompositionLocalProvider(LocalViewModelStoreOwner provides owner) {
                tick.hashCode()
                made += viewModelOf<Onboarding.Screen>(graph.factory { Onboarding.Screen() }, "onboarding")
                made += viewModelOf<Presence.Screen>(graph.factory { Presence.Screen() }, "presence")
            }
        }
        tick++
        waitForIdle()
        assertEquals(2, made.size)
    }

    @Test
    fun clearingAViewModelClosesItsLiveCounters() = runTestOnMain {
        val before = LiveCounters.snapshot()
        val ticker = Ticker()
        assertEquals(before.getValue(Live.ViewModel) + 1, LiveCounters.snapshot().getValue(Live.ViewModel))
        ticker.clear()
        assertEquals(before, LiveCounters.snapshot())
    }
}
