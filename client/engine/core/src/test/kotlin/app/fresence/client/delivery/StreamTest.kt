package app.fresence.client.delivery

import app.fresence.client.RecordingLogger
import app.fresence.client.SeededRunner
import app.fresence.client.TestClock
import app.fresence.client.TestEpoch
import app.fresence.client.crypto.wireOf
import app.fresence.client.rpc.mapErrors
import app.fresence.client.runtime.ServerClock
import app.fresence.client.testEnv
import app.fresence.model.ClientError
import com.squareup.wire.GrpcClient
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import com.squareup.wire.GrpcStreamingCall
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.GroupLogItem
import fresence.delivery.v1.Heartbeat
import fresence.delivery.v1.SubscribeRequest
import fresence.delivery.v1.SubscribeResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import org.junit.runner.RunWith
import java.io.IOException
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val flags = PresenceFlags(present = true)

private class Opens {
    val requests = mutableListOf<SubscribeRequest>()
    val times = mutableListOf<Long>()
}

private fun TestScope.stream(
    opens: Opens,
    apply: suspend (SubscribeResponse) -> Unit = {},
    random: Random = Random(7),
    answers: StateFlow<Int> = MutableStateFlow(0),
    onFailure: suspend (ClientError) -> Unit = {},
    serverClock: ServerClock = ServerClock(TestClock(testScheduler)),
    wanted: StateFlow<Boolean> = MutableStateFlow(true),
    source: suspend (Int) -> Channel<SubscribeResponse>,
): Stream {
    val env = testEnv()
    return Stream(
        env = env,
        source = StreamSource { _, request ->
            opens.requests += request
            opens.times += testScheduler.currentTime
            source(opens.requests.size)
        },
        wanted = wanted,
        flags = MutableStateFlow(flags),
        serverClock = serverClock,
        onFailure = onFailure,
        apply = apply,
        random = random,
        answers = answers,
    ).also { env.scope.launch { it.run() } }
}

// A call answered every second for ten minutes, the stream's opens in that time.
private fun TestScope.opensWhileCallsAreAnswered(source: suspend (Int) -> Channel<SubscribeResponse>): Pair<List<Long>, List<Long>> {
    val quiet = Opens()
    val answered = Opens()
    val answers = MutableStateFlow(0)
    stream(quiet, source = source)
    stream(answered, answers = answers, source = source)
    repeat(600) {
        answers.value++
        advanceTimeBy(1.seconds)
    }
    return quiet.times to answered.times
}

private fun liveChannel() = Channel<SubscribeResponse>(Channel.UNLIMITED).also { it.trySend(SubscribeResponse(heartbeat = Heartbeat())) }

// As Wire does when the call fails before the request was handed over: the reason closes the responses, the requests are cancelled.
private fun failedWhileOpening(reason: IOException): GrpcStreamingCall<SubscribeRequest, SubscribeResponse> {
    val client = GrpcClient.Builder().client(OkHttpClient()).baseUrl("http://localhost").build().create(DeliveryServiceClient::class)
    return object : GrpcStreamingCall<SubscribeRequest, SubscribeResponse> by client.Subscribe() {
        override fun executeIn(scope: CoroutineScope): Pair<SendChannel<SubscribeRequest>, ReceiveChannel<SubscribeResponse>> =
            Channel<SubscribeRequest>(1).also { it.cancel() } to Channel<SubscribeResponse>(1).also { it.close(reason) }
    }
}

@RunWith(SeededRunner::class)
class StreamTest {
    @Test
    fun aNetworkLostWhileTheStreamOpensIsOfflineAndNoErrorInTheLog() = runTest {
        val env = testEnv()
        val log = env.log as RecordingLogger
        val failures = mutableListOf<ClientError>()
        val stream = Stream(
            env = env,
            source = StreamSource { scope, request -> mapErrors(env.log) { failedWhileOpening(IOException("connection reset")).responsesTo(request, scope) } },
            wanted = MutableStateFlow(true),
            flags = MutableStateFlow(flags),
            serverClock = ServerClock(TestClock(testScheduler)),
            onFailure = { failures += it },
            apply = {},
            random = Random(7),
            answers = MutableStateFlow(0),
        )
        env.scope.launch { stream.run() }
        runCurrent()

        assertEquals(listOf<ClientError>(ClientError.Offline), failures)
        assertEquals(emptyList(), log.problems())
    }

    @Test
    fun aHeartbeatIsAnsweredWithTheCurrentFlags() = runTest {
        val opens = Opens()
        val live = liveChannel()
        val stream = stream(opens) { live }
        val sent = mutableListOf<PresenceFlags>()
        backgroundScope.launch { reportPresence(stream.link, MutableStateFlow(flags), stream.heartbeats, {}) { sent += it } }
        runCurrent()
        assertEquals(listOf(flags), sent)

        live.trySend(SubscribeResponse(heartbeat = Heartbeat()))
        runCurrent()

        assertEquals(listOf(flags, flags), sent)
    }

    @Test
    fun aHeartbeatBehindASlowNoticeDoesNotSetAFreshServerClockLate() = runTest {
        val server = ServerClock(TestClock(testScheduler))
        val held = CompletableDeferred<Unit>()
        val live = Channel<SubscribeResponse>(Channel.UNLIMITED)
        stream(Opens(), apply = { held.await() }, serverClock = server) { live }
        runCurrent()
        live.trySend(SubscribeResponse(group_log = GroupLogItem()))
        live.trySend(SubscribeResponse(heartbeat = Heartbeat(server_time = wireOf(TestEpoch + 2.hours))))
        runCurrent()

        advanceTimeBy(30.seconds)
        held.complete(Unit)
        runCurrent()

        assertEquals(2.hours, server.offset)
    }

    @Test
    fun aStreamSilentForSixtySecondsIsReopened() = runTest {
        val opens = Opens()
        stream(opens) { Channel(Channel.UNLIMITED) }

        runCurrent()
        advanceTimeBy(STREAM_WATCHDOG - 1.milliseconds)
        assertEquals(1, opens.requests.size)

        advanceTimeBy(2.seconds)
        assertEquals(2, opens.requests.size)
    }

    @Test
    fun aSilentStreamIsReportedAsALostConnectionAndLogsNoError() = runTest {
        val log = RecordingLogger()
        val failures = mutableListOf<ClientError>()
        Stream(
            env = testEnv(log),
            source = StreamSource { _, _ -> Channel(Channel.UNLIMITED) },
            wanted = MutableStateFlow(true),
            flags = MutableStateFlow(flags),
            serverClock = ServerClock(TestClock(testScheduler)),
            onFailure = { failures += it },
            apply = {},
            random = Random(7),
        ).also { backgroundScope.launch { it.run() } }

        runCurrent()
        advanceTimeBy(STREAM_WATCHDOG + 1.milliseconds)

        assertEquals(listOf<ClientError>(ClientError.Offline), failures)
        assertEquals(emptyList(), log.problems())
    }

    @Test
    fun clientsDroppedByAStoppingServerDoNotAllReconnectInTheSameInstant() = runTest {
        val clients = List(8) { seed ->
            val opens = Opens()
            val opened = mutableListOf<Channel<SubscribeResponse>>()
            val stream = stream(opens, random = Random(seed)) { liveChannel().also { opened += it } }
            Triple(stream, opens, opened)
        }
        advanceTimeBy(20.seconds)
        clients.forEach { (stream) -> stream.wake() }
        advanceTimeBy(20.seconds)

        val dropped = testScheduler.currentTime
        clients.forEach { (_, _, opened) -> opened.single().close(GrpcException(GrpcStatus.UNAVAILABLE, "the server is stopping, reconnect")) }
        advanceTimeBy(6.seconds)

        val waits = clients.map { (_, opens) -> (opens.times[1] - dropped).milliseconds }
        assertTrue(waits.all { it <= 5.seconds }, waits.toString())
        assertTrue(waits.max() - waits.min() > 2.seconds, waits.toString())
    }

    @Test
    fun aNetworkThatReturnsAfterAServerDropCutsTheWait() = runTest {
        val opens = Opens()
        val opened = mutableListOf<Channel<SubscribeResponse>>()
        val stream = stream(opens) { liveChannel().also { opened += it } }
        advanceTimeBy(40.seconds)
        opened.single().close(GrpcException(GrpcStatus.UNAVAILABLE, "the server is stopping, reconnect"))
        runCurrent()
        assertEquals(1, opens.requests.size)

        stream.wake()
        runCurrent()

        assertEquals(2, opens.requests.size)
    }

    @Test
    fun aLiveStreamCutByTheNetworkReconnectsAtOnce() = runTest {
        val opens = Opens()
        val opened = mutableListOf<Channel<SubscribeResponse>>()
        stream(opens) { liveChannel().also { opened += it } }
        advanceTimeBy(40.seconds)

        opened.single().close(IOException("connection reset"))
        runCurrent()

        assertEquals(2, opens.requests.size)
    }

    @Test
    fun anAttemptThatHangsOnTheOldNetworkIsReplacedAsSoonAsTheNetworkChanges() = runTest {
        val opens = Opens()
        val stream = stream(opens) { n -> if (n == 1) Channel(Channel.UNLIMITED) else liveChannel() }
        advanceTimeBy(5.seconds)
        assertEquals(1, opens.times.size)

        stream.networkChanged()
        advanceTimeBy(1.seconds)

        assertEquals(2, opens.times.size)
        assertTrue(stream.link.value is StreamLink.Online)
    }

    @Test
    fun aNetworkThatKeepsChangingReopensTheStreamAtMostEveryFifteenSeconds() = runTest {
        val opens = Opens()
        val stream = stream(opens) { liveChannel() }
        repeat(600) {
            advanceTimeBy(1.seconds)
            stream.networkChanged()
        }

        val settled = opens.times.filter { it >= 5.minutes.inWholeMilliseconds }
        assertTrue(settled.size <= 21, "${settled.size} opens in five minutes")
    }

    @Test
    fun aStreamReopenedByTheWatchdogCancelsTheCallItLeft() = runTest {
        val opened = mutableListOf<Channel<SubscribeResponse>>()
        stream(Opens()) { Channel<SubscribeResponse>(Channel.UNLIMITED).also { opened += it } }

        runCurrent()
        advanceTimeBy(STREAM_WATCHDOG + 1.seconds)

        assertEquals(2, opened.size)
        assertTrue(opened[0].isClosedForSend)
        assertFalse(opened[1].isClosedForSend)
    }

    @Test
    fun aSubscribeCancelledUnderTheStreamIsRetriedInsteadOfEndingTheStream() = runTest {
        val opens = Opens()
        stream(opens) { n ->
            if (n == 1) throw kotlinx.coroutines.CancellationException("request channel cancelled by the failed call")
            Channel(Channel.UNLIMITED)
        }

        advanceTimeBy(2.seconds)

        assertEquals(2, opens.requests.size)
    }

    @Test
    fun failedAttemptsWaitLongerEachTimeUpToTheCap() = runTest {
        val opens = Opens()
        stream(opens) { throw IOException("down") }

        advanceTimeBy(20.minutes)

        val gaps = opens.times.zipWithNext { a, b -> (b - a).milliseconds }
        assertTrue(gaps.size >= 8, gaps.toString())
        assertTrue(gaps[0] in 500.milliseconds..1.seconds, gaps.toString())
        assertTrue(gaps[1] in 1.seconds..2.seconds, gaps.toString())
        assertTrue(gaps[2] in 2.seconds..4.seconds, gaps.toString())
        assertTrue(gaps.drop(6).all { it in 30.seconds..60.seconds }, gaps.toString())
    }

    @Test
    fun aRefusedSubscribeIsNotRepeatedBeforeTheServersRetryAfterEvenWhenTheNetworkReturns() = runTest {
        val opens = Opens()
        val stream = stream(opens) { throw ClientError.Limit("stream_rate_limited", 10.seconds) }
        runCurrent()

        stream.wake()
        advanceTimeBy(10.seconds - 1.milliseconds)
        assertEquals(1, opens.requests.size)

        advanceTimeBy(1.seconds)
        assertEquals(2, opens.requests.size)
    }

    @Test
    fun aRefusedSubscribeIsNotRepeatedBeforeTheServersRetryAfterWhenTheStreamIsWantedAgain() = runTest {
        val env = testEnv()
        val opens = Opens()
        val wanted = MutableStateFlow(true)
        val stream = Stream(
            env = env,
            source = StreamSource { _, _ ->
                opens.times += testScheduler.currentTime
                throw ClientError.Limit("stream_rate_limited", 10.seconds)
            },
            wanted = wanted,
            flags = MutableStateFlow(flags),
            serverClock = ServerClock(TestClock(testScheduler)),
            onFailure = {},
            apply = {},
            random = Random(7),
        )
        env.scope.launch { stream.run() }
        runCurrent()

        wanted.value = false
        runCurrent()
        wanted.value = true
        advanceTimeBy(10.seconds - 1.milliseconds)
        assertEquals(1, opens.times.size)

        advanceTimeBy(1.seconds)
        assertEquals(2, opens.times.size)
    }

    @Test
    fun aNetworkThatReturnsWhileAnAttemptIsFailingReconnectsAtOnce() = runTest {
        val opens = Opens()
        val failing = CompletableDeferred<Unit>()
        val stream = stream(opens) { n ->
            if (n == 4) failing.await()
            if (n <= 4) throw IOException("down")
            Channel(Channel.UNLIMITED)
        }
        advanceTimeBy(10.seconds)
        assertEquals(4, opens.requests.size)

        stream.wake()
        failing.complete(Unit)
        runCurrent()

        assertEquals(5, opens.requests.size)
    }

    @Test
    fun aStreamThatFailsWhileTheNetworkFlapsDoesNotStartItsLadderOverWithEveryWake() = runTest {
        for (every in listOf(3.seconds, 45.seconds, 90.seconds)) {
            val opens = Opens()
            val stream = stream(opens) { throw IOException("down") }
            val start = testScheduler.currentTime.milliseconds
            while (testScheduler.currentTime.milliseconds - start < 20.minutes) {
                stream.wake()
                advanceTimeBy(every)
            }

            val lastTen = opens.times.count { it.milliseconds - start >= 10.minutes }
            assertTrue(lastTen <= 41, "a wake every $every opened it $lastTen times in ten minutes")
        }
    }

    @Test
    fun aNetworkThatReturnsRightAfterAnotherWakeIsUsedWithinFifteenSeconds() = runTest {
        val opens = Opens()
        val stream = stream(opens) { throw IOException("down") }
        advanceTimeBy(20.minutes)
        repeat(20) {
            stream.wake()
            advanceTimeBy(3.seconds)
        }
        val before = opens.times.size

        stream.wake()
        advanceTimeBy(15.seconds + 1.milliseconds)
        assertTrue(opens.times.size > before)
    }

    @Test
    fun aNetworkThatReturnsLongAfterAFlapReconnectsAtOnceAndStartsTheLadderOver() = runTest {
        val opens = Opens()
        val stream = stream(opens) { throw IOException("down") }
        repeat(20) {
            stream.wake()
            advanceTimeBy(3.seconds)
        }
        advanceTimeBy(10.minutes)
        val before = opens.times.size

        stream.wake()
        runCurrent()
        assertEquals(before + 1, opens.times.size)
        advanceTimeBy(1.seconds)
        assertEquals(before + 2, opens.times.size)
    }

    @Test
    fun aNetworkThatReturnsAfterAStableStreamStartsTheLadderOverHoweverThatStreamEnded() = runTest {
        for (released in listOf(false, true)) {
            val opens = Opens()
            val wanted = MutableStateFlow(true)
            var live: Channel<SubscribeResponse>? = null
            val stream = stream(opens, wanted = wanted) { live ?: throw IOException("down") }
            advanceTimeBy(1.minutes)
            val opened = liveChannel()
            live = opened
            stream.wake()
            runCurrent()
            assertEquals(StreamLink.Online(flags), stream.link.value)
            advanceTimeBy(40.seconds)

            live = null
            if (released) {
                wanted.value = false
                runCurrent()
                wanted.value = true
            } else {
                opened.close()
            }
            advanceTimeBy(2.minutes)
            val before = opens.times.size

            stream.wake()
            runCurrent()
            assertEquals(before + 1, opens.times.size)
            advanceTimeBy(1.seconds)
            assertEquals(before + 2, opens.times.size, "released: $released")
        }
    }

    @Test
    fun aFriendDoesNotSeeLastSeenForTheRestOfTheBackoffWhenThePathReturnsUnreported() = runTest {
        val answers = MutableStateFlow(0)
        var down = true
        val stream = stream(Opens(), answers = answers) { if (down) throw IOException("down") else liveChannel() }
        advanceTimeBy(5.minutes)

        down = false
        answers.value++
        runCurrent()

        assertEquals(StreamLink.Online(flags), stream.link.value)
    }

    @Test
    fun aWaitAfterASignInThatCouldNotReachTheServerIsCutByAnAnsweredCall() = runTest {
        val opens = Opens()
        val answers = MutableStateFlow(0)
        stream(opens, answers = answers) { throw ClientError.Offline }
        advanceTimeBy(5.minutes)
        val before = opens.times.size

        answers.value++
        runCurrent()

        assertEquals(before + 1, opens.times.size)
    }

    @Test
    fun aWaitAfterASilentStreamIsCutByAnAnsweredCall() = runTest {
        val opens = Opens()
        val answers = MutableStateFlow(0)
        stream(opens, answers = answers) { Channel(Channel.UNLIMITED) }
        runCurrent()
        advanceTimeBy(STREAM_WATCHDOG)
        runCurrent()
        assertEquals(1, opens.requests.size)

        answers.value++
        runCurrent()

        assertEquals(2, opens.requests.size)
    }

    @Test
    fun anAttemptAfterAnAnswerCutThatFailsContinuesTheBackoffLadder() = runTest {
        val opens = Opens()
        val answers = MutableStateFlow(0)
        stream(opens, answers = answers) { throw IOException("down") }
        advanceTimeBy(5.minutes)
        val before = opens.times.size

        answers.value++
        runCurrent()
        assertEquals(before + 1, opens.times.size)

        advanceTimeBy(30.seconds - 1.milliseconds)
        assertEquals(before + 1, opens.times.size)
        advanceTimeBy(30.seconds + 2.milliseconds)
        assertEquals(before + 2, opens.times.size)
    }

    @Test
    fun aStreamThatFailsWhileCallsAreAnsweredOpensAtMostOnceMoreAMinute() = runTest {
        val opens = Opens()
        val answers = MutableStateFlow(0)
        stream(opens, answers = answers) { throw IOException("down") }
        advanceTimeBy(5.minutes)
        val warm = opens.times.size

        repeat(600) {
            answers.value++
            advanceTimeBy(1.seconds)
        }

        val times = opens.times.drop(warm)
        val busiest = times.maxOf { from -> times.count { it >= from && it < from + 60_000 } }
        assertTrue(busiest <= 3, times.toString())
        assertTrue(times.zipWithNext { a, b -> b - a }.any { it < 30_000 }, times.toString())
    }

    @Test
    fun anAnsweredCallDoesNotShortenARefusalsRetryAfter() = runTest {
        val (quiet, answered) = opensWhileCallsAreAnswered { throw ClientError.Limit("stream_rate_limited", 90.seconds) }

        assertEquals(quiet, answered)
    }

    @Test
    fun anAnsweredCallDoesNotCutTheWaitAfterAGrpcRefusal() = runTest {
        listOf(GrpcStatus.INTERNAL, GrpcStatus.ABORTED, GrpcStatus.UNAVAILABLE).forEach { status ->
            val (quiet, answered) = opensWhileCallsAreAnswered { throw GrpcException(status, "refused") }

            assertEquals(quiet, answered, status.name)
        }
    }

    @Test
    fun anAnsweredCallKeepsTheSpreadAfterAServerDropThatANetworkWakeStillCuts() = runTest {
        val opens = Opens()
        val answers = MutableStateFlow(0)
        val opened = mutableListOf<Channel<SubscribeResponse>>()
        val stream = stream(opens, answers = answers) { liveChannel().also { opened += it } }
        advanceTimeBy(40.seconds)
        opened.single().close(GrpcException(GrpcStatus.UNAVAILABLE, "the server is stopping, reconnect"))
        runCurrent()

        answers.value++
        runCurrent()
        assertEquals(1, opens.requests.size)

        stream.wake()
        runCurrent()
        assertEquals(2, opens.requests.size)
    }

    @Test
    fun callsAnsweredBeforeTheWaitStartsDoNotCutIt() = runTest {
        val opens = Opens()
        val answers = MutableStateFlow(0)
        stream(opens, answers = answers, onFailure = { answers.value++ }) {
            answers.value++
            throw IOException("down")
        }

        advanceTimeBy(400.milliseconds)

        assertEquals(1, opens.requests.size)
    }

    @Test
    fun aStreamThatGotItsFirstMessageLogsThatItIsOnlineOncePerConnection() = runTest {
        val log = RecordingLogger()
        Stream(
            env = testEnv(log),
            source = StreamSource { _, _ ->
                Channel<SubscribeResponse>(Channel.UNLIMITED).also {
                    it.trySend(SubscribeResponse(heartbeat = Heartbeat()))
                    it.trySend(SubscribeResponse(heartbeat = Heartbeat()))
                }
            },
            wanted = MutableStateFlow(true),
            flags = MutableStateFlow(flags),
            serverClock = ServerClock(TestClock(testScheduler)),
            onFailure = {},
            apply = {},
            random = Random(7),
        ).also { backgroundScope.launch { it.run() } }

        runCurrent()

        assertEquals(1, log.fields("info:delivery_stream_online").size)
        assertTrue(log.fields("info:delivery_stream_online").first().containsKey("open_ms"))
    }

    @Test
    fun aStreamEndedByAFailedApplyLogsTheMessageAndWhereItWasThrown() = runTest {
        val log = RecordingLogger()
        Stream(
            env = testEnv(log),
            source = StreamSource { _, _ -> Channel<SubscribeResponse>(Channel.UNLIMITED).also { it.trySend(SubscribeResponse(heartbeat = Heartbeat())) } },
            wanted = MutableStateFlow(true),
            flags = MutableStateFlow(flags),
            serverClock = ServerClock(TestClock(testScheduler)),
            onFailure = {},
            apply = { throw IOException("apply failed") },
            random = Random(7),
        ).also { backgroundScope.launch { it.run() } }

        runCurrent()

        val ended = log.fields("info:delivery_stream_ended").first()
        assertEquals(null, ended["reason"])
        assertEquals("apply failed", log.causes("info:delivery_stream_ended").first()?.message)
        assertTrue((ended["at"] as String).startsWith(StreamTest::class.qualifiedName!!), "at=${ended["at"]}")
    }
}

class StreamHoldTest {
    @Test
    fun androidKeepsTheStreamForThirtySecondsAfterTheUserLeaves() = runTest {
        val hold = StreamHold(StreamPolicy.WhilePresent)
        backgroundScope.launch { hold.run() }
        runCurrent()
        assertFalse(hold.holds.value)

        hold.setPresent(true)
        runCurrent()
        assertTrue(hold.holds.value)

        hold.setPresent(false)
        advanceTimeBy(ABSENT_GRACE - 1.milliseconds)
        assertTrue(hold.holds.value)
        advanceTimeBy(2.milliseconds)
        assertFalse(hold.holds.value)
    }

    @Test
    fun aQuickLockAndUnlockNeverClosesTheStream() = runTest {
        val hold = StreamHold(StreamPolicy.WhilePresent)
        backgroundScope.launch { hold.run() }
        hold.setPresent(true)
        runCurrent()

        hold.setPresent(false)
        advanceTimeBy(10.seconds)
        hold.setPresent(true)
        advanceTimeBy(2.minutes)

        assertTrue(hold.holds.value)
    }

    @Test
    fun desktopHoldsTheStreamWhetherOrNotTheUserIsPresent() = runTest {
        val hold = StreamHold(StreamPolicy.Always)
        backgroundScope.launch { hold.run() }

        advanceTimeBy(5.minutes)

        assertTrue(hold.holds.value)
        assertFalse(hold.present.value)
    }
}
