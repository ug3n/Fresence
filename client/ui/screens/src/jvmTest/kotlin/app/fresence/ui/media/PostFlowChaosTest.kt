package app.fresence.ui.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.app.closing
import app.fresence.ui.app.runEagerOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.chaos
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import fresence.media.v1.Kind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.fail
import kotlin.time.Duration

private const val FLOW_SEED = 20261219
private const val FLOW_ACTIONS = 200
private const val FLOW_MAX_PAUSE_FRAMES = 30
private const val FLOW_SETTLE_MS = 6_000L

@OptIn(ExperimentalTestApi::class)
class PostFlowChaosTest : MainClockTest() {
    private val clock = DemoClock()
    private val sample = SampleAgent(clock)
    private var network = CompletableDeferred<Unit>()
    private val agent = object : Agent by sample {
        override suspend fun post(file: LocalFile, kind: MediaKind, rooms: Set<RoomId>, ttl: Duration, notify: Boolean): UploadId {
            network.await()
            return sample.post(file, kind, rooms, ttl, notify)
        }
    }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
    private val post by lazy { closing(PostState(agent, Sample.friends, clock, null)) }
    private val outbox by lazy { closing(OutboxState(agent)) }
    private val back = TestBack()

    @AfterTest
    fun cleanup() {
        scope.cancel()
    }

    private fun ComposeUiTest.host() {
        setContent {
            val dispatcher = LocalNavigationEventDispatcherOwner.current?.navigationEventDispatcher
            DisposableEffect(dispatcher) {
                dispatcher?.addInput(back)
                onDispose { dispatcher?.removeInput(back) }
            }
            MaterialTheme {
                TileTime(clock.now()) {
                    WithRunner {
                        Box(Modifier.size(400.dp, 800.dp)) { PostLayer(post, outbox, null, BarePlatform(), desktop = false) }
                    }
                }
            }
        }
        waitForIdle()
        mainClock.autoAdvance = false
    }

    private class Move(val event: FlowEvent, val old: PostFlow, val new: PostFlow)

    private fun describe(flow: PostFlow): String {
        val stage = (flow.post.arrival as? ArrivalPhase.Flying)?.stage ?: "none"
        return "${flow.post::class.simpleName}/$stage ${flow.send::class.simpleName}"
    }

    private fun Move.problem(from: PostFlow): String? {
        val stage = (new.post.arrival as? ArrivalPhase.Flying)?.stage
        return when {
            old != from -> "$event moved from ${describe(old)}, but the flow was at ${describe(from)}"
            old.on(event) != new -> "$event took ${describe(old)} to ${describe(new)}, not what PostFlow.on gives"
            new.send is SendPhase.Closing && stage == ArrivalStage.LANDED -> "$event landed the arrival while the send step flies: ${describe(new)}"
            else -> null
        }
    }

    @Test
    fun twitchyPicksSendsCancelsAndBacksMoveThePostFlowOnlyAlongItsEdges() {
        val actions = twitchyTouches(FLOW_ACTIONS)
        runEagerOnMainClock(testTimeout = twitchyTimeout(actions)) { storm(actions) }
    }

    private fun ComposeUiTest.storm(actions: Int) {
        host()
        val moves = mutableListOf<Move>()
        post.moved = { event, old, new -> moves += Move(event, old, new) }
        var checked = 0
        var seen = post.ui.flow
        val visited = mutableSetOf<String>()
        var file = 0
        var where = "start"
        fun observe(what: String) {
            for (move in moves.drop(checked)) {
                move.problem(seen)?.let { fail("$where, $what: $it") }
                seen = move.new
                visited += move.new.send::class.simpleName.orEmpty()
                visited += (move.new.post.arrival as? ArrivalPhase.Flying)?.stage?.name ?: "none"
            }
            checked = moves.size
            val now = post.ui.flow
            if (now != seen) fail("$where, $what: the flow went from ${describe(seen)} to ${describe(now)} with no event")
        }
        val run = chaos(FLOW_SEED, actions, ACTIONS) {
            val action = ACTIONS[random.nextInt(ACTIONS.size)]
            when (action) {
                FAB_TAP -> {
                    val fab = onAllNodesWithContentDescription(FAB)
                    if (fab.fetchSemanticsNodes().isNotEmpty()) fab[0].performClick()
                }
                EXPECT -> post.expect(Kind.KIND_PHOTO)
                PICK -> post.prepare(LocalFile("/tmp/flow-chaos-${file++}.jpg"), Kind.KIND_PHOTO)
                AWAIT_PICK -> scope.launch { post.awaitSend(LocalFile("/tmp/flow-chaos-${file++}.jpg"), Kind.KIND_PHOTO) }
                ABANDON -> post.abandonExpected()
                SEND -> post.send()
                BACK -> runOnIdle { back.back() }
                CANCEL -> post.dismissPending()
                else -> {
                    network.complete(Unit)
                    network = CompletableDeferred()
                }
            }
            played(action)
            note("$action at ${describe(post.ui.flow)}")
            where = what()
            observe(action)
            repeat(random.nextInt(FLOW_MAX_PAUSE_FRAMES)) {
                mainClock.advanceTimeByFrame()
                observe("$action, frame $it")
            }
            post.ui.flow.atRest()
        }
        val seed = run.seed
        where = "seed $seed after the storm"
        network.complete(Unit)
        repeat((FLOW_SETTLE_MS / FRAME_MS).toInt()) {
            mainClock.advanceTimeByFrame()
            observe("settle")
        }
        if (post.ui.flow.send is SendPhase.Open || post.ui.flow.send is SendPhase.Preparing) runOnIdle { post.dismissPending() }
        repeat((FLOW_SETTLE_MS / FRAME_MS).toInt()) {
            mainClock.advanceTimeByFrame()
            observe("final settle")
        }
        assertEquals(ArrivalPhase.None, post.ui.flow.post.arrival, "seed $seed: the arrival ends after the network answers")
        assertEquals(SendPhase.Idle, post.ui.flow.send, "seed $seed: the send step closes after the network answers")
        val phases = setOf("Preparing", "Open", "Submitting", "Closing", "Dismissed") + ArrivalStage.entries.map { it.name }
        assertEquals(phases, visited.intersect(phases), "seed $seed: the storm reaches every phase of the send and the arrival")
    }

    private companion object {
        const val FRAME_MS = 16L
        const val FAB = "Photos and clips"
        const val FAB_TAP = "fab tap"
        const val EXPECT = "expect"
        const val PICK = "pick"
        const val AWAIT_PICK = "await pick"
        const val ABANDON = "abandon"
        const val SEND = "send"
        const val BACK = "back"
        const val CANCEL = "cancel"
        const val NETWORK_ANSWERS = "network answers"
        val ACTIONS = listOf(FAB_TAP, EXPECT, PICK, AWAIT_PICK, ABANDON, SEND, BACK, CANCEL, NETWORK_ANSWERS)

        fun PostFlow.atRest() = (send is SendPhase.Idle || send is SendPhase.Open || send is SendPhase.Preparing) && post.arrival == ArrivalPhase.None
    }
}
