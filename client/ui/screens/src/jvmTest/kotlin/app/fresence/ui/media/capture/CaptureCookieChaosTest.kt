package app.fresence.ui.media.capture

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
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
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.milliseconds

private const val SEED = 20261233
private const val TOUCHES = 120
private const val REACH = 150f
private const val PULL = 100f
private const val FRAME_MS = 16L
private const val OPEN_FRAMES = 90
private const val SETTLE_FRAMES = 90
private const val QUICK_FRAMES = 8
private const val HOLD_FRAMES = 20
private const val FALL_FRAMES = 6
private const val FLICK_FRAMES = 4
private const val MIN_PRESS_MS = 200L
private const val MAX_PRESS_MS = 320L
private const val SHORT_ONE_IN = 8
private const val BACK_ONE_IN = 40
private const val MIN_PLAYED = 3
private const val SLACK_PX = 1f
private const val HOST = "cookie-host"
private val Screen = DpSize(360.dp, 760.dp)
private val NoFeedback = object : HapticFeedback {
    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) = Unit
}

private class Plate(val center: Float, val width: Float, val recording: Boolean)

@OptIn(ExperimentalTestApi::class)
class CaptureCookieChaosTest : MainClockTest() {
    private val geometry = CaptureGeometry(Screen)
    private val plates = mutableListOf<Plate>()
    private var node: SemanticsNode? = null
    private lateinit var control: CaptureControl
    private lateinit var session: FakeClipSession
    private lateinit var shots: CaptureShots
    private var ready by mutableStateOf(false)

    private fun ComposeUiTest.host() {
        val clock = DemoClock()
        session = FakeClipSession { mainClock.currentTime.milliseconds }
        shots = closing(CaptureShots(SampleAgent(clock), clock))
        mainClock.autoAdvance = false
        setContent {
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) {
                control = CaptureControl(CaptureState(Sample.friends, CaptureStage.Rest), shots, Haptics(null, NoFeedback), scope, deleteFile = {})
                ready = true
            }
            LaunchedEffect(Unit) {
                while (true) {
                    withFrameNanos {
                        node?.boundsInRoot?.let { plates += Plate(it.center.x, it.width, control.state.recording) }
                    }
                }
            }
            MaterialTheme {
                Box(Modifier.testTag(HOST).size(Screen)) {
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
                            picture = { _, modifier -> Box(modifier) },
                        )
                    }
                }
            }
        }
        frames(OPEN_FRAMES)
        node = onNodeWithTag(CAPTURE_SHUTTER_TAG, useUnmergedTree = true).fetchSemanticsNode()
        frames(2)
    }

    private fun ComposeUiTest.frames(count: Int) = repeat(count) { mainClock.advanceTimeBy(FRAME_MS) }

    private val shutter get() = geometry.shutter.let { Rect(it.left.value, it.top.value, it.right.value, it.bottom.value) }

    @Test
    fun twitchyDragsLeaveTheCookieInTheCentreAndNeverJumpIt() {
        val touches = twitchyTouches(TOUCHES)
        runOnMainClock(testTimeout = twitchyTimeout(touches)) { play(touches) }
    }

    private fun ComposeUiTest.play(touches: Int) {
        host()
        val seed = twitchySeed(SEED)
        val random = Random(seed)
        val played = mutableMapOf("sent" to 0, "discarded" to 0, "kept" to 0, "back" to 0, "over a return" to 0)
        fun count(kind: String) {
            played[kind] = played.getValue(kind) + 1
        }
        val log = mutableListOf<String>()
        repeat(touches) { touch ->
            val sentBefore = session.detached
            val discardedBefore = session.discarded
            val returning = plates.last().width < shutter.width * density.density - SLACK_PX
            var held: CaptureStage.Holding? = null
            var backed = false
            val press = if (random.nextInt(SHORT_ONE_IN) == 0) 0L else random.nextLong(MIN_PRESS_MS, MAX_PRESS_MS)
            val gesture = twitch(onNodeWithTag(HOST), random, REACH, shutter, press, cancels = true) {
                val holding = control.state.stage as? CaptureStage.Holding
                if (!backed) held = holding
                if (holding != null && random.nextInt(BACK_ONE_IN) == 0) {
                    control.back()
                    backed = true
                }
            }
            val what = "touch $touch of seed $seed, ${gesture.text}, held $held, back $backed"
            log += what
            frames(2)
            val last = held
            if ("second finger" !in gesture.text && (backed || last != null)) {
                val kind = when {
                    backed -> "back"
                    gesture.cancelled -> "kept"
                    last!!.discardArmed -> "discarded"
                    else -> "sent"
                }
                assertEquals(if (kind == "kept") CaptureStage.HandsFree else CaptureStage.Rest, control.state.stage, what)
                assertEquals(if (kind == "sent") 1 else 0, session.detached - sentBefore, "$what: clips sent")
                assertEquals(if (kind == "discarded" || kind == "back") 1 else 0, session.discarded - discardedBefore, "$what: clips deleted")
                count(kind)
                if (returning) count("over a return")
            }
            shots.ui.shots.forEach { shots.undo(it.key) }
            if (random.nextBoolean()) {
                frames(random.nextInt(0, QUICK_FRAMES))
            } else {
                rest(log.joinToString("\n"))
                log.clear()
            }
        }
        rest(log.joinToString("\n"))
        if (seed == SEED) assertTrue(played.values.all { it >= MIN_PLAYED }, "every case is played: $played")
    }

    @Test
    fun fastReversalsAndHoldsRightAfterADeleteNeverJumpTheCookie() = runOnMainClock {
        host()
        val density = density.density
        val home = Offset(shutter.center.x, shutter.center.y) * density
        val screen = onNodeWithTag(HOST)
        var finger = 0f
        fun press() {
            finger = 0f
            screen.performTouchInput { down(home) }
        }
        fun pullTo(x: Float) {
            val step = (x - finger) / FLICK_FRAMES
            repeat(FLICK_FRAMES) {
                finger += step
                screen.performTouchInput { moveTo(home + Offset(finger * density, 0f), delayMillis = 0) }
                frames(1)
            }
        }
        fun lift() = screen.performTouchInput { up() }

        press()
        frames(HOLD_FRAMES)
        listOf(-PULL, PULL, -PULL, PULL, -PULL).forEach(::pullTo)
        frames(HOLD_FRAMES)
        lift()
        frames(FALL_FRAMES)
        assertEquals(1, session.discarded)

        press()
        frames(MIN_PRESS_MS.toInt() / FRAME_MS.toInt() + 1)
        pullTo(PULL)
        frames(HOLD_FRAMES)
        lift()
        assertEquals(1, session.detached, "a hold over a return sends its clip")
        rest("sent over a return")

        press()
        frames(HOLD_FRAMES)
        pullTo(-PULL)
        frames(HOLD_FRAMES)
        lift()
        frames(FALL_FRAMES)
        press()
        frames(MIN_PRESS_MS.toInt() / FRAME_MS.toInt() + 1)
        pullTo(-PULL)
        frames(HOLD_FRAMES)
        control.back()
        frames(FALL_FRAMES)
        lift()
        frames(2)
        assertEquals(3, session.discarded, "back during a drag deletes the clip")
        assertEquals(1, session.detached)
        rest("deleted over a return")
    }

    // Frames are judged from one rest to the next, so every step has both its neighbours.
    private fun ComposeUiTest.rest(what: String) {
        if (control.state.stage == CaptureStage.Looking) control.actions(CaptureActions()).camera()
        frames(SETTLE_FRAMES)
        val density = density.density
        val home = shutter.center.x * density
        val full = shutter.width * density
        val last = plates.last()
        assertEquals(home, last.center, SLACK_PX, "$what: the cookie is left off the centre")
        assertEquals(full, last.width, SLACK_PX, "$what: the cookie is left small")
        val steps = plates.zipWithNext { a, b ->
            // The plate comes back in the centre unseen and small after a fall into the can.
            if (a.width < full - SLACK_PX || b.width < full - SLACK_PX) null else abs(b.center - a.center) / density
        }
        jumpProblem("the cookie", steps)?.let { fail("$what\n$it") }
        plates.forEach { if (it.width < full - SLACK_PX) assertEquals(home, it.center, SLACK_PX, "$what: a returning cookie is off the centre") }
        plates.zipWithNext().forEach { (a, b) ->
            if (a.recording && b.recording) assertTrue(b.width >= a.width - SLACK_PX, "$what: the cookie shrinks while recording")
        }
        plates.subList(0, plates.lastIndex).clear()
    }
}
