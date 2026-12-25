package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.unit.dp
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.ui.app.BackFixture
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.FeltHaptics
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.Haptic
import app.fresence.uikit.LocalHaptics
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.random.Random
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

@OptIn(ExperimentalTestApi::class)
class SendDismissTest : MainClockTest() {
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private val answer = CompletableDeferred<Unit>()
    private val agent = object : Agent by sample {
        override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
            answer.await()
            return sample.post(file, kind, rooms, ttl, notify)
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val post by lazy { closing(PostState(agent, Sample.friends, clock, null)) }
    private val outbox by lazy { closing(OutboxState(agent)) }
    private val back = TestBack()
    private var shown by mutableStateOf(true)
    private val felt = FeltHaptics()
    private val released = mutableListOf<LocalFile>()
    private val first = LocalFile("/tmp/send-dismiss-first.jpg")
    private val second = LocalFile("/tmp/send-dismiss-second.jpg")

    @AfterTest
    fun cleanup() {
        scope.cancel()
    }

    private fun pending(file: LocalFile) {
        scope.launch {
            post.awaitSend(file, Kind.KIND_PHOTO)
            released += file
        }
    }

    private fun ComposeUiTest.open() {
        pending(first)
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(back)
                onDispose { dispatcher?.removeInput(back) }
            }
            MaterialTheme {
                TileTime(clock.now(), LocalHaptics provides felt.haptics) {
                    WithRunner {
                        Box(Modifier.size(400.dp, 800.dp)) {
                            if (shown) PostLayer(post, outbox, null, BarePlatform(), desktop = false)
                        }
                    }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
    }

    private fun ComposeUiTest.drawn() = onAllNodesWithTag(SEND_DISMISS_TAG).fetchSemanticsNodes().isNotEmpty()
    private fun ComposeUiTest.translation() = onNodeWithTag(SEND_DISMISS_TAG).fetchSemanticsNode().positionInRoot.y

    @Test
    fun backKeepsTheSnapshotDrawnAndReleasesItsFileOnceAfterTheMove() = runEagerOnMainClock {
        open()
        val rest = translation()
        runOnIdle { back.back() }
        assertNull(post.ui.pending)
        assertTrue(post.ui.canCapture)
        assertTrue(released.isEmpty())
        mainClock.advanceTimeByFrame()
        assertTrue(drawn(), "the layer must survive the commit frame")
        mainClock.advanceTimeBy(64)
        assertTrue(translation() > rest + 1f, "the snapshot must move down")
        assertTrue(released.isEmpty(), "release must wait for arrival")
        repeat(50) {
            if (drawn()) assertTrue(released.isEmpty())
            mainClock.advanceTimeByFrame()
        }
        assertFalse(drawn())
        assertEquals(listOf(first), released)
        shown = false
        mainClock.advanceTimeByFrame()
        assertEquals(listOf(first), released)
    }

    @Test
    fun aSentPhotoConfirmsOnceAndADismissedOneStaysSilent() = runEagerOnMainClock {
        open()
        runOnIdle { back.back() }
        mainClock.advanceTimeBy(1000)
        assertEquals(emptyList(), felt.played, "a dismissal is not a send")
        runOnIdle { pending(second) }
        mainClock.advanceTimeBy(1000)
        answer.complete(Unit)
        runOnIdle { post.send() }
        mainClock.advanceTimeBy(1000)
        assertEquals(listOf(Haptic.SENT), felt.played)
    }

    @Test
    fun aPhotoThatFailedToSendIsRejected() = runEagerOnMainClock {
        open()
        answer.completeExceptionally(ClientError.Offline)
        runOnIdle { post.send() }
        mainClock.advanceTimeBy(1000)
        assertEquals(listOf(Haptic.SEND_FAILED), felt.played)
    }

    @Test
    fun aNewPendingFileDuringTheCloseSurvivesTheOldSnapshotsRelease() = runEagerOnMainClock {
        open()
        runOnIdle { back.back() }
        mainClock.advanceTimeBy(64)
        runOnIdle { pending(second) }
        mainClock.advanceTimeBy(1000)
        assertEquals(second, post.ui.pending?.file)
        assertTrue(drawn())
        assertEquals(listOf(first), released)
        runOnIdle { back.back() }
        mainClock.advanceTimeBy(1000)
        assertEquals(listOf(first, second), released)
        assertNull(post.ui.pending)
    }

    @Test
    fun backWhileSubmittingKeepsThePreviewAndItsFile() = runEagerOnMainClock {
        open()
        val rest = translation()
        runOnIdle { post.send() }
        mainClock.advanceTimeByFrame()
        assertTrue(post.ui.submitting)
        runOnIdle { back.back() }
        mainClock.advanceTimeBy(1000)
        assertEquals(first, post.ui.pending?.file)
        assertEquals(rest, translation())
        assertTrue(released.isEmpty())
        runOnIdle { answer.complete(Unit) }
        mainClock.advanceTimeBy(1000)
    }

    @Test
    fun aReplacementInTheCommitFrameReleasesOnlyTheDisposedSnapshot() = runEagerOnMainClock {
        open()
        runOnIdle {
            back.back()
            pending(second)
        }
        mainClock.advanceTimeBy(1000)
        assertEquals(listOf(first), released)
        assertEquals(second, post.ui.pending?.file)
    }

    @Test
    fun disposalInTheCommitFrameStillReleasesTheCapturedFile() = runEagerOnMainClock {
        open()
        runOnIdle {
            back.back()
            shown = false
        }
        mainClock.advanceTimeBy(1000)
        assertEquals(listOf(first), released)
    }

    @Test
    fun disposalDuringTheCloseReleasesTheCapturedFileOnce() = runEagerOnMainClock {
        open()
        runOnIdle { back.back() }
        mainClock.advanceTimeBy(64)
        assertTrue(released.isEmpty())
        shown = false
        mainClock.advanceTimeByFrame()
        assertEquals(listOf(first), released)
        mainClock.advanceTimeBy(1000)
        assertEquals(listOf(first), released)
        assertNull(post.ui.pending)
    }

    @Test
    fun aBackSwipeStartingInTheFrameOfACommitLeavesTheClosingPreviewAlone() = runEagerOnMainClock {
        open()
        val edge = NavigationEvent.EDGE_RIGHT
        fun event(phase: BackFixture.Phase, progress: Float) = runOnIdle { back.dispatch(BackFixture.Event(phase, progress, edge, 0f, mainClock.currentTime)) }
        event(BackFixture.Phase.STARTED, 0f)
        event(BackFixture.Phase.PROGRESSED, 0.68f)
        mainClock.advanceTimeByFrame()
        event(BackFixture.Phase.PROGRESSED, 1f)
        mainClock.advanceTimeBy(32)
        event(BackFixture.Phase.COMPLETED, 1f)
        assertNull(post.ui.pending)
        event(BackFixture.Phase.STARTED, 0f)
        event(BackFixture.Phase.PROGRESSED, 0.35f)
        mainClock.advanceTimeBy(64)
        event(BackFixture.Phase.PROGRESSED, 0.52f)
        event(BackFixture.Phase.CANCELLED, 0.52f)
        mainClock.advanceTimeBy(1000)
        assertFalse(drawn(), "the closing preview stays drawn")
        assertEquals(listOf(first), released)
    }

    @Test
    fun twitchyBackSwipesLeaveThePreviewShownOrDismissedAndNeverPassTheirTarget() {
        val touches = twitchyTouches(TWITCHY_TOUCHES)
        runEagerOnMainClock(testTimeout = twitchyTimeout(touches)) { twitchyBack(touches) }
    }

    // Rest states: shown (a pending file, the layer at its rest pose) or dismissed (no pending file, the layer gone, the file released).
    private fun ComposeUiTest.twitchyBack(touches: Int) {
        open()
        val seed = twitchySeed(TWITCHY_SEED)
        val random = Random(seed)
        val rest = translation()
        val travel = onNodeWithTag(SEND_DISMISS_TAG).fetchSemanticsNode().size.height.toFloat()
        val slack = density.density
        val committed = mutableListOf<LocalFile>()
        var inputs = 0
        var what = ""
        var gone = false
        var held = Float.NaN
        var still = 0
        var quiet = 0
        var rests = 0
        fun observe() {
            if (gone) assertNull(post.ui.pending, "$what brings a dismissed preview back")
            if (!drawn()) {
                held = Float.NaN
                still = 0
                return
            }
            val at = translation() - rest
            assertTrue(at >= -slack, "$what has the preview at $at above its rest")
            still = if (at == held) still + 1 else 0
            held = at
        }
        fun frames(count: Int) = repeat(count) {
            mainClock.advanceTimeByFrame()
            quiet++
            observe()
        }
        fun input(act: () -> Unit) {
            val before = post.ui.pending?.file
            runOnIdle(act)
            still = 0
            quiet = 0
            if (before != null && post.ui.pending == null) {
                committed += before
                gone = true
            }
            observe()
        }
        fun event(phase: BackFixture.Phase, progress: Float, edge: Int) {
            input { back.dispatch(BackFixture.Event(phase, progress, edge, 0f, mainClock.currentTime)) }
        }
        repeat(touches) { touch ->
            val parts = mutableListOf<String>()
            fun step(text: String) {
                parts += text
                what = "touch $touch of seed $seed, ${parts.joinToString()}"
            }
            if (random.nextInt(PLAIN_ONE_IN) == 0) {
                step("back")
                input { back.back() }
            } else {
                val edge = if (random.nextBoolean()) NavigationEvent.EDGE_LEFT else NavigationEvent.EDGE_RIGHT
                var progress = 0f
                step("start on edge $edge")
                event(BackFixture.Phase.STARTED, progress, edge)
                repeat(random.nextInt(1, MAX_BACK_STEPS + 1)) {
                    progress = (progress + random.nextFloat() * (BACK_STEP_UP + BACK_STEP_DOWN) - BACK_STEP_DOWN).coerceIn(0f, 1f)
                    step("to ${(progress * PERCENT).toInt()}%")
                    event(BackFixture.Phase.PROGRESSED, progress, edge)
                    frames(random.nextInt(0, MAX_STEP_FRAMES + 1))
                }
                val commit = random.nextBoolean()
                step(if (commit) "release as a back" else "cancel")
                event(if (commit) BackFixture.Phase.COMPLETED else BackFixture.Phase.CANCELLED, progress, edge)
            }
            if (post.ui.pending == null && random.nextInt(INPUT_ONE_IN) == 0) {
                step("a new file")
                val file = LocalFile("/tmp/send-dismiss-twitchy-${inputs++}.jpg")
                gone = false
                input { pending(file) }
            }
            frames(random.nextInt(0, TWITCHY_MAX_WAIT_FRAMES))
            assertEquals(released.distinct(), released, "$what releases a file twice")
            assertTrue(committed.containsAll(released), "$what releases a shown file: $released of $committed")
            val shown = post.ui.pending
            if (quiet >= STILL_FRAMES && (still >= STILL_FRAMES || !drawn())) {
                rests++
                if (shown != null) {
                    assertTrue(drawn(), "$what has a pending file and no preview")
                    assertEquals(rest, translation(), "$what has the preview short of its rest")
                    assertFalse(shown.file in released, "$what released the file it shows")
                } else {
                    assertFalse(drawn(), "$what leaves a dismissed preview drawn at rest")
                    assertEquals(committed, released, "$what rests with files not released")
                }
            }
        }
        if (seed == TWITCHY_SEED) {
            assertTrue(committed.isNotEmpty() && rests > touches / MIN_REST_SHARE, "both rest states are reached: ${committed.size} dismissals, $rests rests")
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        val shown = post.ui.pending
        if (shown != null) {
            assertTrue(drawn())
            assertEquals(rest, translation())
            assertEquals(committed, released)
        } else {
            assertFalse(drawn())
            assertEquals(committed, released)
        }
    }
}

private const val TWITCHY_SEED = 20261118
private const val TWITCHY_TOUCHES = 150
private const val TWITCHY_MAX_WAIT_FRAMES = 45
private const val PLAIN_ONE_IN = 6
private const val INPUT_ONE_IN = 2
private const val MAX_BACK_STEPS = 7
private const val MAX_STEP_FRAMES = 3
private const val BACK_STEP_UP = 0.45f
private const val BACK_STEP_DOWN = 0.2f
private const val PERCENT = 100
private const val STILL_FRAMES = 3
private const val MIN_REST_SHARE = 5
private const val SETTLE_MS = 2000L
