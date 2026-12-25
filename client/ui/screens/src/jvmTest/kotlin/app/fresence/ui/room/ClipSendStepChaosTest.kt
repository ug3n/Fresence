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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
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
import app.fresence.ui.room.clip.ClipControl
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.ui.room.clip.ClipOverlay
import app.fresence.ui.room.clip.ClipStage
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val FRAME_MS = 16L
private const val STOP = "Stop"
private const val SEND = "Send"
private const val RECORD_MORE = "Record more"
private const val EDIT = "Edit"
private const val DONE = "Done"
private const val SEED = 20261121
private const val TOUCHES = 120
private const val MAX_WAIT_FRAMES = 20
private const val MAX_ACTIONS_PER_TAKE = 6
private const val SETTLE_MS = 2500L
private const val HOLD_MS = 1900L
private const val ACTIONS = 6

@OptIn(ExperimentalTestApi::class)
class ClipSendStepChaosTest : MainClockTest() {
    private val back = TestBack()
    private val control = ClipControl()
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private val posted = mutableListOf<LocalFile>()

    private val agent = object : Agent by sample {
        override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
            posted += file
            return sample.post(file, kind, rooms, ttl, notify)
        }
    }

    private val post by lazy { testPost(agent) }

    private val session = FakeClipSession { control.now }.apply {
        takeLength = 3.seconds
        sentFile = { "clip-$it.mp4" }
    }

    private val recorder = object : ClipRecorder {
        override val permitted = true

        override suspend fun requestPermissions() = true

        @Composable
        override fun rememberSession(): ClipSession = session
    }

    private fun ComposeUiTest.overlay() {
        mainClock.autoAdvance = false
        setContent {
            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(back)
                onDispose { dispatcher.removeInput(back) }
            }
            MaterialTheme(colorScheme = darkColorScheme()) {
                WithRunner {
                    Box(Modifier.size(360.dp, 760.dp)) {
                        Box(Modifier.align(Alignment.BottomCenter).padding(bottom = 120.dp).size(ClipFabSize).onGloballyPositioned { control.fab = it })
                        ClipOverlay(recorder, control, post)
                    }
                }
            }
        }
    }

    private fun ComposeUiTest.frames(ms: Long) = repeat((ms / FRAME_MS).toInt() + 1) { mainClock.advanceTimeBy(FRAME_MS) }

    private fun ComposeUiTest.shows(matcher: androidx.compose.ui.test.SemanticsMatcher) = onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()

    private fun sendTap() = hasText(SEND) and hasClickAction()

    @Test
    fun twitchyStopSendEditRecordMoreAndBackNeverPostTwiceOrLeaveTheOverlayDrawn() {
        val touches = twitchyTouches(TOUCHES)
        runOnMainClock(testTimeout = twitchyTimeout(touches)) { chaos(touches) }
    }

    private fun ComposeUiTest.chaos(touches: Int) {
        overlay()
        val seed = twitchySeed(SEED)
        val random = Random(seed)
        var inputs = 0
        var takes = 0
        var sendTaps = 0
        var what = "start"
        val seen = mutableSetOf<String>()

        fun check() {
            val stage = control.gesture.stage
            assertTrue(stage in LIVE_STAGES, "$what leaves the stage at $stage")
            assertEquals(posted.distinct(), posted, "$what posts a file twice: $posted")
            assertTrue(posted.size <= sendTaps, "$what posts ${posted.size} clips after $sendTaps Send taps")
            if (stage == ClipStage.REVIEWING) assertTrue(control.gesture.recorded > Duration.ZERO, "$what shows the send step of an empty take")
        }

        fun wait() {
            repeat(random.nextInt(0, MAX_WAIT_FRAMES + 1)) {
                mainClock.advanceTimeBy(FRAME_MS)
                check()
            }
        }

        fun input(text: String, act: () -> Unit) {
            what = "touch $inputs of seed $seed, take $takes, ${control.gesture.stage}, $text"
            seen += text
            inputs++
            act()
            check()
            wait()
        }

        fun act() = when (random.nextInt(ACTIONS)) {
            0 -> if (shows(hasContentDescription(STOP))) input("stop") { onNode(hasContentDescription(STOP)).performTouchInput { click() } } else Unit
            1 -> if (shows(sendTap())) {
                input("send") {
                    sendTaps++
                    onNode(sendTap()).performClick()
                }
            } else {
                Unit
            }
            2 -> if (shows(hasText(EDIT))) input("edit") { onNode(hasText(EDIT)).performClick() } else Unit
            3 -> if (shows(hasText(DONE))) input("done") { onNode(hasText(DONE)).performClick() } else Unit
            4 -> if (shows(hasText(RECORD_MORE))) input("record more") { onNode(hasText(RECORD_MORE)).performClick() } else Unit
            else -> input("back") { back.back() }
        }

        while (inputs < touches) {
            takes++
            what = "take $takes of seed $seed, hands-free"
            val postedBefore = posted.size
            val discardsBefore = session.discarded
            control.press()
            frames(HOLD_MS)
            control.release()
            frames(SETTLE_MS / 2)
            assertEquals(ClipStage.LOCKED, control.gesture.stage, "$what: the lift did not go hands-free")
            repeat(random.nextInt(1, MAX_ACTIONS_PER_TAKE + 1)) { act() }
            frames(SETTLE_MS)
            var guard = 0
            while (control.gesture.stage != ClipStage.IDLE && guard++ < MAX_LEAVES) {
                val sendNow = control.gesture.stage == ClipStage.REVIEWING && shows(sendTap()) && random.nextBoolean()
                input(if (sendNow) "finish with send" else "finish with back") {
                    if (sendNow) {
                        sendTaps++
                        onNode(sendTap()).performClick()
                    } else {
                        back.back()
                    }
                }
                frames(SETTLE_MS)
            }
            what = "take $takes of seed $seed, after leaving"
            assertEquals(ClipStage.IDLE, control.gesture.stage, "$what: the overlay did not close")
            val ends = (posted.size - postedBefore) + (session.discarded - discardsBefore)
            assertEquals(1, ends, "$what: the take was neither posted nor discarded exactly once")
            assertTrue(!shows(hasContentDescription(STOP)) && !shows(sendTap()) && !shows(hasText(EDIT)), "$what leaves controls drawn")
        }
        assertTrue(seen.containsAll(listOf("stop", "send", "edit", "back")), "inputs played: $seen")
    }
}

private val LIVE_STAGES = setOf(ClipStage.LOCKED, ClipStage.REVIEWING, ClipStage.SENT, ClipStage.CANCELLED, ClipStage.IDLE)
private const val MAX_LEAVES = 4
