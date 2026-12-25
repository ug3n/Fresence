package app.fresence.uikit

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.withFrameMillis
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.uikit.runComposeUiTest
import kotlinx.coroutines.delay
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val WINDOW_MS = 3_000L
private const val TIMER_MS = 66L

@OptIn(ExperimentalTestApi::class)
class FrameProbeTest {
    @Test
    fun theProbeSeesATimerPacedFrameRequest() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            LaunchedEffect(Unit) {
                while (true) {
                    delay(TIMER_MS)
                    withFrameMillis { }
                }
            }
            Box { }
        }
        mainClock.advanceTimeByFrame()
        assertTrue(framesRequested(WINDOW_MS) > 0, "the probe does not see a delay then withFrameMillis loop")
    }

    @Test
    fun theProbeSeesAContinuousFrameLoop() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent {
            LaunchedEffect(Unit) {
                while (true) withFrameMillis { }
            }
            Box { }
        }
        mainClock.advanceTimeByFrame()
        assertTrue(framesRequested(WINDOW_MS) > 0, "the probe does not see a continuous frame loop")
    }

    @Test
    fun theProbeSeesNothingInAStillComposition() = runComposeUiTest {
        mainClock.autoAdvance = false
        setContent { Box { } }
        mainClock.advanceTimeByFrame()
        assertEquals(0, framesRequested(WINDOW_MS))
    }
}
