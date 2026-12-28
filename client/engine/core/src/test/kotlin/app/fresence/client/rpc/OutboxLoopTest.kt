package app.fresence.client.rpc

import app.fresence.client.RecordingLogger
import app.fresence.client.SeededRunner
import app.fresence.client.runtime.Pace
import app.fresence.client.runtime.Reconnect
import app.fresence.client.testDispatcher
import app.fresence.model.ClientError
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.cancellation.CancellationException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

@RunWith(SeededRunner::class)
class OutboxLoopTest {
    private val scheduler = TestCoroutineScheduler()
    private var paceStopped = false
    private val pace = object : Pace by Pace.Real {
        override fun now(): Duration = scheduler.currentTime.milliseconds

        override suspend fun <T> race(wait: Duration, block: suspend () -> T): T? = if (paceStopped) block() else Pace.Real.race(wait, block)
    }
    private val reconnect = Reconnect(pace)
    private val log = RecordingLogger()
    private val queue = MutableStateFlow(listOf("a"))
    private val attempts = Channel<String>(Channel.UNLIMITED)
    private val failures = ArrayDeque<ClientError>()
    private val foreign = ArrayDeque<CancellationException>()
    private val nexts = AtomicInteger()
    private val unread = ArrayDeque<Exception>()
    private var duringSend: () -> Unit = {}
    private var keyOf: (String) -> Any = { Unit }

    private val loop = OutboxLoop<String>(
        name = "test",
        log = log,
        pace = pace,
        reconnect = reconnect,
        first = 1.seconds,
        cap = 1.minutes,
        random = Random(1),
        key = { keyOf(it) },
        next = {
            nexts.incrementAndGet()
            unread.removeFirstOrNull()?.let { throw it }
            queue.value
        },
        send = { item ->
            attempts.send(item)
            duringSend()
            failures.removeFirstOrNull()?.let { throw it }
            foreign.removeFirstOrNull()?.let { throw it }
            queue.update { it - item }
        },
        classify = { item, e ->
            when {
                e == ClientError.Offline -> SendOutcome.Retry()
                e is ClientError.Failed && e.reason == "in_doubt" -> SendOutcome.Retry()
                e is ClientError.Failed && e.reason == "limited" -> SendOutcome.Retry(2.seconds, reconnectCuts = false)
                e is ClientError.Failed -> SendOutcome.Done.also { queue.update { it - item } }
                else -> throw e
            }
        },
    )

    private fun TestScope.start() {
        backgroundScope.launch(testDispatcher()) { loop.run() }
    }

    private fun TestScope.attemptNow(): String? {
        runCurrent()
        return attempts.tryReceive().getOrNull()
    }

    private suspend fun attempt(): String = withTimeout(30.seconds) { attempts.receive() }

    private suspend fun untilAttempt(): Duration {
        val start = pace.now()
        attempt()
        return pace.now() - start
    }

    private fun TestScope.emptied() {
        runCurrent()
        assertEquals(emptyList(), queue.value)
    }

    private fun TestScope.paused(count: Int = 1) {
        runCurrent()
        assertEquals(count, log.events.count { it == "info:outbox_paused" })
    }

    @Test
    fun aTransientFailureWaitsOutAGrowingBackoffAndTheItemIsSentAgain() = runTest(scheduler) {
        failures += listOf(ClientError.Offline, ClientError.Offline, ClientError.Offline)
        start()
        attempt()
        val gaps = List(3) { untilAttempt() }
        assertTrue(gaps[0] >= 500.milliseconds && gaps[1] >= 1.seconds && gaps[2] >= 2.seconds, "gaps $gaps")
        emptied()
    }

    @Test
    fun theBackoffStartsOverAfterASuccess() = runTest(scheduler) {
        failures += listOf(ClientError.Offline, ClientError.Offline, ClientError.Offline)
        start()
        attempt()
        repeat(3) { untilAttempt() }
        emptied()
        queue.value = listOf("b")
        failures += ClientError.Offline
        loop.wake()
        attempt()
        val waited = untilAttempt()
        assertTrue(waited < 3.seconds, "waited $waited")
    }

    @Test
    fun aPausedLoopSendsAgainRightWhenTheNetworkReturns() = runTest(scheduler) {
        failures += ClientError.Offline
        start()
        assertEquals("a", attemptNow())
        reconnect.signal()
        assertEquals("a", attemptNow())
        emptied()
    }

    @Test
    fun aNetworkReturnDuringAnAttemptCutsItsPause() = runTest(scheduler) {
        failures += ClientError.Offline
        duringSend = {
            duringSend = {}
            reconnect.signal()
        }
        start()
        assertEquals("a", attemptNow())
        assertEquals("a", attemptNow())
        emptied()
    }

    @Test
    fun aSendCancelledByAForeignChannelPausesTheItemInsteadOfEndingTheLoop() = runTest(scheduler) {
        foreign += CancellationException("request channel cancelled")
        start()
        assertEquals("a", attemptNow())
        paused()
        reconnect.signal()
        assertEquals("a", attemptNow())
        emptied()
    }

    @Test
    fun aPermanentFailureDropsTheItemAndTheNextOneGoesAtOnce() = runTest(scheduler) {
        queue.value = listOf("a", "b")
        failures += ClientError.Failed("refused")
        start()
        assertEquals("a", attemptNow())
        assertEquals("b", attemptNow())
        emptied()
    }

    @Test
    fun anInDoubtFailureKeepsTheItemAndOffersItAgainAfterThePause() = runTest(scheduler) {
        failures += ClientError.Failed("in_doubt")
        start()
        assertEquals("a", attemptNow())
        assertEquals(listOf("a"), queue.value)
        reconnect.signal()
        assertEquals("a", attemptNow())
        emptied()
    }

    @Test
    fun aPausedKeyDoesNotHoldBackTheOthers() = runTest(scheduler) {
        keyOf = { it }
        queue.value = listOf("a", "b")
        failures += ClientError.Offline
        start()
        assertEquals("a", attemptNow())
        assertEquals("b", attemptNow())
        reconnect.signal()
        assertEquals("a", attemptNow())
        emptied()
    }

    @Test
    fun aGivenWaitSurvivesTheNetworkReturningAndARetryNow() = runTest(scheduler) {
        paceStopped = true
        failures += ClientError.Failed("limited")
        start()
        assertEquals("a", attemptNow())
        reconnect.signal()
        loop.retryNow()
        advanceTimeBy(2.seconds)
        assertNull(attempts.tryReceive().getOrNull())
        assertEquals("a", attempt())
        emptied()
    }

    @Test
    fun aRetryNowEndsABackoffPause() = runTest(scheduler) {
        failures += ClientError.Offline
        start()
        assertEquals("a", attemptNow())
        paused()
        loop.retryNow()
        assertEquals("a", attemptNow())
        emptied()
    }

    @Test
    fun aRetryNowStartsTheBackoffOver() = runTest(scheduler) {
        failures += List(4) { ClientError.Offline }
        start()
        attempt()
        repeat(2) { untilAttempt() }
        paused(3)
        loop.retryNow()
        assertEquals("a", attemptNow())
        paused(4)
        val waited = untilAttempt()
        assertTrue(waited < 3.seconds, "waited $waited")
    }

    @Test
    fun anUnreadableQueueIsReadAgainWithinSeconds() = runTest(scheduler) {
        unread += List(7) { IllegalStateException("unread") }
        start()
        advanceTimeBy(55.seconds)
        assertEquals("a", attemptNow())
    }

    @Test
    fun anAcceptedWriteOfAnotherSenderStartsTheBackoffOverForASendInFlight() = runTest(scheduler) {
        failures += List(5) { ClientError.Offline }
        start()
        attempt()
        repeat(3) { untilAttempt() }
        paused(4)
        duringSend = loop::serverAccepted
        untilAttempt()
        paused(5)
        val wait = log.fields("info:outbox_paused").last()["wait_ms"] as Long
        assertTrue(wait <= 1000L, "waits $wait ms")
    }

    @Test
    fun aWakeInAPauseAsksForNothingAndSendsNothing() = runTest(scheduler) {
        failures += ClientError.Offline
        start()
        assertEquals("a", attemptNow())
        paused()
        val asked = nexts.get()
        repeat(3) { loop.wake() }
        assertNull(attemptNow())
        assertEquals(asked, nexts.get())
    }

    @Test
    fun aClassifierThatThrowsIsLoggedAndPausedInsteadOfEndingTheLoop() = runTest(scheduler) {
        failures += ClientError.NotFound("gone")
        start()
        assertEquals("a", attemptNow())
        paused()
        assertEquals(listOf("error:outbox_step_failed"), log.events.filter { it.endsWith("outbox_step_failed") })
        reconnect.signal()
        assertEquals("a", attemptNow())
        emptied()
    }

    @Test
    fun aPauseIsLoggedOnceWithItsQueueAndWait() = runTest(scheduler) {
        failures += ClientError.Offline
        start()
        attempt()
        paused()
        val fields = log.fields("info:outbox_paused").single()
        assertEquals("test", fields["queue"])
        assertEquals(true, fields["cuttable"])
        assertTrue(fields["wait_ms"] is Long)
    }

    @Test
    fun clientsRefusedTogetherDoNotReturnExactlyAtTheServersWait() = runTest(scheduler) {
        failures += ClientError.Failed("limited")
        start()
        attempt()
        paused()
        val wait = log.fields("info:outbox_paused").single()["wait_ms"] as Long
        assertTrue(wait in 2001L..2400L, "waits $wait ms")
    }
}
