package app.fresence.ui.media.capture

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlin.test.Test
import kotlin.test.assertEquals

private const val HOLD_MS = 1000L
private const val HOLDER = 0
private const val SECOND = 1
private val FarLeft = Offset(-300f, 0f)

@OptIn(ExperimentalTestApi::class)
class CaptureRoomHoldTest : MainClockTest() {
    private val actions = CoroutineScope(Dispatchers.Unconfined)
    private val clock = DemoClock()
    private val state = AppState(SampleAgent(clock), "0.30.1", actions) {}
    private val session = FakeClipSession()

    private val platform = object : BarePlatform() {
        override val clipRecorder = object : ClipRecorder {
            override val permitted = true

            override suspend fun requestPermissions() = true

            @Composable
            override fun rememberSession(): ClipSession = session
        }
    }

    private fun ComposeUiTest.holdTheRoomButton() {
        setContent { TestShell(state, platform, actions, computer = false, clock = clock) }
        waitForIdle()
        val button = onNode(hasContentDescription("Camera") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))
            .fetchSemanticsNode().boundsInRoot.center
        // A running recording never goes idle.
        mainClock.autoAdvance = false
        onRoot().performTouchInput { down(HOLDER, button) }
        mainClock.advanceTimeBy(HOLD_MS)
    }

    private fun ComposeUiTest.lift(finger: Int) {
        onRoot().performTouchInput { up(finger) }
        mainClock.advanceTimeBy(HOLD_MS)
    }

    @Test
    fun aHoldFromTheRoomButtonIsSentOnRelease() = runSkikoOnMainClock {
        holdTheRoomButton()
        lift(HOLDER)

        assertEquals(1, session.detached)
        assertEquals(0, session.discarded)
    }

    @Test
    fun aSecondFingerOnTheShutterNeitherSendsNorThrowsAwayTheHold() = runSkikoOnMainClock {
        holdTheRoomButton()
        val shutter = onNodeWithTag(CAPTURE_SHUTTER_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center

        onRoot().performTouchInput {
            down(SECOND, shutter)
            moveBy(SECOND, FarLeft)
        }
        lift(SECOND)
        assertEquals(0, session.detached)
        assertEquals(0, session.discarded)

        lift(HOLDER)
        assertEquals(1, session.detached)
        assertEquals(0, session.discarded)
    }
}
