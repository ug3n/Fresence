package app.fresence.client

import app.fresence.client.runtime.ServerClock
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class CoreClockTest {
    @Test
    fun `server time is local time until a heartbeat teaches the offset`() = runTest {
        val server = ServerClock(TestClock(testScheduler))
        assertEquals(TestEpoch, server.now())
        advanceTimeBy(30.seconds)
        assertEquals(TestEpoch + 30.seconds, server.now())
    }

    @Test
    fun `a heartbeat moves server time and it keeps running with the local clock`() = runTest {
        val server = ServerClock(TestClock(testScheduler))
        advanceTimeBy(10.seconds)

        server.learn(TestEpoch + 10.seconds + 2.hours)
        assertEquals(2.hours, server.offset.value)
        assertEquals(TestEpoch + 10.seconds + 2.hours, server.now())

        advanceTimeBy(1.minutes)
        assertEquals(TestEpoch + 70.seconds + 2.hours, server.now())
    }

    @Test
    fun `a learned offset can start a new clock`() = runTest {
        val server = ServerClock(TestClock(testScheduler), initialOffset = (-3).minutes)
        assertEquals(TestEpoch - 3.minutes, server.now())
        assertEquals(Duration.ZERO, ServerClock(TestClock(testScheduler)).offset.value)
    }

    @Test
    fun aHeartbeatThatArrivesLateDoesNotSetTheServerClockBack() = runTest {
        val server = ServerClock(TestClock(testScheduler))
        advanceTimeBy(10.seconds)
        server.learn(TestEpoch + 10.seconds + 2.hours)

        advanceTimeBy(25.seconds)
        server.learn(TestEpoch + 35.seconds + 2.hours - 1700.milliseconds)

        assertEquals(TestEpoch + 35.seconds + 2.hours, server.now())
    }

    @Test
    fun aReopenedClockKeepsTheStoredOffsetOverALateFirstHeartbeat() = runTest {
        val server = ServerClock(TestClock(testScheduler), initialOffset = 2.hours)
        advanceTimeBy(3.seconds)

        server.learn(TestEpoch + 3.seconds + 2.hours - 1700.milliseconds)

        assertEquals(2.hours, server.offset.value)
    }

    @Test
    fun aServerClockThatMovedBackIsFollowedAtOnce() = runTest {
        val server = ServerClock(TestClock(testScheduler), initialOffset = 2.hours)
        advanceTimeBy(10.seconds)

        server.learn(TestEpoch + 10.seconds + 1.hours)

        assertEquals(1.hours, server.offset.value)
    }

    @Test
    fun aLateSampleCountsOnceTheEarlierOnesAreOlderThanTheWindow() = runTest {
        val server = ServerClock(TestClock(testScheduler))
        server.learn(TestEpoch + 2.hours)

        advanceTimeBy(11.minutes)
        server.learn(TestEpoch + 11.minutes + 2.hours - 1.seconds)

        assertEquals(2.hours - 1.seconds, server.offset.value)
    }

    @Test
    fun aLaterHigherSampleMovesTheClockForward() = runTest {
        val server = ServerClock(TestClock(testScheduler), initialOffset = 2.hours)
        advanceTimeBy(10.seconds)

        server.learn(TestEpoch + 10.seconds + 2.hours + 3.seconds)

        assertEquals(2.hours + 3.seconds, server.offset.value)
    }
}
