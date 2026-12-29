package app.fresence.ui.media.capture

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.LocalFile
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.media.MAX_POSTS
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import fresence.media.v1.Kind
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.hours

private const val HOLD_MS = 1000L
private const val THROW_UNDER_WAY_MS = 64L
private const val HOLDER = 0
private const val SECOND = 1
private val FarLeft = Offset(-300f, 0f)

@OptIn(ExperimentalTestApi::class)
class CaptureRoomHoldTest : MainClockTest() {
    private val actions = CoroutineScope(Dispatchers.Unconfined)
    private val clock = DemoClock()
    private val agent = SampleAgent(clock)
    private val state = AppState(agent, "0.30.1", actions) {}
    private val session = FakeClipSession()
    private val owner = object : LifecycleOwner {
        override val lifecycle = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.RESUMED }
    }

    private val platform = object : BarePlatform() {
        override val clipRecorder = object : ClipRecorder {
            override val permitted = true

            override suspend fun requestPermissions() = true

            @Composable
            override fun rememberSession(): ClipSession = session
        }
    }

    private fun ComposeUiTest.room() {
        setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                TestShell(state, platform, actions, computer = false, clock = clock)
            }
        }
        waitForIdle()
    }

    private fun ComposeUiTest.roomButton() = onNode(hasContentDescription("Camera") and SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Button))

    private fun ComposeUiTest.holdTheRoomButton() {
        room()
        press()
    }

    private fun ComposeUiTest.press() {
        val button = roomButton().fetchSemanticsNode().boundsInRoot.center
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

    @Test
    fun aHoldAtTheLimitOpensTheCameraWithoutRecording() = runSkikoOnMainClock {
        runBlocking { repeat(MAX_POSTS) { agent.post(LocalFile("/tmp/p.jpg"), Kind.KIND_PHOTO, setOf(Sample.friends), 1.hours, false) } }
        room()
        roomButton().assert(SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, "Delete a post to add a new one"))

        press()
        onNodeWithTag(CAPTURE_SHUTTER_TAG, useUnmergedTree = true).assertExists()
        lift(HOLDER)

        assertEquals(0, session.started)
    }

    @Test
    fun aSecondFingerOnASideTileDoesNotThrowAwayTheHold() = runSkikoOnMainClock {
        holdTheRoomButton()
        listOf(CAPTURE_LEFT_TAG, CAPTURE_RIGHT_TAG).forEach { tag ->
            val tile = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
            onRoot().performTouchInput { down(SECOND, tile) }
            lift(SECOND)
        }
        assertEquals(0, session.discarded)

        lift(HOLDER)
        assertEquals(1, session.detached)
        assertEquals(0, session.discarded)
    }

    @Test
    fun aSecondFingerOnDeleteDoesNotPlayTheThrowUnderAHold() = runSkikoOnMainClock {
        holdTheRoomButton()
        val delete = onNodeWithTag(CAPTURE_LEFT_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center

        onRoot().performTouchInput {
            down(SECOND, delete)
            up(SECOND)
        }
        mainClock.advanceTimeBy(THROW_UNDER_WAY_MS)

        onNodeWithTag(CAPTURE_THROWN_TAG, useUnmergedTree = true).assertDoesNotExist()
    }

    @Test
    fun leavingTheAppUnderAHoldThrowsItAwayAndTheCameraStillRecords() = runSkikoOnMainClock {
        holdTheRoomButton()

        runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.CREATED }
        mainClock.advanceTimeBy(HOLD_MS)
        lift(HOLDER)
        assertEquals(1, session.discarded)
        assertEquals(0, session.detached)

        runOnUiThread { owner.lifecycle.currentState = Lifecycle.State.RESUMED }
        mainClock.advanceTimeBy(HOLD_MS)
        val shutter = onNodeWithTag(CAPTURE_SHUTTER_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { down(HOLDER, shutter) }
        mainClock.advanceTimeBy(HOLD_MS)
        lift(HOLDER)
        assertEquals(1, session.detached)
        assertEquals(1, session.discarded)
    }
}
