package app.fresence.ui.app

import androidx.lifecycle.viewModelScope
import app.fresence.media.Lease
import app.fresence.media.Leases
import app.fresence.media.Live
import app.fresence.ui.viewmodel.UiViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.withContext
import java.util.concurrent.CountDownLatch
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds

private val SCENE_END_WAIT = 1.seconds

class SceneLeasesTest : MainClockTest() {
    @Test
    fun aSceneThatEndsWithALiveLeaseFailsTheBuild() {
        var leaked: Lease<String>? = null
        assertFailsWith<AssertionError> {
            runTestOnMain { leaked = Leases.acquire(Live.Decoder, "decoder") {} }
        }
        leaked?.close()
    }

    @Test
    fun aSceneThatClosesItsLeaseEndsClean() {
        runTestOnMain { Leases.acquire(Live.Decoder, "decoder") {}.close() }
    }

    @Test
    fun aSceneThatLeavesAViewModelOpenFailsTheBuild() {
        var leaked: UiViewModel? = null
        assertFailsWith<AssertionError> {
            runTestOnMain { leaked = object : UiViewModel() {} }
        }
        leaked?.close()
    }

    @Test
    fun aClosedViewModelsBackgroundHopDoesNotResumeOnMainWhileTheNextTestSetsIt() {
        val hopStarted = CountDownLatch(1)
        val gate = CountDownLatch(1)
        val hopDone = CountDownLatch(1)
        var model: UiViewModel? = null
        runTestOnMain {
            model = closing(
                object : UiViewModel() {
                    init {
                        work.launch {
                            withContext(Dispatchers.Default) {
                                hopStarted.countDown()
                                gate.await()
                                hopDone.countDown()
                            }
                        }
                    }
                },
            )
            runCurrent()
            hopStarted.await()
            backgroundScope.launch {
                delay(SCENE_END_WAIT)
                gate.countDown()
            }
        }
        gate.countDown()
        hopDone.await()
        assertTrue(model!!.viewModelScope.coroutineContext.job.isCompleted, "the scene ended before its view model's work resumed on Main")
    }

    @Test
    fun theOptOutsStayWithinTheirCeilingAndNameTheirReason() {
        val count = LeaseOptOut.entries.size
        assertTrue(count <= LeaseOptOut.CEILING, "lease opt-outs: $count, ceiling ${LeaseOptOut.CEILING}; close the lease in the test instead")
        assertTrue(LeaseOptOut.entries.all { it.reason.isNotBlank() })
    }
}
