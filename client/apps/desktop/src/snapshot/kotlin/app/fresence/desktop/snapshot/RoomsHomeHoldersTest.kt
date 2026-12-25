package app.fresence.desktop.snapshot

import app.fresence.desktop.roomsHome
import app.fresence.media.Live
import app.fresence.media.LiveCounters
import app.fresence.ui.onboarding.sample.Sample
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals

class RoomsHomeHoldersTest {
    @AfterTest
    fun parkMainDispatcher() = Dispatchers.setMain(StandardTestDispatcher(TestCoroutineScheduler()))

    @Test
    fun closingTheHomeHoldersLeavesNoRoomTickerForAdvanceUntilIdleToSpinOn() {
        val scheduler = TestCoroutineScheduler()
        Dispatchers.setMain(StandardTestDispatcher(scheduler))
        val before = LiveCounters.snapshot().getValue(Live.ViewModel)
        val home = roomsHome(Sample.friends)(CoroutineScope(Job()))
        home.rooms.roomState(Sample.friends)
        scheduler.runCurrent()
        home.close()
        assertEquals(before, LiveCounters.snapshot().getValue(Live.ViewModel))
    }
}
