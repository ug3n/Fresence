package app.fresence.ui.room.clip

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.testPost
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.cancelTouch
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.math.abs
import kotlin.math.sign
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

private const val TWITCHY_SEED = 20261118
private const val CANCEL_SEED = 20261215
private const val CANCEL_TOUCHES = 150
private const val TWITCHY_TOUCHES = 150
private const val TWITCHY_MAX_WAIT_FRAMES = 45
private const val TWITCHY_MIN_PLAYED = 3
private const val REACH = 150f
private const val BUTTON_REACH = 12f
private const val FRAME_MS = 16L
private const val HOST = "clip-host"
private const val WIDTH = 360
private const val HEIGHT = 760
private const val STRETCH = 1.5f
private const val BOUNCE = 0.2f
private const val OFF_THE_BUTTON_ONE_IN = 6
private const val ON_THE_ROW_ONE_IN = 4
private const val HELD_AGAIN_ONE_IN = 3
private const val HELD_AGAIN_MAX_LEGS = 5
private const val HELD_AGAIN_REACH = 2f
private const val SETTLE_FRAMES = 60
private const val HELD_AGAIN_FRAMES = 20
private const val STOP = "Stop"
private val HOLD_PAST_DELAY = 200.milliseconds

private val swipeArmed = Haptic.SWIPE_ARMED.token.compose
private val swipeDisarmed = Haptic.SWIPE_DISARMED.token.compose
private val stageEnds = listOf(Haptic.CLIP_RELEASED.token.compose, Haptic.CLIP_CANCELLED.token.compose)

private class CountingRecorder : ClipRecorder {
    val sessions = mutableListOf<FakeClipSession>()
    val started get() = sessions.sumOf { it.started }
    val discarded get() = sessions.sumOf { it.discarded }
    override val permitted = true
    override suspend fun requestPermissions() = true

    @Composable
    override fun rememberSession(): ClipSession = remember { session() }

    private fun session() = FakeClipSession().also {
        it.records = false
        sessions += it
    }
}

/**
 * Rest states of the record gesture: recording held (HOLDING), hands-free (LOCKED), trashed (CANCELLED then IDLE),
 * held again (HOLDING from LOCKED, the recording running) and a tap (TAPPED then IDLE). A release on the armed trash
 * lands on CANCELLED, elsewhere after the start delay on LOCKED and before it on TAPPED. Direction is not asserted:
 * the release has no velocity, the trash is decided by where the finger is. The disc in LOCKED is not wired to a
 * press yet, so a press on it is driven through the model with random legs.
 */
@OptIn(ExperimentalTestApi::class)
class ClipGestureChaosTest : MainClockTest() {
    private val control = ClipControl()
    private val post by lazy { testPost() }
    private val recorder = CountingRecorder()
    private val felt = mutableListOf<HapticFeedbackType?>()
    private var taps = 0

    private fun ComposeUiTest.host() {
        mainClock.autoAdvance = false
        setContent {
            val haptics = Haptics(
                null,
                object : HapticFeedback {
                    override fun performHapticFeedback(hapticFeedbackType: HapticFeedbackType) {
                        felt += hapticFeedbackType
                    }
                },
            )
            MaterialTheme {
                CompositionLocalProvider(LocalHaptics provides haptics) {
                    WithRunner {
                        Box(Modifier.testTag(HOST).size(WIDTH.dp, HEIGHT.dp)) {
                            Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp)) {
                                ClipFab(recorder, control, menuOpen = false, onTap = { taps++ })
                            }
                            ClipOverlay(recorder, control, post)
                        }
                    }
                }
            }
        }
        mainClock.advanceTimeBy(FRAME_MS)
    }

    private fun ComposeUiTest.frames(count: Int) = repeat(count) { mainClock.advanceTimeBy(FRAME_MS) }

    @Test
    fun aSystemCancelOfAQuickPressOnTheFabIsNotATapAndLeavesNoHold() = runOnMainClock {
        host()
        val center = assertNotNull(control.fab).boundsInRoot().center
        onNodeWithTag(HOST).performTouchInput { down(center) }
        frames(3)
        cancelTouch(onNodeWithTag(HOST))
        frames(3)
        assertEquals(0, taps, "a cancelled press fired the tap")
        assertTrue(control.gesture.stage in listOf(ClipStage.CANCELLED, ClipStage.IDLE), "a cancelled press left ${control.gesture.stage}")
    }

    @Test
    fun aSystemCancelOfAHoldPastTheStartDelayOnTheFabDoesNotLockTheRecording() = runOnMainClock {
        host()
        val center = assertNotNull(control.fab).boundsInRoot().center
        onNodeWithTag(HOST).performTouchInput { down(center) }
        frames(((ClipStartDelay + HOLD_PAST_DELAY) / FRAME_MS.milliseconds).toInt())
        assertTrue(control.gesture.recording, "the hold had not started recording")
        cancelTouch(onNodeWithTag(HOST))
        frames(SETTLE_FRAMES)
        assertTrue(control.gesture.stage in listOf(ClipStage.CANCELLED, ClipStage.IDLE), "a cancelled hold left ${control.gesture.stage}")
        assertEquals(0, taps, "a cancelled hold fired the tap")
    }

    @Test
    fun aSystemCancelOfAHoldAgainOnTheStopDiscKeepsTheHandsFreeRecording() = runOnMainClock {
        host()
        handsFree()
        val disc = onNode(hasContentDescription(STOP))
        disc.performTouchInput { down(center) }
        frames(HELD_AGAIN_FRAMES)
        assertEquals(ClipStage.HOLDING, control.gesture.stage, "the disc was not held")
        cancelTouch(onNodeWithTag(HOST))
        frames(SETTLE_FRAMES)
        assertEquals(ClipStage.LOCKED, control.gesture.stage, "a cancelled hold of the stop disc left ${control.gesture.stage}")
        assertTrue(control.gesture.recording, "a cancelled hold of the stop disc stopped the recording")
        assertEquals(0, recorder.discarded, "a cancelled hold of the stop disc discarded the recording")
    }

    @Test
    fun aSystemCancelOfAQuickPressOnTheStopDiscKeepsRecording() = runOnMainClock {
        host()
        handsFree()
        onNode(hasContentDescription(STOP)).performTouchInput { down(center) }
        frames(2)
        cancelTouch(onNodeWithTag(HOST))
        frames(SETTLE_FRAMES)
        assertEquals(ClipStage.LOCKED, control.gesture.stage, "a cancelled press of the stop disc left ${control.gesture.stage}")
        assertTrue(control.gesture.recording, "a cancelled press of the stop disc stopped the recording")
    }

    private fun ComposeUiTest.handsFree() {
        val center = assertNotNull(control.fab).boundsInRoot().center
        onNodeWithTag(HOST).performTouchInput { down(center) }
        frames(((ClipStartDelay + HOLD_PAST_DELAY) / FRAME_MS.milliseconds).toInt())
        onNodeWithTag(HOST).performTouchInput { up() }
        frames(SETTLE_FRAMES)
        assertEquals(ClipStage.LOCKED, control.gesture.stage, "the recording did not go hands-free")
        assertTrue(control.gesture.recording)
    }

    @Test
    fun twitchyTouchesLandOnHandsFreeTheTrashOrATapAndTickInTurn() {
        val touches = twitchyTouches(TWITCHY_TOUCHES)
        runOnMainClock(testTimeout = twitchyTimeout(touches)) { twitchyRecording(touches, TWITCHY_SEED, cancels = false) }
    }

    @Test
    fun twitchyTouchesCancelledByTheSystemNeverTapLockOrDeleteTheHandsFreeRecording() {
        val touches = twitchyTouches(CANCEL_TOUCHES)
        runOnMainClock(testTimeout = twitchyTimeout(touches)) { twitchyRecording(touches, CANCEL_SEED, cancels = true) }
    }

    private fun ComposeUiTest.twitchyRecording(touches: Int, fixedSeed: Int, cancels: Boolean) {
        host()
        val seed = twitchySeed(fixedSeed)
        val random = Random(seed)
        val fab = assertNotNull(control.fab).boundsInRoot()
        val anchor = fab.center
        val fabArea = fab
        val buttons = Rect(anchor.x - 160f, anchor.y - 28f, anchor.x + 160f, anchor.y + 28f)
        val playedLandings = mutableMapOf("handsFree" to 0, "trashed" to 0, "heldAgain" to 0, "tapped" to 0, "kept" to 0)
        val played = mutableMapOf("deleted" to 0, "stopped" to 0, "trashedHeldAgain" to 0)
        val cancelled = mutableMapOf("fresh" to 0, "handsFree" to 0)
        var episodes = 0
        var recorded = 0
        var recordedSeen = false
        var lastStage = ClipStage.IDLE
        var tickArmed = false
        var ticksChecked = 0
        var previous = ""

        fun observe() {
            val g = control.gesture
            if (g.stage == ClipStage.HOLDING && lastStage != ClipStage.HOLDING && lastStage != ClipStage.LOCKED) {
                episodes++
                recordedSeen = false
            }
            if (g.recording && !recordedSeen) {
                recorded++
                recordedSeen = true
            }
            lastStage = g.stage
        }

        var extent = Offset.Zero
        var side = Offset.Zero

        fun knobFault(): String? {
            val knob = control.pull.value
            val stage = control.gesture.stage
            if (stage == ClipStage.HOLDING) {
                val target = Offset(control.gesture.knobX, control.gesture.knobY) * ClipSwipeThreshold.value
                extent = Offset(maxOf(extent.x, abs(knob.x), abs(target.x)), maxOf(extent.y, abs(knob.y), abs(target.y)))
                side = Offset(if (target.x != 0f) sign(target.x) else side.x, if (target.y != 0f) sign(target.y) else side.y)
                val stretch = ClipSwipeThreshold.value * STRETCH + 1f
                return "the knob is at $knob past the stretch $stretch".takeIf { abs(knob.x) > stretch || abs(knob.y) > stretch }
            }
            if (knob == Offset.Zero && !control.pull.isRunning) {
                extent = Offset.Zero
                return null
            }
            val past = Offset(-knob.x * side.x, -knob.y * side.y)
            val allowed = extent * BOUNCE + Offset(1f, 1f)
            return "the knob is at $knob past the rest, the spring of an extent $extent allows $allowed".takeIf { past.x > allowed.x || past.y > allowed.y }
        }

        fun checkTicks(what: String) {
            for (index in ticksChecked until felt.size) {
                when (felt[index]) {
                    swipeArmed -> {
                        assertTrue(!tickArmed, "$what ticks armed twice in a row, ticks ${felt.drop(ticksChecked)}")
                        tickArmed = true
                    }
                    swipeDisarmed -> {
                        assertTrue(tickArmed, "$what ticks disarmed with nothing armed, ticks ${felt.drop(ticksChecked)}")
                        tickArmed = false
                    }
                    in stageEnds -> tickArmed = false
                }
            }
            ticksChecked = felt.size
        }

        fun settle(what: String) {
            var still = control.gesture
            var steady = 0
            repeat(random.nextInt(0, TWITCHY_MAX_WAIT_FRAMES)) {
                frames(1)
                observe()
                val g = control.gesture
                val knob = control.pull.value
                assertEquals(null, knobFault(), what)
                steady = if (g == still) steady + 1 else 0
                still = g
                if (steady >= 2 && !control.pull.isRunning && g.stage in listOf(ClipStage.IDLE, ClipStage.LOCKED)) {
                    assertEquals(Offset.Zero, knob, "$what rests at ${g.stage} with the knob away from the button")
                    assertTrue(!g.trashArmed, "$what rests at ${g.stage} armed")
                    assertEquals(recorded, recorder.started, "$what rests at ${g.stage}, ${recorder.started} sessions started for $recorded recordings")
                    if (g.stage == ClipStage.IDLE) {
                        assertEquals(episodes, recorder.discarded, "$what rests idle after $episodes holds, the session was closed ${recorder.discarded} times")
                    } else {
                        assertEquals(episodes - 1, recorder.discarded, "$what rests locked in hold $episodes, closed ${recorder.discarded} sessions")
                        val held = control.now - g.pressedAt
                        assertTrue(g.recording || held < ClipStartDelay + (FRAME_MS * 4).milliseconds, "$what rests locked and not recording after $held")
                    }
                }
            }
        }

        fun holdAgain(touch: Int): String {
            val reach = ClipSwipeThreshold.value
            control.press()
            frames(1)
            observe()
            val legs = random.nextInt(1, HELD_AGAIN_MAX_LEGS)
            val text = "held again with $legs legs"
            val faults = mutableListOf<String>()
            var holding = control.gesture
            repeat(legs) {
                val x = (random.nextFloat() * 2f - 1f) * HELD_AGAIN_REACH * reach
                val y = (random.nextFloat() * 2f - 1f) * HELD_AGAIN_REACH * reach
                control.drag(x, y, reach)
                frames(random.nextInt(1, 4))
                observe()
                if (control.gesture.stage == ClipStage.HOLDING) holding = control.gesture
                knobFault()?.let { faults += it }
            }
            val what = "touch $touch of seed $seed, $text"
            assertEquals(listOf(), faults, what)
            assertTrue(holding.recording, "$what, pressing the disc while hands-free must keep the recording running")
            control.release()
            frames(1)
            observe()
            val expected = if (holding.trashArmed) ClipStage.CANCELLED else ClipStage.LOCKED
            val allowed = if (expected == ClipStage.LOCKED) listOf(expected) else listOf(expected, ClipStage.IDLE)
            assertTrue(control.gesture.stage in allowed, "$what lands on ${control.gesture.stage}, a release with trash ${holding.trashArmed} is $expected")
            val name = if (expected == ClipStage.LOCKED) "heldAgain" else "trashedHeldAgain"
            if (expected == ClipStage.LOCKED) playedLandings[name] = playedLandings.getValue(name) + 1 else played[name] = played.getValue(name) + 1
            return text
        }

        repeat(touches) { touch ->
            val stageBefore = control.gesture.stage
            if (stageBefore == ClipStage.LOCKED && random.nextInt(HELD_AGAIN_ONE_IN) == 0) {
                previous = holdAgain(touch)
                settle("touch $touch of seed $seed, $previous")
                checkTicks("touch $touch of seed $seed, $previous")
                return@repeat
            }
            val origin = when {
                stageBefore == ClipStage.LOCKED && random.nextInt(ON_THE_ROW_ONE_IN) != 0 -> buttons
                random.nextInt(OFF_THE_BUTTON_ONE_IN) == 0 -> null
                else -> fabArea
            }
            var holding: ClipGesture? = null
            val faults = mutableListOf<String>()
            val tapsBefore = taps
            val gesture = twitch(onNodeWithTag(HOST), random, if (origin == buttons) BUTTON_REACH else REACH, origin, cancels = cancels) {
                observe()
                if (control.gesture.stage == ClipStage.HOLDING) holding = control.gesture
                knobFault()?.let { faults += it }
            }
            val what = "touch $touch of seed $seed, ${gesture.text}, from $stageBefore, ${control.gesture.stage} after the up (the touch before: $previous)"
            assertEquals(listOf(), faults, what)
            val released = holding
            if (gesture.cancelled) {
                assertEquals(tapsBefore, taps, "$what: a cancelled touch fired the tap")
                val landed = control.gesture.stage
                if (stageBefore == ClipStage.IDLE) {
                    assertTrue(landed == ClipStage.CANCELLED || landed == ClipStage.IDLE, "$what: a cancelled hold of a fresh recording landed on $landed")
                    cancelled["fresh"] = cancelled.getValue("fresh") + 1
                } else if (stageBefore == ClipStage.LOCKED && "second finger" !in gesture.text) {
                    assertEquals(ClipStage.LOCKED, landed, "$what: a cancelled touch changed the hands-free recording to $landed")
                    assertTrue(control.gesture.recording, "$what: a cancelled touch stopped the hands-free recording")
                    cancelled["handsFree"] = cancelled.getValue("handsFree") + 1
                }
            } else if (released != null) {
                val expected = when {
                    released.trashArmed -> ClipStage.CANCELLED
                    released.recording -> ClipStage.LOCKED
                    else -> ClipStage.TAPPED
                }
                val allowed = if (expected == ClipStage.LOCKED) listOf(expected) else listOf(expected, ClipStage.IDLE)
                val landed = control.gesture.stage
                val armed = "trash ${released.trashArmed}, recording ${released.recording}"
                assertTrue(landed in allowed, "$what lands on $landed, a release with $armed is $expected")
                val name = when (expected) {
                    ClipStage.LOCKED -> "handsFree"
                    ClipStage.CANCELLED -> "trashed"
                    else -> "tapped"
                }
                playedLandings[name] = playedLandings.getValue(name) + 1
            } else if (stageBefore == ClipStage.LOCKED && control.gesture.stage == ClipStage.LOCKED) {
                playedLandings["kept"] = playedLandings.getValue("kept") + 1
            }
            if (stageBefore == ClipStage.LOCKED && released == null) {
                when (control.gesture.stage) {
                    ClipStage.CANCELLED -> played["deleted"] = played.getValue("deleted") + 1
                    ClipStage.REVIEWING -> played["stopped"] = played.getValue("stopped") + 1
                    else -> {}
                }
            }
            settle(what)
            checkTicks(what)
            previous = gesture.text
        }
        frames(20)
        checkTicks("the end of seed $seed")
        mainClock.autoAdvance = true
        waitForIdle()
        if (seed == fixedSeed && cancels) {
            assertTrue(cancelled.values.all { it >= 1 }, "every cancelled touch is played: $cancelled")
        } else if (seed == fixedSeed) {
            assertTrue(playedLandings.values.all { it >= TWITCHY_MIN_PLAYED }, "every landing is played: $playedLandings")
            assertTrue(played.values.all { it >= 1 }, "every hands-free button and hold again is played: $played")
        }
    }
}
