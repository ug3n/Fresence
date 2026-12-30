package app.fresence.ui.media.capture

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.FakeClipSession
import app.fresence.uikit.Haptics
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

private const val SEED = 20261232
private const val TOUCHES = 120
private const val REACH = 150f
private const val FRAME_MS = 16L
private const val MAX_WAIT_FRAMES = 20
private const val SETTLE_FRAMES = 6
private const val OPEN_FRAMES = 60
private const val RECORD_ONE_IN = 3
private const val MIN_PLAYED = 3
private const val HOLD_FRAMES = 30
private const val MAX_ZOOM = 5f
private const val SPREAD = 20f
private val Screen = DpSize(360.dp, 760.dp)
private val NoFeedback = object : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

@OptIn(ExperimentalTestApi::class)
class CapturePinchChaosTest : MainClockTest() {
    private val geometry = CaptureGeometry(Screen, zoom = 1f..MAX_ZOOM)
    private lateinit var control: CaptureControl
    private lateinit var session: FakeClipSession
    private var ready by mutableStateOf(false)

    private fun ComposeUiTest.host() {
        val clock = DemoClock()
        session = FakeClipSession { mainClock.currentTime.milliseconds }.apply { maxZoom = MAX_ZOOM }
        val shots = closing(CaptureShots(SampleAgent(clock), clock))
        mainClock.autoAdvance = false
        setContent {
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) {
                control = CaptureControl(CaptureState(Sample.friends, CaptureStage.Rest), shots, Haptics(null, NoFeedback), scope, deleteFile = {})
                ready = true
            }
            MaterialTheme {
                Box(Modifier.size(Screen)) {
                    if (ready) {
                        CaptureCamera(
                            control,
                            session,
                            CaptureShotsUi(),
                            geometry,
                            listOf(1f),
                            emptyList(),
                            "Friends",
                            CaptureActions(),
                            picture = { _, modifier -> Box(modifier.testTag("picture")) },
                        )
                    }
                }
            }
        }
        frames(SETTLE_FRAMES)
    }

    private fun ComposeUiTest.frames(count: Int) = repeat(count) { mainClock.advanceTimeBy(FRAME_MS) }

    @Test
    fun twitchyFrameTouchesOnlyZoomAndLeaveTheCameraOnTheZoomShown() {
        val touches = twitchyTouches(TOUCHES)
        runOnMainClock(testTimeout = twitchyTimeout(touches)) { play(touches) }
    }

    private fun ComposeUiTest.play(touches: Int) {
        host()
        val seed = twitchySeed(SEED)
        val random = Random(seed)
        var zoomed = 0
        repeat(touches) { touch ->
            if (control.state.stage == CaptureStage.Rest && random.nextInt(RECORD_ONE_IN) == 0) {
                control.actions(CaptureActions()).mode(CaptureMode.VIDEO)
                control.press()
                control.release()
                frames(SETTLE_FRAMES)
            }
            val stage = control.state.stage
            val zoomWas = control.meter.zoom
            val startedWas = session.started
            val gesture = twitch(onNodeWithTag(CAPTURE_FRAME_TAG), random, REACH)
            frames(SETTLE_FRAMES)
            val zoom = control.meter.zoom
            val what = "touch $touch of seed $seed, ${gesture.text}, from $stage at $zoomWas, landed on ${control.state.stage} at $zoom"
            assertEquals(stage, control.state.stage, "$what: the frame neither starts nor stops a clip")
            assertEquals(startedWas, session.started, "$what: recordings")
            assertEquals(0, session.photographed, "$what: photos")
            assertTrue(!control.state.pinching, "$what: no finger is left pinching")
            assertTrue(zoom in 1f..MAX_ZOOM, what)
            assertEquals(zoom, session.zoomRatio, "$what: the camera stands on the zoom shown")
            if (!gesture.doubled) assertEquals(zoomWas, zoom, "$what: one finger does not zoom")
            if (zoom != zoomWas) zoomed++
            frames(random.nextInt(0, MAX_WAIT_FRAMES))
            if (control.state.recording && random.nextInt(RECORD_ONE_IN) == 0) {
                control.press()
                control.release()
                frames(SETTLE_FRAMES)
            }
        }
        if (seed == SEED) assertTrue(zoomed >= MIN_PLAYED, "pinches that zoomed: $zoomed")
    }

    @Test
    fun twitchyLensColumnOnlyZoomsAndLeavesTheCameraOnTheZoomShown() {
        val touches = twitchyTouches(TOUCHES)
        runOnMainClock(testTimeout = twitchyTimeout(touches)) { slide(touches) }
    }

    private fun ComposeUiTest.slide(touches: Int) {
        host()
        frames(OPEN_FRAMES)
        val seed = twitchySeed(SEED)
        val random = Random(seed)
        var zoomed = 0
        repeat(touches) { touch ->
            val zoomWas = control.meter.zoom
            val gesture = twitch(onNodeWithTag(CAPTURE_LENS_TAG), random, REACH)
            frames(SETTLE_FRAMES)
            val zoom = control.meter.zoom
            val what = "touch $touch of seed $seed, ${gesture.text}, from $zoomWas, landed on ${control.state.stage} at $zoom"
            assertEquals(CaptureStage.Rest, control.state.stage, "$what: the column neither starts nor stops a clip")
            assertTrue(!control.state.pinching, "$what: no finger is left zooming")
            assertTrue(zoom in 1f..MAX_ZOOM, what)
            assertEquals(zoom, session.zoomRatio, "$what: the camera stands on the zoom shown")
            if (zoom != zoomWas) zoomed++
            frames(random.nextInt(0, MAX_WAIT_FRAMES))
        }
        if (seed == SEED) assertTrue(zoomed >= MIN_PLAYED, "slides that zoomed: $zoomed")
    }

    @Test
    fun aSlideUpTheLensColumnZoomsInAndDownZoomsBack() = runOnMainClock {
        host()
        frames(OPEN_FRAMES)
        onNodeWithTag(CAPTURE_LENS_TAG).performTouchInput { swipe(Offset(centerX, height * 0.9f), Offset(centerX, height * 0.3f)) }
        frames(SETTLE_FRAMES)
        val near = control.meter.zoom
        assertTrue(near > 1.5f, "a slide up left the zoom at $near")
        onNodeWithTag(CAPTURE_LENS_TAG).performTouchInput { swipe(Offset(centerX, height * 0.1f), Offset(centerX, height.toFloat())) }
        frames(SETTLE_FRAMES)
        assertEquals(1f, control.meter.zoom, "a slide down")
        assertEquals(1f, session.zoomRatio)
    }

    @Test
    fun aPinchUnderAHeldShutterZoomsTheClipAndTheZoomStaysAfterTheLift() = runOnMainClock {
        host()
        val density = density.density
        val shutter = geometry.shutter
        val frame = geometry.frame
        val button = Offset((shutter.left + shutter.right).value / 2, (shutter.top + shutter.bottom).value / 2) * density
        val middle = Offset((frame.left + frame.right).value / 2, (frame.top + frame.bottom).value / 2) * density
        val screen = onRoot()
        screen.performTouchInput { down(0, button) }
        frames(HOLD_FRAMES)
        screen.performTouchInput {
            down(1, middle - Offset(SPREAD, 0f))
            down(2, middle + Offset(SPREAD, 0f))
        }
        (2..6).forEach { step ->
            screen.performTouchInput {
                updatePointerTo(1, middle - Offset(SPREAD * step, 0f))
                updatePointerTo(2, middle + Offset(SPREAD * step, 0f))
                move()
            }
            frames(1)
        }
        screen.performTouchInput {
            up(1)
            up(2)
        }
        frames(SETTLE_FRAMES)
        val zoomed = control.meter.zoom
        assertTrue(control.state.stage is CaptureStage.Holding, "the shutter is still held")
        assertTrue(zoomed > 1f, "zoomed to $zoomed")
        screen.performTouchInput { up(0) }
        frames(SETTLE_FRAMES)
        assertEquals(zoomed, control.meter.zoom)
        assertEquals(zoomed, session.zoomRatio)
        assertEquals(1, session.detached)
    }
}
