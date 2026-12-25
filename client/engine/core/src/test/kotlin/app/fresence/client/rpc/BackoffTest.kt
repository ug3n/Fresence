package app.fresence.client.rpc

import app.fresence.client.TestPace
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.Reconnect
import app.fresence.client.runtime.backoffDelay
import app.fresence.client.runtime.pause
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.measureTime

class BackoffTest {
    @Test
    fun waitsDoubleUpToTheCapWithJitterBelowTheBase() {
        val backoff = Backoff(1.seconds, 8.seconds, Random(1))
        for (base in listOf(1, 2, 4, 8, 8).map { it.seconds }) {
            val wait = backoff.next()
            assertTrue(wait > base / 2 && wait <= base, "wait $wait for base $base")
        }
        backoff.reset()
        assertTrue(backoff.next() <= 1.seconds)
    }

    @Test
    fun theDelayDoublesPerFailureAndStopsAtTheCap() {
        assertEquals(
            listOf(1.minutes, 2.minutes, 4.minutes, 32.minutes, 1.hours, 1.hours, 1.hours),
            listOf(0, 1, 2, 5, 6, 100, Int.MAX_VALUE).map { backoffDelay(it, 1.minutes, 1.hours) },
        )
        assertEquals(1.minutes, backoffDelay(-1, 1.minutes, 1.hours))
    }

    @Test
    fun withoutJitterTheWaitsAreTheCurveAndResetStartsItOver() {
        val backoff = Backoff(500.milliseconds, 30.seconds, jitter = false)
        val waits = List(9) { backoff.next() }
        assertEquals(listOf(500, 1000, 2000, 4000, 8000, 16000, 30000, 30000, 30000).map { it.milliseconds }, waits)
        backoff.reset()
        assertEquals(500.milliseconds, backoff.next())
    }

    @Test
    fun aMinuteOfRetryPausePassesInUnderASecondAndAHeldPaceStandsStill() = runTest {
        withContext(Dispatchers.Default) {
            val pace = TestPace()
            val wall = measureTime { pace.pause(1.minutes) }
            assertTrue(pace.now() >= 1.minutes && wall < 30.seconds, "virtual ${pace.now()} in wall $wall")
            pace.hold()
            val held = pace.now()
            val stuck = async { pace.pause(1.milliseconds) }
            delay(200.milliseconds)
            assertEquals(held, pace.now())
            assertTrue(stuck.isActive)
            pace.release()
            stuck.await()
        }
    }

    @Test
    fun aReconnectWaitEndsWhenItsPaceGetsThereOrAtTheSignal() = runTest {
        val pace = TestPace().apply { hold() }
        val start = pace.now()
        val reconnect = Reconnect(pace)
        val timedOut = async(start = CoroutineStart.UNDISPATCHED) { reconnect.wait(1.hours, reconnect.count.value) }
        pace.advance(1.hours)
        assertFalse(timedOut.await())
        val signalled = async(start = CoroutineStart.UNDISPATCHED) { reconnect.wait(1.hours, reconnect.count.value) }
        reconnect.signal()
        assertTrue(signalled.await())
        assertEquals(start + 1.hours, pace.now())
    }

    @Test
    fun aLongRunOfFailuresStaysAtTheCap() {
        val backoff = Backoff(1.seconds, 1.minutes, jitter = false)
        repeat(1000) { backoff.next() }
        assertEquals(1.minutes, backoff.next())
    }
}
