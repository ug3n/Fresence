@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.room

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.runOnMainClock
import app.fresence.ui.app.testPost
import app.fresence.ui.platform.ClipRecorder
import app.fresence.ui.platform.ClipSession
import app.fresence.ui.platform.FakeClipSession
import app.fresence.ui.room.clip.CLIP_FOCUS_TAG
import app.fresence.ui.room.clip.ClipControl
import app.fresence.ui.room.clip.ClipFab
import app.fresence.ui.room.clip.ClipOverlay
import app.fresence.ui.room.clip.ClipStage
import app.fresence.ui.room.clip.ClipStartDelay
import app.fresence.ui.room.clip.ClipSwipeThreshold
import app.fresence.uikit.cancelTouch
import app.fresence.uikit.topmostClickable
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private const val SEED = 20261122
private const val CANCEL_SEED = 20261215
private const val CANCEL_ONE_IN = 5
private const val CANCEL_START = -1
private const val CANCEL_LOCKED = -1
private const val CANCEL_HOLD_MS = 1200L
private const val TOUCHES = 130
private const val FRAME_MS = 16L
private const val HOST = "clip-host"
private const val PREVIEW = "clip-preview"
private const val STOP = "Stop"
private const val DELETE = "Delete"
private const val SEND = "Send"
private const val DONE = "Done"
private const val EDIT = "Edit"
private const val RECORD_MORE = "Record more"
private const val WIDTH = 360
private const val HEIGHT = 760
private const val REACH = 150f
private const val MAX_WAIT_FRAMES = 30
private const val SETTLE_FRAMES = 90
private const val MAX_TRANSIENT_FRAMES = 400
private const val STOP_TAP_MAX_MS = 150L
private const val STOP_TAP_SAFE_MS = 200L
private const val HOLD_SAFE_MS = 320L
private const val SLOP_MARGIN = 1.5f
private const val LONG_TAKE_SECONDS = 40
private const val MAX_PREVIEW_STEP_DP = 2f
private const val PREVIEW_WARMUP_FRAMES = 3
private const val FOCUS_TOLERANCE = 0.01f
private const val RING_FRAMES = 3
private const val RESUME_DEAD_FRAMES = 2
private const val LATE_TAP_FRAMES = 14
private val Live = setOf(ClipStage.HOLDING, ClipStage.LOCKED, ClipStage.REVIEWING)

@OptIn(ExperimentalTestApi::class)
abstract class ClipHandsFreeRig : MainClockTest() {
    protected fun runPixelless(testTimeout: Duration = 60.seconds, block: ComposeUiTest.() -> Unit) = runOnMainClock(testTimeout = testTimeout) { block() }

    protected val back = TestBack()
    protected val control = ClipControl()
    protected val clock = DemoClock()
    protected val sample = SampleAgent(clock)
    protected val posted = mutableListOf<LocalFile>()
    protected var taps = 0
    protected var takeNo = 0
    protected var slop = 0f
    protected val focuses = mutableListOf<Offset>()

    protected val agent = object : Agent by sample {
        override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
            posted += file
            return sample.post(file, kind, rooms, ttl, notify)
        }
    }

    protected val post by lazy { testPost(agent) }

    protected val session = FakeClipSession { control.now }.apply {
        maxZoom = 5f
        viewfinder = { Box(it.testTag(PREVIEW)) }
        onFocus = {
            assertEquals(ClipStage.LOCKED, control.gesture.stage, "the camera focused outside hands-free")
            focuses += it
        }
        takeFile = { "take-$takeNo.mp4" }
        sentFile = { "clip-$it.mp4" }
    }
    protected var maxZoom by session::maxZoom

    protected val recorder = object : ClipRecorder {
        override val permitted = true

        override suspend fun requestPermissions() = true

        @Composable
        override fun rememberSession(): ClipSession = session
    }

    protected fun ComposeUiTest.host() {
        mainClock.autoAdvance = false
        setContent {
            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(back)
                onDispose { dispatcher.removeInput(back) }
            }
            slop = LocalViewConfiguration.current.touchSlop
            MaterialTheme(colorScheme = darkColorScheme()) {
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
        mainClock.advanceTimeBy(FRAME_MS)
    }

    protected fun ComposeUiTest.shows(matcher: SemanticsMatcher) = onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    protected fun sendPill() = hasText(SEND) and hasClickAction()

    protected fun ComposeUiTest.chaos(touches: Int, fixedSeed: Int, cancels: Boolean) {
        host()
        val seed = twitchySeed(fixedSeed)
        val random = Random(seed)
        val fab = checkNotNull(control.fab).boundsInRoot()
        val host = onNodeWithTag(HOST)
        var inputs = 0
        var takes = 0
        var tapped = 0
        var reviews = 0
        var recordings = 0
        var resumes = 0
        var cancelledTouches = 0
        var what = "start"
        var previous = control.gesture
        var elapsedBefore = Duration.ZERO
        val seen = mutableMapOf<String, Int>()
        val presence = mutableMapOf<String, MutableList<Boolean>>()
        var previewBefore: Rect? = null
        var liveFrames = 0
        var reviewFadingAtTouch = false
        var framesSinceResume = Int.MAX_VALUE

        fun disc(): Rect? = onAllNodes(hasContentDescription(STOP)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot

        fun inner(rect: Rect): Rect = Rect(rect.center - Offset(rect.width / 4f, rect.height / 4f), rect.center + Offset(rect.width / 4f, rect.height / 4f))

        fun centerOf(matcher: SemanticsMatcher): Offset? = onAllNodes(matcher).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.center

        fun pops(name: String, shown: Boolean) {
            val history = presence.getOrPut(name) { mutableListOf() }
            history += shown
            if (history.size >= 3) {
                val (a, b, c) = history.takeLast(3)
                assertTrue(!(a == c && a != b), "$what: $name ${if (a) "left and came back" else "showed for one frame"} within 3 frames")
            }
        }

        fun logic() {
            val g = control.gesture
            val before = previous
            if (before.stage == ClipStage.IDLE && g.stage == ClipStage.HOLDING) {
                takes++
                takeNo++
                elapsedBefore = Duration.ZERO
            }
            if (g.recording && !before.recording) recordings++
            if (g.stage == ClipStage.REVIEWING && before.stage != ClipStage.REVIEWING) reviews++
            framesSinceResume = if (before.stage == ClipStage.REVIEWING && g.stage == ClipStage.LOCKED) 1 else minOf(framesSinceResume, Int.MAX_VALUE - 1) + 1
            if (before.stage == ClipStage.REVIEWING && g.stage == ClipStage.LOCKED) {
                resumes++
                assertEquals(before.recorded, g.recorded, "$what: Record more did not continue from the paused length")
                assertTrue(g.recording, "$what: Record more is not recording")
            }
            assertTrue(!(before.stage == ClipStage.HOLDING && g.stage == ClipStage.REVIEWING), "$what: a hold went straight to the send step")
            assertTrue(!(before.stage == ClipStage.REVIEWING && g.stage == ClipStage.HOLDING), "$what: the send step went straight to a hold")
            assertTrue(
                !(before.stage in setOf(ClipStage.HOLDING, ClipStage.LOCKED) && g.stage == ClipStage.SENT),
                "$what: a recording was sent without the send step",
            )
            if (before.recording && !g.recording) {
                assertTrue(
                    g.stage in setOf(ClipStage.REVIEWING, ClipStage.CANCELLED, ClipStage.IDLE),
                    "$what: the recording stopped, ${before.stage} to ${g.stage}",
                )
            }
            if (g.stage in Live) {
                val elapsed = control.elapsed
                assertTrue(elapsed + 1.milliseconds >= elapsedBefore, "$what: the take went back from $elapsedBefore to $elapsed")
                elapsedBefore = elapsed
            }
            previous = g
        }

        fun visuals() {
            val g = control.gesture
            pops("Stop", shows(hasContentDescription(STOP)))
            if (!reviewFadingAtTouch) pops("Send", shows(sendPill()))
            if (!reviewFadingAtTouch) pops("Record more", shows(hasText(RECORD_MORE)))
            pops("focus ring", shows(hasTestTag(CLIP_FOCUS_TAG)))
            val preview = onAllNodes(hasTestTag(PREVIEW)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot
            val steady = g.stage in Live && previous.stage in Live
            liveFrames = if (steady) liveFrames + 1 else 0
            val last = previewBefore
            if (steady && preview != null && last != null && liveFrames > PREVIEW_WARMUP_FRAMES) {
                val step = listOf(preview.left - last.left, preview.top - last.top, preview.right - last.right, preview.bottom - last.bottom).maxOf { abs(it) }
                assertTrue(step <= MAX_PREVIEW_STEP_DP, "$what: the preview jumped $step dp in one frame, $last to $preview")
            }
            previewBefore = if (steady) preview else null
        }

        fun observe() {
            logic()
            visuals()
        }

        fun rest() {
            val g = control.gesture
            assertTrue(g.stage in setOf(ClipStage.LOCKED, ClipStage.REVIEWING, ClipStage.IDLE), "$what rests at ${g.stage}")
            assertEquals(recordings, session.started, "$what rests at ${g.stage}, ${session.started} sessions started for $recordings recordings")
            assertEquals(reviews, session.paused, "$what rests at ${g.stage}, ${session.paused} pauses for $reviews send steps")
            if (g.stage == ClipStage.LOCKED) assertTrue(g.recording && !g.trashArmed, "$what rests hands-free and not recording")
            if (g.stage == ClipStage.REVIEWING) assertTrue(shows(sendPill()), "$what rests at the send step with no Send pill")
        }

        fun frames(count: Int) = repeat(count) {
            mainClock.advanceTimeBy(FRAME_MS)
            observe()
        }

        fun wait() {
            var steady = 0
            var still = control.gesture
            repeat(random.nextInt(0, MAX_WAIT_FRAMES + 1)) {
                frames(1)
                val g = control.gesture
                steady = if (g == still) steady + 1 else 0
                still = g
                if (steady >= SETTLE_FRAMES) rest()
            }
        }

        fun touch(name: String, act: () -> Unit) {
            what = "touch $inputs of seed $seed, take $takes, ${control.gesture.stage}, $name"
            reviewFadingAtTouch = control.gesture.stage == ClipStage.LOCKED && shows(sendPill())
            seen[name.substringBefore(' ')] = (seen[name.substringBefore(' ')] ?: 0) + 1
            inputs++
            act()
        }

        fun settle(stage: ClipStage, text: String) {
            var guard = 0
            while (control.gesture.stage != stage && guard++ < MAX_TRANSIENT_FRAMES) frames(1)
            assertEquals(stage, control.gesture.stage, "$what: $text")
        }

        fun leave() {
            var guard = 0
            while (control.gesture.stage != ClipStage.IDLE && control.gesture.stage != ClipStage.LOCKED && control.gesture.stage != ClipStage.REVIEWING &&
                guard++ < MAX_TRANSIENT_FRAMES
            ) {
                frames(1)
            }
            if (control.gesture.stage == ClipStage.IDLE) {
                frames(SETTLE_FRAMES)
                assertEquals(takes, session.finished + session.discarded, "$what: $takes takes, ${session.finished} sent, ${session.discarded} discarded")
                assertEquals(session.finished, posted.size, "$what: ${session.finished} finished clips, ${posted.size} posted")
                assertEquals(posted.distinct(), posted, "$what: a clip was posted twice")
                assertEquals(tapped, taps, "$what: $tapped taps of the button, $taps reached it")
                assertTrue(!shows(hasContentDescription(STOP)) && !shows(sendPill()) && !shows(hasText(EDIT)), "$what: controls stay after the overlay left")
            }
        }

        fun tapAt(at: Offset, ms: Long) {
            onRoot().performTouchInput { down(at) }
            repeat((ms / FRAME_MS).toInt().coerceAtLeast(1)) { frames(1) }
            onRoot().performTouchInput { up() }
            frames(1)
        }

        fun holdAt(at: Offset, ms: Long, slide: Offset = Offset.Zero) {
            onRoot().performTouchInput { down(at) }
            frames(2)
            if (slide != Offset.Zero) {
                val steps = 4
                for (step in 1..steps) {
                    onRoot().performTouchInput { moveTo(at + slide * (step.toFloat() / steps)) }
                    frames(1)
                }
            }
            frames((ms / FRAME_MS).toInt())
            onRoot().performTouchInput { up() }
            frames(1)
        }

        fun pointIn(rect: Rect) = Offset(
            rect.left + rect.width * (0.2f + 0.6f * random.nextFloat()),
            rect.top + rect.height * (0.2f + 0.6f * random.nextFloat()),
        )

        fun startTake() {
            val reach = ClipSwipeThreshold.value
            when (if (cancels && random.nextInt(CANCEL_ONE_IN) == 0) CANCEL_START else random.nextInt(8)) {
                CANCEL_START -> touch("hold and cancelled") {
                    val at = pointIn(fab)
                    onRoot().performTouchInput { down(at) }
                    frames(random.nextInt(1, (CANCEL_HOLD_MS / FRAME_MS).toInt()))
                    val kept = control.elapsed > Duration.ZERO
                    cancelTouch(host)
                    settle(if (kept) ClipStage.LOCKED else ClipStage.IDLE, "a system cancel of a hold on the button, recorded=$kept")
                    cancelledTouches++
                }
                0 -> touch("tap on the button") {
                    tapped++
                    tapAt(pointIn(fab), random.nextLong(30L, ClipStartDelay.inWholeMilliseconds - 120L))
                    settle(ClipStage.IDLE, "a short press on the button did not end as a tap")
                }
                1 -> touch("hold and slide to the trash") {
                    holdAt(pointIn(fab), random.nextLong(700L, 1300L), Offset(-reach * 1.4f, 0f))
                    settle(ClipStage.IDLE, "a hold released on the trash did not delete the take")
                }
                else -> touch("hold and let go") {
                    val slide = if (random.nextBoolean()) Offset(reach * random.nextFloat() * 1.6f, 0f) else Offset.Zero
                    holdAt(pointIn(fab), random.nextLong(700L, 1400L), slide)
                    assertEquals(ClipStage.LOCKED, control.gesture.stage, "$what: the lift did not keep recording hands-free")
                    assertTrue(control.gesture.recording, "$what: the lift stopped the recording")
                }
            }
            leave()
            wait()
        }

        fun lockedTouch() {
            val stopBounds = disc()
            val handsFreeSince = control.gesture.recorded
            val long = control.elapsed > LONG_TAKE_SECONDS.seconds
            checkNotNull(stopBounds) { "$what: hands-free shows no Stop disc" }
            val target = inner(stopBounds)
            assertEquals(STOP, topmostClickable(target.center), "$what: a press on the Stop disc lands on another layer")
            val choice = if (long) {
                0
            } else if (cancels && random.nextInt(CANCEL_ONE_IN) == 0) {
                CANCEL_LOCKED
            } else {
                random.nextInt(22)
            }
            when {
                choice == CANCEL_LOCKED -> touch("hold again and cancelled") {
                    onRoot().performTouchInput { down(pointIn(target)) }
                    frames(random.nextInt(1, (CANCEL_HOLD_MS / FRAME_MS).toInt()))
                    cancelTouch(host)
                    frames(SETTLE_FRAMES)
                    assertEquals(ClipStage.LOCKED, control.gesture.stage, "$what: a system cancel of the disc went to ${control.gesture.stage}")
                    assertTrue(
                        control.gesture.recording && control.gesture.recorded == handsFreeSince,
                        "$what: a system cancel of the disc broke the recording",
                    )
                    cancelledTouches++
                }
                choice < 4 -> touch("stop tap") {
                    tapAt(pointIn(target), random.nextLong(10L, STOP_TAP_MAX_MS))
                    settle(ClipStage.REVIEWING, "Stop did not land on the send step")
                    repeat(SETTLE_FRAMES) { frames(1) }
                    assertTrue(shows(sendPill()), "$what: the send step shows no Send pill after Stop")
                }
                choice < 8 -> touch("hold again and let go") {
                    holdAt(
                        pointIn(target),
                        random.nextLong(HOLD_SAFE_MS, 1500L),
                        if (random.nextBoolean()) Offset(random.nextFloat() * ClipSwipeThreshold.value, 0f) else Offset.Zero,
                    )
                    assertEquals(ClipStage.LOCKED, control.gesture.stage, "$what: letting go of the disc did not go back to hands-free")
                    assertTrue(control.gesture.recording && control.gesture.recorded == handsFreeSince, "$what: the recording broke on a second hold")
                }
                choice < 10 -> touch("hold again and trash") {
                    holdAt(pointIn(target), random.nextLong(HOLD_SAFE_MS, 900L), Offset(-ClipSwipeThreshold.value * 1.4f, 0f))
                    settle(ClipStage.IDLE, "a second hold released on the trash did not delete the take")
                }
                choice < 15 -> touch("twitch on the disc") {
                    val start = control.now
                    var held = false
                    var trash = false
                    val gesture = twitch(host, random, REACH, target, press = if (random.nextBoolean()) random.nextLong(0L, 700L) else 0L, cancels = cancels) {
                        observe()
                        if (control.gesture.stage == ClipStage.HOLDING) {
                            held = true
                            trash = control.gesture.trashArmed
                        }
                    }
                    val duration = control.now - start
                    val stage = control.gesture.stage
                    what = "$what (${gesture.text}), $duration, $stage after the up"
                    when {
                        gesture.cancelled -> {
                            assertEquals(ClipStage.LOCKED, stage, "$what: a system cancel of a touch on the disc ended at $stage")
                            assertTrue(
                                control.gesture.recording && control.gesture.recorded == handsFreeSince,
                                "$what: a system cancel of a touch on the disc broke the recording",
                            )
                        }
                        held && trash -> assertTrue(
                            stage == ClipStage.CANCELLED || stage == ClipStage.IDLE,
                            "$what: a release on the trash did not delete the take",
                        )
                        held -> assertEquals(ClipStage.LOCKED, stage, "$what: letting go after a hold went to $stage")
                        stage == ClipStage.REVIEWING -> assertTrue(
                            duration <= STOP_TAP_SAFE_MS.milliseconds + (FRAME_MS * 4).milliseconds && gesture.farthest <= slop * SLOP_MARGIN,
                            "$what: a touch of $duration moving ${gesture.farthest} px stopped the recording",
                        )
                        gesture.tapped -> assertEquals(ClipStage.REVIEWING, stage, "$what: a tap on the disc did not stop")
                        else -> assertEquals(ClipStage.LOCKED, stage, "$what: a touch on the disc ended at $stage")
                    }
                }
                choice < 18 -> touch("twitch anywhere") {
                    var held = false
                    val gesture = twitch(host, random, REACH, null, cancels = cancels) {
                        observe()
                        if (control.gesture.stage == ClipStage.HOLDING) held = true
                    }
                    val stage = control.gesture.stage
                    what = "$what (${gesture.text}), $stage after the up"
                    if (gesture.cancelled) assertEquals(ClipStage.LOCKED, stage, "$what: a system cancel ended at $stage")
                    val onDisc = stopBounds.inflate(slop).contains(gesture.start)
                    if (!onDisc) {
                        assertTrue(
                            !held && stage != ClipStage.REVIEWING,
                            "$what: a touch off the disc ${if (held) "held" else "stopped"} the recording",
                        )
                    }
                    assertTrue(stage in setOf(ClipStage.LOCKED, ClipStage.REVIEWING, ClipStage.CANCELLED, ClipStage.IDLE), "$what: ended at $stage")
                }
                choice < 19 -> touch("back") {
                    back.back()
                    settle(ClipStage.IDLE, "back from hands-free did not delete the take")
                }
                choice < 21 -> touch("focus tap") {
                    val preview =
                        checkNotNull(onAllNodes(hasTestTag(PREVIEW)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot) { "$what: hands-free shows no preview" }
                    val at = pointIn(preview)
                    val before = focuses.size
                    val framesBeforeTap = framesSinceResume
                    tapAt(at, random.nextLong(10L, STOP_TAP_MAX_MS))
                    assertEquals(ClipStage.LOCKED, control.gesture.stage, "$what: a tap on the preview left hands-free")
                    assertTrue(control.gesture.recording && control.gesture.recorded == handsFreeSince, "$what: a tap on the preview broke the recording")
                    if (framesBeforeTap < RESUME_DEAD_FRAMES) return@touch
                    assertEquals(before + 1, focuses.size, "$what: a tap on the preview did not focus once")
                    val expected = Offset((at.x - preview.left) / preview.width, (at.y - preview.top) / preview.height)
                    assertTrue((focuses.last() - expected).getDistance() < FOCUS_TOLERANCE, "$what: focused at ${focuses.last()}, tapped at $expected")
                    frames(RING_FRAMES)
                    assertTrue(shows(hasTestTag(CLIP_FOCUS_TAG)), "$what: no focus ring after a tap on the preview")
                }
                else -> touch("delete corner") {
                    val at = centerOf(hasContentDescription(DELETE))
                    if (at == null) {
                        frames(1)
                    } else {
                        tapAt(at, FRAME_MS)
                        settle(ClipStage.IDLE, "Delete did not leave the overlay")
                    }
                }
            }
            leave()
            wait()
        }

        fun reviewTouch() {
            val before = control.gesture
            when (val choice = random.nextInt(20)) {
                in 0..8 -> touch("record more") {
                    val at = centerOf(hasText(RECORD_MORE))
                    if (at != null && before.resumable && !shows(hasText(DONE))) {
                        tapAt(at, random.nextLong(30L, 120L))
                        settle(ClipStage.LOCKED, "Record more did not go back to recording")
                        assertEquals(before.recorded, control.gesture.recorded, "$what: Record more started a new take")
                        assertTrue(control.gesture.recording, "$what: Record more is not recording")
                    } else {
                        frames(1)
                    }
                }
                in 9..10 -> touch("send") {
                    val at = centerOf(sendPill())
                    if (at != null) tapAt(at, random.nextLong(30L, 120L)) else frames(1)
                }
                in 11..12 -> touch("edit or done") {
                    val at = centerOf(hasText(DONE)) ?: centerOf(hasText(EDIT))
                    if (at != null) tapAt(at, random.nextLong(30L, 120L)) else frames(1)
                }
                in 13..14 -> touch("back") {
                    val editing = shows(hasText(DONE))
                    back.back()
                    frames(3)
                    if (!editing &&
                        before.resumable
                    ) {
                        assertEquals(ClipStage.LOCKED, control.gesture.stage, "$what: back from the send step did not go to hands-free")
                    }
                    if (editing) assertEquals(ClipStage.REVIEWING, control.gesture.stage, "$what: back from the editor left the send step")
                }
                else -> touch("twitch anywhere $choice") {
                    val gesture = twitch(host, random, REACH, null, cancels = cancels) { observe() }
                    what = "$what (${gesture.text}), ${control.gesture.stage} after the up"
                    assertTrue(control.gesture.stage != ClipStage.HOLDING, "$what: a touch on the send step held the recording")
                }
            }
            leave()
            wait()
        }

        var transient = 0
        while (inputs < touches) {
            when (control.gesture.stage) {
                ClipStage.IDLE -> startTake()
                ClipStage.LOCKED -> lockedTouch()
                ClipStage.REVIEWING -> reviewTouch()
                else -> {
                    frames(1)
                    assertTrue(transient++ < MAX_TRANSIENT_FRAMES * 4, "$what: the gesture is stuck at ${control.gesture.stage}")
                }
            }
            if (control.gesture.stage in setOf(ClipStage.LOCKED, ClipStage.REVIEWING, ClipStage.IDLE)) transient = 0
        }
        assertTrue(seen.keys.containsAll(listOf("tap", "hold", "stop", "record", "send", "twitch", "focus")), "inputs played: $seen")
        assertTrue(resumes > 0 && reviews > 0, "reviews $reviews, record more $resumes: $seen")
        if (cancels && seed == fixedSeed) assertTrue(cancelledTouches > 0, "no system cancel was played")
        mainClock.autoAdvance = true
        waitForIdle()
    }
}

@OptIn(ExperimentalTestApi::class)
class ClipHandsFreeChaosTest : ClipHandsFreeRig() {
    @Test
    fun twitchyHoldReleaseHoldAgainStopAndRecordMoreNeverStopOnALiftAndResumeTheSameTake() {
        val touches = twitchyTouches(TOUCHES)
        runPixelless(twitchyTimeout(touches)) { chaos(touches, SEED, cancels = false) }
    }

    @Test
    fun twitchyTouchesCancelledByTheSystemNeverStopDeleteOrLockAHandsFreeTake() {
        val touches = twitchyTouches(TOUCHES)
        runPixelless(twitchyTimeout(touches)) { chaos(touches, CANCEL_SEED, cancels = true) }
    }

    @Test
    fun stoppingARecordingOnACameraWithoutZoomStepsKeepsThePreviewInPlace() = runPixelless {
        maxZoom = 1f
        host()
        control.press()
        repeat(120) { mainClock.advanceTimeBy(FRAME_MS) }
        control.release()
        repeat(90) { mainClock.advanceTimeBy(FRAME_MS) }
        val before = onNodeWithTag(PREVIEW).fetchSemanticsNode().boundsInRoot
        onNode(hasContentDescription(STOP)).performTouchInput { click() }
        repeat(90) {
            mainClock.advanceTimeBy(FRAME_MS)
            assertEquals(before, onNodeWithTag(PREVIEW).fetchSemanticsNode().boundsInRoot, "the preview moved ${it + 1} frames after Stop")
        }
        assertEquals(ClipStage.REVIEWING, control.gesture.stage)
    }

    @Test
    fun aTapOnThePreviewInHandsFreeFocusesThereShowsARingThatFadesAndKeepsRecording() = runPixelless {
        host()
        control.press()
        repeat(120) { mainClock.advanceTimeBy(FRAME_MS) }
        control.release()
        repeat(90) { mainClock.advanceTimeBy(FRAME_MS) }
        val preview = onNodeWithTag(PREVIEW).fetchSemanticsNode().boundsInRoot
        val recorded = control.gesture.recorded
        onNodeWithTag(PREVIEW).performTouchInput { click(Offset(width * 0.25f, height * 0.75f)) }
        repeat(10) { mainClock.advanceTimeBy(FRAME_MS) }
        assertEquals(1, focuses.size, "focused $focuses for one tap")
        assertTrue((focuses.single() - Offset(0.25f, 0.75f)).getDistance() < FOCUS_TOLERANCE, "focused at $focuses in $preview")
        onNodeWithTag(CLIP_FOCUS_TAG).assertExists("no focus ring after the tap")
        assertTrue(
            control.gesture.stage == ClipStage.LOCKED && control.gesture.recording && control.gesture.recorded == recorded,
            "the tap stopped the recording: ${control.gesture}",
        )
        repeat(150) { mainClock.advanceTimeBy(FRAME_MS) }
        assertTrue(!onAllNodes(hasTestTag(CLIP_FOCUS_TAG)).fetchSemanticsNodes().any(), "the focus ring stayed after its hold")
    }

    @Test
    fun theFocusRingDoesNotComeBackWhenRecordMoreReturnsToHandsFree() = runPixelless {
        host()
        control.press()
        repeat(120) { mainClock.advanceTimeBy(FRAME_MS) }
        control.release()
        repeat(90) { mainClock.advanceTimeBy(FRAME_MS) }
        onNodeWithTag(PREVIEW).performTouchInput { click(center) }
        repeat(10) { mainClock.advanceTimeBy(FRAME_MS) }
        control.pause()
        repeat(90) { mainClock.advanceTimeBy(FRAME_MS) }
        control.resume()
        repeat(90) {
            mainClock.advanceTimeBy(FRAME_MS)
            assertTrue(!onAllNodes(hasTestTag(CLIP_FOCUS_TAG)).fetchSemanticsNodes().any(), "the focus ring came back ${it + 1} frames after Record more")
        }
    }

    @Test
    fun aTapOnThePreviewRightAfterRecordMoreFocusesInsteadOfPausingTheFadingPlayer() = runPixelless {
        host()
        control.press()
        repeat(120) { mainClock.advanceTimeBy(FRAME_MS) }
        control.release()
        repeat(90) { mainClock.advanceTimeBy(FRAME_MS) }
        control.pause()
        repeat(90) { mainClock.advanceTimeBy(FRAME_MS) }
        control.resume()
        repeat(2) { mainClock.advanceTimeBy(FRAME_MS) }
        onNodeWithTag(PREVIEW).performTouchInput { click(center) }
        repeat(10) { mainClock.advanceTimeBy(FRAME_MS) }
        assertEquals(1, focuses.size, "focused $focuses for one tap right after Record more")
    }

    @Test
    fun aTapOnThePreviewFocusesInEveryFrameFromTheSecondAfterRecordMoreAndEarlierOnlyKeepsRecording() = runPixelless {
        host()
        control.press()
        repeat(120) { mainClock.advanceTimeBy(FRAME_MS) }
        control.release()
        repeat(90) { mainClock.advanceTimeBy(FRAME_MS) }
        for (delay in 0..LATE_TAP_FRAMES) {
            for (point in listOf(Offset(0.5f, 0.5f), Offset(0.8f, 0.2f))) {
                control.pause()
                repeat(90) { mainClock.advanceTimeBy(FRAME_MS) }
                val before = focuses.size
                val recorded = control.gesture.recorded
                control.resume()
                repeat(delay) { mainClock.advanceTimeBy(FRAME_MS) }
                onNodeWithTag(PREVIEW).performTouchInput { click(Offset(width * point.x, height * point.y)) }
                repeat(10) { mainClock.advanceTimeBy(FRAME_MS) }
                val what = "a tap at $point $delay frames after Record more"
                assertTrue(
                    control.gesture.stage == ClipStage.LOCKED && control.gesture.recording && control.gesture.recorded >= recorded,
                    "$what broke the recording: ${control.gesture}",
                )
                if (delay >= RESUME_DEAD_FRAMES) assertEquals(before + 1, focuses.size, "$what did not focus once")
                repeat(20) { mainClock.advanceTimeBy(FRAME_MS) }
            }
        }
    }
}

@OptIn(ExperimentalTestApi::class)
class ClipHandsFreeNoZoomChaosTest : ClipHandsFreeRig() {
    @Test
    fun twitchyHandsFreeOnADeviceWithoutZoomStepsKeepsThePreviewInPlace() {
        maxZoom = 1f
        val touches = twitchyTouches(TOUCHES)
        runPixelless(twitchyTimeout(touches)) { chaos(touches, SEED, cancels = false) }
    }
}
