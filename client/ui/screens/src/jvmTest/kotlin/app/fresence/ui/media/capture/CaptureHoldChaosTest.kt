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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.FakeClipSession
import app.fresence.uikit.Haptic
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

private const val RELEASE_SEED = 20261230
private const val CANCEL_SEED = 20261231
private const val TOUCHES = 120
private const val REACH = 150f
private const val FRAME_MS = 16L
private const val MAX_WAIT_FRAMES = 30
private const val SETTLE_FRAMES = 6
private const val ANYWHERE_ONE_IN = 8
private const val OTHER_MODE_ONE_IN = 3
private const val MIN_PLAYED = 3
private const val HOST = "capture-host"
private val Screen = DpSize(360.dp, 760.dp)
private val armed = Haptic.SWIPE_ARMED.token.compose
private val disarmed = Haptic.SWIPE_DISARMED.token.compose

@OptIn(ExperimentalTestApi::class)
class CaptureHoldChaosTest : MainClockTest() {
    private val geometry = CaptureGeometry(Screen)
    private val felt = mutableListOf<HapticFeedbackType>()
    private lateinit var control: CaptureControl
    private lateinit var session: FakeClipSession
    private lateinit var shots: CaptureShots
    private var added = 0
    private var ready by mutableStateOf(false)

    private fun ComposeUiTest.host() {
        val clock = DemoClock()
        session = FakeClipSession { mainClock.currentTime.milliseconds }
        shots = closing(CaptureShots(SampleAgent(clock), clock))
        val haptics = Haptics(
            null,
            object : HapticFeedback {
                override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                    felt += hapticFeedbackType
                }
            },
        )
        mainClock.autoAdvance = false
        setContent {
            val scope = rememberCoroutineScope()
            LaunchedEffect(Unit) {
                control = CaptureControl(
                    CaptureState(Sample.friends, CaptureStage.Rest),
                    shots,
                    haptics,
                    scope,
                    cover = {
                        added++
                        null
                    },
                    deleteFile = {},
                )
                ready = true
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
        frames(SETTLE_FRAMES)
    }

    private fun ComposeUiTest.frames(count: Int) = repeat(count) { mainClock.advanceTimeBy(FRAME_MS) }

    @Test
    fun twitchyHoldsEndInOneClipOnePhotoOrNothing() = twitchy(RELEASE_SEED, cancels = false)

    @Test
    fun twitchyHoldsTakenByTheSystemNeitherSendNorLoseTheClip() = twitchy(CANCEL_SEED, cancels = true)

    private fun twitchy(fixedSeed: Int, cancels: Boolean) {
        val touches = twitchyTouches(TOUCHES)
        runOnMainClock(testTimeout = twitchyTimeout(touches)) { play(touches, fixedSeed, cancels) }
    }

    private fun ComposeUiTest.play(touches: Int, fixedSeed: Int, cancels: Boolean) {
        host()
        val seed = twitchySeed(fixedSeed)
        val random = Random(seed)
        val shutter = geometry.shutter.let { Rect(it.left.value, it.top.value, it.right.value, it.bottom.value) }
        val played = mutableMapOf<String, Int>()
        repeat(touches) { touch ->
            if (control.state.stage == CaptureStage.Rest && random.nextInt(OTHER_MODE_ONE_IN) == 0) {
                val other = CaptureMode.entries.first { it != control.state.mode }
                control.actions(CaptureActions()).mode(other)
                frames(1)
            }
            val before = control.state.stage
            val sentBefore = session.detached
            val discardedBefore = session.discarded
            val anywhere = random.nextInt(ANYWHERE_ONE_IN) == 0
            var held: CaptureStage.Holding? = null
            val gesture = twitch(onNodeWithTag(HOST), random, REACH, if (anywhere) null else shutter, cancels = cancels) {
                held = control.state.stage as? CaptureStage.Holding
            }
            frames(SETTLE_FRAMES)
            val landed = control.state.stage
            val what = "touch $touch of seed $seed, ${gesture.text}, from $before, held $held, landed on $landed"
            assertTrue(landed == CaptureStage.Rest || landed == CaptureStage.HandsFree || landed == CaptureStage.Looking, "$what: a finger is up")
            val alone = !anywhere && "second finger" !in gesture.text
            val last = held
            if (alone && last != null) {
                val name = when {
                    gesture.cancelled -> "kept"
                    last.discardArmed -> "discarded"
                    else -> "sent"
                }
                assertEquals(if (gesture.cancelled) CaptureStage.HandsFree else CaptureStage.Rest, landed, what)
                assertEquals(if (name == "sent") 1 else 0, session.detached - sentBefore, "$what: clips sent")
                assertEquals(if (name == "discarded") 1 else 0, session.discarded - discardedBefore, "$what: clips thrown away")
                played[name] = (played[name] ?: 0) + 1
            }
            checkRest(what)
            checkTicks(what)
            frames(random.nextInt(0, MAX_WAIT_FRAMES))
            checkRest(what)
            if (landed == CaptureStage.Looking) control.actions(CaptureActions()).camera()
            shots.ui.shots.forEach { shots.undo(it.key) }
            frames(1)
        }
        val wanted = if (cancels) listOf("kept", "sent") else listOf("sent", "discarded")
        if (seed == fixedSeed) assertTrue(wanted.all { (played[it] ?: 0) >= MIN_PLAYED }, "every landing is played: $played")
    }

    private fun checkRest(what: String) {
        val running = if (control.state.recording) 1 else 0
        assertEquals(session.started, session.detached + session.discarded + running, "$what: every recording ends once")
        assertEquals(added, session.detached + session.photographed, "$what: every order to send brings one shot")
    }

    private fun checkTicks(what: String) {
        val ticks = felt.filter { it == armed || it == disarmed }
        ticks.zipWithNext().forEach { (one, next) -> assertTrue(one != disarmed || next != disarmed, "$what: disarmed twice in a row") }
    }
}
