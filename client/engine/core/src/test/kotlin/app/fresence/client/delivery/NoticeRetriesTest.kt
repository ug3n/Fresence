package app.fresence.client.delivery

import app.fresence.client.RecordingLogger
import app.fresence.client.TestClock
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Reconnect
import app.fresence.client.testDispatcher
import app.fresence.model.ClientError
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val SERVER_WAIT = 2.seconds

// Refuses with a named wait, as a server whose answer pool is full does, then fails for real if told to.
private class Busy(private val scope: TestScope) {
    var refusals = 0
    var broken = false
    val asked = mutableListOf<Long>()

    fun answer() {
        asked += scope.currentTime
        if (asked.size <= refusals) throw ClientError.Limit("rate_limited", SERVER_WAIT)
        if (broken) throw ClientError.Failed("internal")
    }
}

private class Retries(private val scope: TestScope, val server: Busy) {
    val log = RecordingLogger()
    val stale = MutableStateFlow(emptyMap<ByteString, Duration?>())
    val retries: NoticeRetries

    init {
        val dispatcher = scope.testDispatcher()
        val env = CoreEnv(
            scope = scope.backgroundScope + dispatcher,
            dispatchers = CoreDispatchers.of(dispatcher),
            clock = TestClock(scope.testScheduler),
            log = log,
        )
        retries = NoticeRetries(env, Reconnect(), Random(1), stale) { server.answer() }
        scope.backgroundScope.launch { retries.run() }
    }

    fun pass(time: Duration) {
        scope.advanceTimeBy(time)
        scope.runCurrent()
    }
}

private fun TestScope.retries(configure: Busy.() -> Unit = {}) = Retries(this, Busy(this).apply(configure))

class NoticeRetriesTest {
    @Test
    fun aRoomRefusedWithAWaitLongerThanFiveTriesIsStillReadOnceTheServerAnswers() = runTest {
        val t = retries { refusals = 12 }

        t.retries.add(Missed.Pass, null)
        t.pass(15.minutes)

        assertEquals(13, t.server.asked.size)
        val gaps = t.server.asked.zipWithNext { a, b -> b - a }
        assertTrue(gaps.all { it >= SERVER_WAIT.inWholeMilliseconds }, "asked sooner than the server said: $gaps")
        assertTrue(gaps.all { it <= 75.seconds.inWholeMilliseconds }, "waited past a minute: $gaps")
        assertTrue(gaps.last() >= 30.seconds.inWholeMilliseconds, "the wait did not grow: $gaps")
    }

    @Test
    fun aRoomWaitingOutARefusalIsNotReportedAsRead() = runTest {
        val t = retries { refusals = 1 }
        t.retries.add(Missed.Pass, null)
        t.pass(1.seconds / 2)

        assertFalse(t.retries.awaitIdle())
        t.pass(1.minutes)
        assertTrue(t.retries.awaitIdle())
    }

    @Test
    fun aPassRefusedWithAWaitIsNotAskedAgainBeforeTheWaitHasPassed() = runTest {
        val t = retries()

        t.retries.add(Missed.Pass, SERVER_WAIT)
        t.pass(SERVER_WAIT - 1.seconds / 1000)
        assertEquals(0, t.server.asked.size, "asked sooner than the server said")

        t.pass(1.minutes)
        assertEquals(1, t.server.asked.size)
    }

    @Test
    fun aStaleRoomRefusedWithAWaitIsNotAskedAgainBeforeTheWaitHasPassed() = runTest {
        val t = retries()

        t.stale.value = mapOf("room".encodeUtf8() to SERVER_WAIT)
        t.pass(SERVER_WAIT - 1.seconds / 1000)

        assertEquals(0, t.server.asked.size, "asked sooner than the server said")
        t.pass(1.seconds)
        assertTrue(t.server.asked.isNotEmpty())
    }

    @Test
    fun refusalsWithAWaitLeaveEveryTryForTheFailuresAfterThem() = runTest {
        val t = retries {
            refusals = 10
            broken = true
        }

        t.retries.add(Missed.Pass, null)
        t.pass(30.minutes)

        assertEquals(15, t.server.asked.size)
        assertTrue("warn:delivery_retry_gave_up" in t.log.events, "${t.log.events}")
    }

    @Test
    fun failuresThatNameNoWaitAreGivenUpAfterFiveTries() = runTest {
        val t = retries { broken = true }

        t.retries.add(Missed.Pass, null)
        t.pass(30.minutes)

        assertEquals(5, t.server.asked.size)
    }

    @Test
    fun aNewStreamDoesNotShortenAWaitTheServerNamed() = runTest {
        val t = retries()
        t.retries.add(Missed.Pass, SERVER_WAIT)
        t.pass(1.seconds / 1000)

        t.retries.renewAll()
        t.pass(SERVER_WAIT - 2.seconds / 1000)

        assertEquals(0, t.server.asked.size)
    }

    @Test
    fun twoNoticesDuringAWaitAreOneAsk() = runTest {
        val t = retries()

        t.retries.add(Missed.Pass, SERVER_WAIT)
        t.pass(1.seconds)
        t.retries.add(Missed.Pass, SERVER_WAIT)
        t.pass(1.minutes)

        assertEquals(1, t.server.asked.size)
    }
}
