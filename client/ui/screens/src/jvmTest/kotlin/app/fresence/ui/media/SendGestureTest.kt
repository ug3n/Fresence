package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.ui.app.BackFixture
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.BackHandler
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

@OptIn(ExperimentalTestApi::class)
class SendGestureTest : MainClockTest() {
    private class Rig : AutoCloseable {
        val clock = DemoClock()
        val sample = SampleAgent(clock)
        val answer = CompletableDeferred<Unit>()
        val agent = object : Agent by sample {
            override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
                answer.await()
                return sample.post(file, kind, rooms, ttl, notify)
            }
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val post by lazy { closing(PostState(agent, Sample.friends, clock, null)) }
        val outbox by lazy { closing(OutboxState(agent)) }
        val back = TestBack()
        val file = LocalFile("/tmp/send-gesture.jpg")
        val released = mutableListOf<LocalFile>()
        var pageBacks = 0
        var releasePose: Float? = null

        override fun close() = scope.cancel()
    }

    private fun ComposeUiTest.open(rig: Rig) {
        rig.scope.launch {
            rig.post.awaitSend(rig.file, Kind.KIND_PHOTO)
            rig.released += rig.file
        }
        setContent {
            val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher.addInput(rig.back)
                onDispose { dispatcher.removeInput(rig.back) }
            }
            MaterialTheme {
                TileTime(rig.clock.now()) {
                    WithRunner {
                        BackHandler { rig.pageBacks++ }
                        Box(Modifier.size(400.dp, 800.dp)) {
                            PostLayer(rig.post, rig.outbox, null, BarePlatform(), desktop = false)
                        }
                    }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
    }

    private fun ComposeUiTest.translation(): Float? = onAllNodesWithTag(SEND_DISMISS_TAG).fetchSemanticsNodes().singleOrNull()?.positionInRoot?.y

    private fun ComposeUiTest.play(rig: Rig, fixture: BackFixture, submitting: Boolean = false): List<Float> {
        val frames = mutableListOf<Float>()
        val pending = rig.post.ui.pending
        val chosen = rig.post.ui.chosen
        val notify = rig.post.ui.notify
        fun sample() {
            mainClock.advanceTimeByFrame()
            translation()?.let {
                frames += it
                assertTrue(rig.released.isEmpty(), "file released while its snapshot is drawn")
            }
        }
        val groups = mutableListOf<MutableList<BackFixture.Event>>()
        for (event in fixture.events) {
            val previous = groups.lastOrNull()
            if (previous != null && event.atMillis - previous.first().atMillis < 8) previous += event else groups += mutableListOf(event)
        }
        groups.forEachIndexed { at, events ->
            events.forEach { event ->
                if (event.phase == BackFixture.Phase.COMPLETED && !submitting) rig.releasePose = translation()
                runOnIdle { rig.back.dispatch(event) }
                if (event.phase == BackFixture.Phase.COMPLETED && !submitting) {
                    assertNull(rig.post.ui.pending, "pending must clear at commit")
                    assertEquals(rig.releasePose, translation(), "release must keep the drawn pose")
                } else {
                    assertTrue(rig.post.ui.pending === pending)
                    assertEquals(chosen, rig.post.ui.chosen)
                    assertEquals(notify, rig.post.ui.notify)
                }
            }
            sample()
            val next = groups.getOrNull(at + 1)
            if (next != null) repeat(((next.first().atMillis - events.first().atMillis) / (1000f / 60)).roundToInt().coerceAtLeast(1) - 1) { sample() }
        }
        repeat(45) { sample() }
        assertEquals(0, rig.pageBacks, "the page under the send preview took back")
        return frames
    }

    private fun assertContinuous(frames: List<Float>) {
        assertTrue(frames.min() > -1f, "preview overshot rest")
        assertTrue(frames.max() < 801f, "preview overshot exit")
        val steps = frames.zipWithNext { a, b -> abs(b - a) }
        steps.forEachIndexed { at, step ->
            val neighbours = max(steps.getOrNull(at - 1) ?: 0f, steps.getOrNull(at + 1) ?: 0f)
            assertTrue(step <= 24f || step <= 2f * neighbours, "preview jumps at $at: $frames")
        }
    }

    @Test
    fun commitAndFlingCarryTheRealPreviewFromReleaseAndReleaseItsFileOnce() {
        for (phone in PHONES) {
            for (kind in listOf("commit", "fling")) {
                Rig().use { rig ->
                    runEagerOnMainClock {
                        open(rig)
                        val frames = play(rig, BackFixture.load("$phone/handler-$kind"))
                        assertContinuous(frames)
                        val release = checkNotNull(rig.releasePose)
                        assertTrue(release > 1f, "$phone/$kind did not preview")
                        val after = frames.dropWhile { it < release }
                        assertTrue(after.zipWithNext().all { (a, b) -> b >= a }, "commit reversed from release")
                        assertNull(translation(), "$phone/$kind must remove the snapshot after arrival")
                        assertEquals(listOf(rig.file), rig.released)
                        mainClock.advanceTimeBy(1000)
                        assertEquals(listOf(rig.file), rig.released)
                    }
                }
            }
        }
    }

    @Test
    fun lateCancelAndFiveCancelsKeepThePendingPhotoAndChoices() {
        for (phone in PHONES) {
            for (kind in listOf("cancel-late", "cancel-5")) {
                Rig().use { rig ->
                    runEagerOnMainClock {
                        open(rig)
                        runOnIdle {
                            rig.post.ui.targets.first { it.id !in rig.post.ui.chosen }.let { rig.post.toggle(it.id) }
                            rig.post.toggleNotify()
                        }
                        val before = rig.post.ui
                        val frames = play(rig, BackFixture.load("$phone/handler-$kind"))
                        assertContinuous(frames)
                        assertTrue(frames.max() > 1f)
                        assertEquals(0f, translation())
                        assertTrue(rig.post.ui.pending === before.pending)
                        assertEquals(before.chosen, rig.post.ui.chosen)
                        assertEquals(before.notify, rig.post.ui.notify)
                        assertTrue(rig.released.isEmpty())
                    }
                }
            }
        }
    }

    @Test
    fun submittingResistsTheSwipeAndRefusesTheCommit() {
        for (phone in PHONES) {
            Rig().use { rig ->
                runEagerOnMainClock {
                    open(rig)
                    runOnIdle { rig.post.send() }
                    mainClock.advanceTimeByFrame()
                    assertTrue(rig.post.ui.submitting)
                    val frames = play(rig, BackFixture.load("$phone/handler-commit"), submitting = true)
                    assertTrue(frames.max() > 1f && frames.max() < 48f, "submitting must rubber-band")
                    assertEquals(0f, translation())
                    assertEquals(rig.file, rig.post.ui.pending?.file)
                    assertTrue(rig.released.isEmpty())
                    assertTrue(rig.post.ui.submitting)
                }
            }
        }
    }

    @Test
    fun aDismissedOrSentPreviewNoLongerTakesBackWhileItLeaves() {
        for (sent in listOf(false, true)) {
            Rig().use { rig ->
                runEagerOnMainClock {
                    open(rig)
                    runOnIdle {
                        if (sent) {
                            rig.post.send()
                            rig.answer.complete(Unit)
                        } else {
                            rig.back.back()
                        }
                    }
                    mainClock.advanceTimeBy(64)
                    assertNull(rig.post.ui.pending)
                    assertTrue(translation() != null)
                    runOnIdle { rig.back.back() }
                    assertEquals(1, rig.pageBacks)
                    assertFalse(rig.post.ui.submitting)
                    mainClock.advanceTimeBy(1000)
                }
            }
        }
    }

    private companion object {
        val PHONES = listOf("PJZ110", "23021RAAEG")
    }
}
