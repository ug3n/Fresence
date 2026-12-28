package app.fresence.client.rpc

import app.fresence.client.RecordingLogger
import app.fresence.client.SeededRunner
import app.fresence.client.TestPace
import app.fresence.client.runtime.Reconnect
import app.fresence.client.testDispatcher
import app.fresence.model.ClientError
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.runner.RunWith
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.CoroutineContext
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
    private val pace = TestPace(rate = 10.0)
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

    private suspend fun TestScope.within(loopOn: CoroutineContext = testDispatcher(), block: suspend CoroutineScope.() -> Unit) =
        withContext(Dispatchers.Default) {
            val running = launch(loopOn) { loop.run() }
            try {
                block()
            } finally {
                running.cancel()
            }
        }

    private suspend fun attempt(): String = withTimeout(10.seconds) { attempts.receive() }

    private suspend fun emptied() = withTimeout(10.seconds) { queue.first { it.isEmpty() } }

    private suspend fun paused(count: Int = 1) = log.awaitCount(count, "info:outbox_paused", timeout = 10.seconds)

    private suspend fun passUntilAttempt(step: Duration = 50.milliseconds): Duration = withTimeout(30.seconds) {
        val start = pace.now()
        var sent = attempts.tryReceive().getOrNull()
        while (sent == null) {
            pace.advance(step)
            delay(2)
            sent = attempts.tryReceive().getOrNull()
        }
        pace.now() - start
    }

    @Test
    fun aTransientFailureWaitsOutAGrowingBackoffAndTheItemIsSentAgain() = runTest {
        failures += listOf(ClientError.Offline, ClientError.Offline, ClientError.Offline)
        within {
            val stamps = List(4) { attempt().let { pace.now() } }
            val gaps = stamps.zipWithNext { before, after -> after - before }
            assertTrue(gaps[0] >= 500.milliseconds && gaps[1] >= 1.seconds && gaps[2] >= 2.seconds, "gaps $gaps")
            emptied()
        }
    }

    @Test
    fun theBackoffStartsOverAfterASuccess() = runTest {
        pace.hold()
        failures += listOf(ClientError.Offline, ClientError.Offline, ClientError.Offline)
        within {
            attempt()
            repeat(3) { passUntilAttempt() }
            emptied()
            queue.value = listOf("b")
            failures += ClientError.Offline
            loop.wake()
            attempt()
            val waited = passUntilAttempt()
            assertTrue(waited < 3.seconds, "waited $waited")
        }
    }

    @Test
    fun aPausedLoopSendsAgainRightWhenTheNetworkReturns() = runTest {
        pace.hold()
        failures += ClientError.Offline
        within {
            assertEquals("a", attempt())
            reconnect.signal()
            assertEquals("a", attempt())
            emptied()
        }
    }

    @Test
    fun aSendCancelledByAForeignChannelPausesTheItemInsteadOfEndingTheLoop() = runTest {
        pace.hold()
        foreign += CancellationException("request channel cancelled")
        within {
            assertEquals("a", attempt())
            paused()
            reconnect.signal()
            assertEquals("a", attempt())
            emptied()
        }
    }

    @Test
    fun aPermanentFailureDropsTheItemAndTheNextOneGoesAtOnce() = runTest {
        queue.value = listOf("a", "b")
        failures += ClientError.Failed("refused")
        within {
            assertEquals("a", attempt())
            assertEquals("b", attempt())
            emptied()
        }
    }

    @Test
    fun anInDoubtFailureKeepsTheItemAndOffersItAgainAfterThePause() = runTest {
        pace.hold()
        failures += ClientError.Failed("in_doubt")
        within {
            assertEquals("a", attempt())
            assertEquals(listOf("a"), queue.value)
            reconnect.signal()
            assertEquals("a", attempt())
            emptied()
        }
    }

    @Test
    fun aPausedKeyDoesNotHoldBackTheOthers() = runTest {
        pace.hold()
        keyOf = { it }
        queue.value = listOf("a", "b")
        failures += ClientError.Offline
        within {
            assertEquals("a", attempt())
            assertEquals("b", attempt())
            reconnect.signal()
            assertEquals("a", attempt())
            emptied()
        }
    }

    @Test
    fun aGivenWaitSurvivesTheNetworkReturningAndARetryNow() = runTest {
        failures += ClientError.Failed("limited")
        // The given wait is a delay() on the wall clock, which a virtual-time dispatcher would skip.
        within(loopOn = Dispatchers.Default) {
            assertEquals("a", attempt())
            reconnect.signal()
            loop.retryNow()
            delay(300)
            assertNull(attempts.tryReceive().getOrNull())
            assertEquals("a", attempt())
            emptied()
        }
    }

    @Test
    fun aRetryNowEndsABackoffPause() = runTest {
        pace.hold()
        failures += ClientError.Offline
        within {
            assertEquals("a", attempt())
            paused()
            loop.retryNow()
            assertEquals("a", attempt())
            emptied()
        }
    }

    @Test
    fun aRetryNowStartsTheBackoffOver() = runTest {
        pace.hold()
        failures += List(4) { ClientError.Offline }
        within {
            attempt()
            repeat(2) { passUntilAttempt() }
            paused(3)
            loop.retryNow()
            attempt()
            paused(4)
            val waited = passUntilAttempt()
            assertTrue(waited < 3.seconds, "waited $waited")
        }
    }

    @Test
    fun anUnreadableQueueIsReadAgainWithinSeconds() = runTest {
        pace.hold()
        unread += List(7) { IllegalStateException("unread") }
        within {
            repeat(110) {
                pace.advance(500.milliseconds)
                delay(5)
            }
            assertEquals("a", attempts.tryReceive().getOrNull())
        }
    }

    @Test
    fun anAcceptedWriteOfAnotherSenderStartsTheBackoffOverForASendInFlight() = runTest {
        pace.hold()
        failures += List(5) { ClientError.Offline }
        within {
            attempt()
            repeat(3) { passUntilAttempt(step = 1.seconds) }
            paused(4)
            duringSend = loop::serverAccepted
            passUntilAttempt(step = 1.seconds)
            paused(5)
            val wait = log.fields("info:outbox_paused").last()["wait_ms"] as Long
            assertTrue(wait <= 1000L, "waits $wait ms")
        }
    }

    @Test
    fun aWakeInAPauseAsksForNothingAndSendsNothing() = runTest {
        pace.hold()
        failures += ClientError.Offline
        within {
            assertEquals("a", attempt())
            paused()
            val asked = nexts.get()
            repeat(3) { loop.wake() }
            delay(200)
            assertEquals(asked, nexts.get())
            assertNull(attempts.tryReceive().getOrNull())
        }
    }

    @Test
    fun aClassifierThatThrowsIsLoggedAndPausedInsteadOfEndingTheLoop() = runTest {
        pace.hold()
        failures += ClientError.NotFound("gone")
        within {
            assertEquals("a", attempt())
            paused()
            assertEquals(listOf("error:outbox_step_failed"), log.events.filter { it.endsWith("outbox_step_failed") })
            reconnect.signal()
            assertEquals("a", attempt())
            emptied()
        }
    }

    @Test
    fun aPauseIsLoggedOnceWithItsQueueAndWait() = runTest {
        pace.hold()
        failures += ClientError.Offline
        within {
            attempt()
            paused()
            val fields = log.fields("info:outbox_paused").single()
            assertEquals("test", fields["queue"])
            assertEquals(true, fields["cuttable"])
            assertTrue(fields["wait_ms"] is Long)
        }
    }

    @Test
    fun clientsRefusedTogetherDoNotReturnExactlyAtTheServersWait() = runTest {
        failures += ClientError.Failed("limited")
        within {
            attempt()
            paused()
            val wait = log.fields("info:outbox_paused").single()["wait_ms"] as Long
            assertTrue(wait in 2001L..2400L, "waits $wait ms")
        }
    }
}
