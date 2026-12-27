package app.fresence.desktop

import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.start.composePages
import app.fresence.desktop.start.readOnly
import app.fresence.ui.app.AppState
import app.fresence.ui.onboarding.sample.DemoScenario
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import java.awt.Dimension
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.concurrent.thread
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

private const val WIDTH = 1280
private const val HEIGHT = 800
private const val FRAME_MS = 16L
private const val SHOWN_MS = 1_500L
private const val SETTLE_MS = 8_000L
private const val QUIET_MS = 2_500L
private const val REPORT_MS = 1_000L

// One wake-up before the pages take the window thread and one after they leave it.
private const val WARMUP_WINDOW_FRAMES = 2

// A stalled process delays the motion's next frame as much as the poll, so one poll cannot fill the quiet window alone.
private const val COUNTED_POLL_MS = 100L

// The main window stays mapped on a hidden workspace, where each frame holds the AWT thread for up to a second.
// The quiet window covers two clock ticks and two reports of friends, so either left running fails it.
class HiddenWindowTest {
    @Test
    fun aWindowSentToAHiddenWorkspaceDrawsNothingUntilItIsBack() = withHome {
        assertFalse(settlesQuiet(within = SHOWN_MS), "the shown home never moved, so the hidden case proves nothing")
        shown = false
        assertTrue(settlesQuiet(within = SETTLE_MS), "the home keeps rendering frames while its window is out of sight")
        shown = true
        assertFalse(settlesQuiet(within = QUIET_MS + SHOWN_MS), "the home did not catch up after its window came back")
    }

    @Test
    fun aWaitingIndicatorDoesNotKeepAHiddenWindowDrawing() = withHome {
        waiting = true
        shown = false
        assertTrue(settlesQuiet(within = SETTLE_MS), "the waiting indicator keeps rendering frames while its window is out of sight")
    }

    @Test
    fun thePagesWarmingUpDoNotMakeAHiddenWindowDrawFrameAfterFrame() = withHome {
        shown = false
        assertTrue(settlesQuiet(within = SETTLE_MS), "the hidden home never went quiet, so its frames say nothing about the warm-up")
        val errors = ConcurrentLinkedQueue<Throwable>()
        val warming = thread {
            runBlocking { composePages(readOnly(agent), DesktopPlatform(), "dev", Dimension(WIDTH, HEIGHT), 1f) { errors += it } }
        }
        var frames = 0
        while (warming.isAlive) {
            if (onWindowThread(::frame)) frames++
            warming.join(1)
        }
        assertEquals(emptyList(), errors.toList(), "the pages failed to compose")
        assertTrue(frames <= WARMUP_WINDOW_FRAMES, "the hidden window drew $frames frames during the warm-up")
    }

    private fun withHome(check: Home.() -> Unit) {
        installTestMediaDecoders()
        val home = onWindowThread { Home() }
        try {
            home.check()
        } finally {
            onWindowThread { home.close() }
            home.actions.finish()
        }
    }

    @OptIn(ExperimentalMaterial3ExpressiveApi::class)
    private class Home {
        var shown by mutableStateOf(true)
        var waiting by mutableStateOf(false)
        val actions = CheckedScope()
        private val clock = DemoClock()
        val agent = SampleAgent(clock, DemoScenario.REGULAR.model(clock.now()))
        private val state = AppState(agent, "dev", actions) {}
        private val window = TestWindow()
        private val scene = ImageComposeScene(WIDTH, HEIGHT, coroutineContext = Dispatchers.Main) {
            CompositionLocalProvider(LocalLifecycleOwner provides window, LocalViewModelStoreOwner provides window) {
                WhileSeen(shown) {
                    MainContent(state, DesktopPlatform(), actions, shown, clock = clock)
                    if (waiting) LoadingIndicator()
                }
            }
        }
        private var frameNanos = 0L
        private var reportedAt = nowMs()

        fun settlesQuiet(within: Long): Boolean {
            var quietMs = 0L
            var quietPolledAt: Long? = null
            val deadline = nowMs() + within
            while (nowMs() < deadline) {
                val rendered = onWindowThread(::frame)
                val now = nowMs()
                if (rendered) {
                    quietMs = 0
                    quietPolledAt = null
                } else {
                    quietPolledAt?.let { quietMs += minOf(now - it, COUNTED_POLL_MS) }
                    quietPolledAt = now
                    if (quietMs >= QUIET_MS) return true
                }
                if (now - reportedAt >= REPORT_MS) {
                    agent.advance((now - reportedAt).milliseconds)
                    reportedAt = now
                }
                Thread.sleep(FRAME_MS)
            }
            return false
        }

        fun frame(): Boolean {
            Snapshot.sendApplyNotifications()
            frameNanos += FRAME_MS * 1_000_000
            return scene.hasInvalidations().also { if (it) scene.render(frameNanos).close() }
        }

        fun close() {
            scene.close()
            window.viewModelStore.clear()
        }
    }
}

private fun nowMs(): Long = System.currentTimeMillis()

private fun <T> onWindowThread(block: () -> T): T = runBlocking(Dispatchers.Main) { block() }

// ImageComposeScene's default owner is one object for every scene of the JVM, and the window thread registers on it too.
private class TestWindow :
    LifecycleOwner,
    ViewModelStoreOwner {
    override val lifecycle = LifecycleRegistry(this).apply { currentState = Lifecycle.State.RESUMED }
    override val viewModelStore = ViewModelStore()
}
