package app.fresence.ui.rooms

import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.ExperimentalTestApi
import app.fresence.ui.splash.SplashFrame
import app.fresence.ui.splash.SplashLanding
import app.fresence.ui.splash.findSplashLanding
import app.fresence.ui.splash.splashLanding
import app.fresence.uikit.runComposeUiTest
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue

private const val FRAME_MS = 16L
private const val READY_WAIT_MS = 1000L

@OptIn(ExperimentalTestApi::class)
class LaunchEntryTest {
    private fun entryOn(ready: () -> Boolean, block: (LaunchEntry, advance: (Long) -> Unit) -> Unit) = runComposeUiTest {
        val entry = LaunchEntry(plays = true)
        mainClock.autoAdvance = false
        setContent { LaunchedEffect(Unit) { entry.play(parts = 2, effects = tween(100), ownCardReady = ready) } }
        block(entry) { ms -> repeat((ms / FRAME_MS).toInt()) { mainClock.advanceTimeByFrame() } }
    }

    @Test
    fun anOwnCardThatIsNotReadyIsWaitedForOneSecondOfFrames() = entryOn({ false }) { entry, advance ->
        advance(READY_WAIT_MS - 3 * FRAME_MS)
        assertFalse(entry.moving, "the entry started before the wait ran out")
        advance(READY_WAIT_MS)
        assertTrue(entry.moving || entry.done, "the entry did not start after the wait")
    }

    @Test
    fun theEntryIsNotSpentUnderTheSplash() {
        val landing = SplashLanding()
        entryOn({ true }) { entry, advance ->
            entry.landing = landing
            advance(2 * READY_WAIT_MS)
            assertFalse(entry.moving || entry.done, "the entry played under the splash")
            landing.hold(SplashFrame(Rect.Zero, Color.Black, Color.White)) {}
            advance(400)
            assertTrue(entry.moving || entry.done, "the entry did not start once the splash was handed over")
            assertFalse(landing.covering, "the take off did not reach the landing")
        }
    }

    @Test
    fun anOwnCardThatBecomesReadyStartsTheEntryAtOnce() {
        val ready = mutableStateOf(false)
        entryOn({ ready.value }) { entry, advance ->
            advance(200)
            assertFalse(entry.moving)
            ready.value = true
            advance(400)
            assertTrue(entry.moving || entry.done, "the entry did not start once the card was ready")
        }
    }

    @Test
    fun theShellsLandingReachesWhatIsDrawnUnderIt() = runComposeUiTest {
        val landing = SplashLanding()
        var found: SplashLanding? = null
        setContent { Box(Modifier.splashLanding(landing)) { Column { Box(Modifier.findSplashLanding { found = it }) } } }
        waitForIdle()
        assertSame(landing, found)
    }

    @Test
    fun aCardThatKeepsTheLandingDoesNotRecomposeEveryFrame() = runComposeUiTest {
        val landing = SplashLanding()
        var compositions = 0
        mainClock.autoAdvance = false
        setContent {
            Box(Modifier.splashLanding(landing)) {
                var found by remember { mutableStateOf<SplashLanding?>(null) }
                val composition = ++compositions
                Box(Modifier.findSplashLanding { found = it.takeIf { composition > 0 } }) { found }
            }
        }
        repeat(20) { mainClock.advanceTimeByFrame() }
        assertTrue(compositions <= 2, "$compositions compositions in 20 frames where nothing changed")
    }
}
