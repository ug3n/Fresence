package app.fresence.client.delivery

import app.fresence.client.crypto.instantOf
import app.fresence.client.rpc.errorInfoOf
import app.fresence.client.rpc.toClientError
import app.fresence.client.rpc.traced
import app.fresence.client.runtime.Backoff
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.catchNonCancel
import app.fresence.client.runtime.pause
import app.fresence.model.ClientError
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import com.squareup.wire.GrpcStreamingCall
import fresence.delivery.v1.SubscribeRequest
import fresence.delivery.v1.SubscribeResponse
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.consume
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okio.IOException
import kotlin.random.Random
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

val STREAM_WATCHDOG = 60.seconds
private val STREAM_STABLE = 30.seconds
private val BACKOFF_FIRST = 1.seconds
private val BACKOFF_CAP = 60.seconds
private val SERVER_DROP_SPREAD = 5.seconds
private val ANSWER_CUT_EVERY = 60.seconds
private val NETWORK_CUT_EVERY = 15.seconds
private val NETWORK_SETTLED = 5.minutes

sealed interface StreamLink {
    data object Idle : StreamLink

    data object Connecting : StreamLink

    // The flags the stream was opened with.
    data class Online(val flags: PresenceFlags) : StreamLink

    data class Backoff(val since: Instant) : StreamLink
}

data class PresenceFlags(val present: Boolean)

fun interface StreamSource {
    suspend fun open(scope: CoroutineScope, request: SubscribeRequest): ReceiveChannel<SubscribeResponse>
}

// A call that failed before the request was handed over has cancelled the requests, and only the responses hold the reason.
internal fun GrpcStreamingCall<SubscribeRequest, SubscribeResponse>.responsesTo(
    request: SubscribeRequest,
    scope: CoroutineScope,
): ReceiveChannel<SubscribeResponse> {
    val (requests, responses) = executeIn(scope)
    requests.trySend(request)
    requests.close()
    return responses
}

private class SilentStream : IOException("no message within the watchdog")

private class NetworkLeft : IOException("the device moved to another network")

// One Subscribe at a time while wanted is true. Messages are applied in order by a worker, so a slow apply never
// stops the reading that feeds the watchdog; an apply that fails ends the connection, and the next one reads the log from the stored cursors,
// so nothing is lost.
internal class Stream(
    private val env: CoreEnv,
    private val source: StreamSource,
    private val wanted: StateFlow<Boolean>,
    private val flags: StateFlow<PresenceFlags>,
    private val serverClock: ServerClock,
    private val onFailure: suspend (ClientError) -> Unit,
    private val apply: suspend (SubscribeResponse) -> Unit,
    private val random: Random,
    private val answers: StateFlow<Int> = MutableStateFlow(0),
) {
    private val mutableLink = MutableStateFlow<StreamLink>(StreamLink.Idle)
    private val wakes = MutableStateFlow(0)
    private val networks = MutableStateFlow(0)

    // Kept across holds: neither a wake nor a new hold may open before the server's retry_after has passed.
    private var refusedUntil = Duration.ZERO

    // Kept across holds and never re-armed by going live: a stream that fails while calls succeed stays within the server's open limit.
    private var nextAnswerCut = Duration.ZERO

    // Kept across holds until a stream stays up: a network that comes and goes must not reopen a failing one without end.
    private var lastNetworkCut: Duration? = null

    val link: StateFlow<StreamLink> = mutableLink.asStateFlow()

    private val mutableHeartbeats = MutableStateFlow(0L)

    // Counted as they are read, so a slow apply does not delay the answer the server waits for.
    val heartbeats: StateFlow<Long> = mutableHeartbeats.asStateFlow()

    fun wake() {
        wakes.update { it + 1 }
    }

    fun networkChanged() {
        networks.update { it + 1 }
        wake()
    }

    suspend fun run() {
        wanted.collectLatest { on ->
            if (on) hold() else mutableLink.value = StreamLink.Idle
        }
    }

    private suspend fun hold() {
        val backoff = Backoff(BACKOFF_FIRST, BACKOFF_CAP, random)
        var since: Instant? = null
        mutableLink.value = StreamLink.Connecting
        while (true) {
            env.pace.pause(refusedUntil - env.clock.monotonic())
            val seen = wakes.value
            val attempt = attempt()
            val staleWakes = if (attempt.droppedByServer) wakes.value else seen
            val failure = attempt.error
            (failure as? ClientError.Limit)?.retryAfter?.let { refusedUntil = env.clock.monotonic() + it }
            if (failure != null) catchNonCancel({ e -> env.log.info("delivery_stream_failure_unresolved", cause = e) }) { onFailure(failure) }
            if (attempt.stable) backoff.reset()
            since = if (attempt.live) null else since ?: env.clock.now()
            mutableLink.value = StreamLink.Backoff(since ?: env.clock.now())
            val spread = if (attempt.droppedByServer) SERVER_DROP_SPREAD * random.nextDouble() else Duration.ZERO
            val wait = maxOf(if (attempt.stable) Duration.ZERO else backoff.next(), spread)
            if (wait > Duration.ZERO && waitOutBackoff(wait, staleWakes, attempt.unanswered)) backoff.reset()
        }
    }

    // True when a network wake cut the wait and the ladder starts over. An answered call cuts it too, but the ladder goes on.
    private suspend fun waitOutBackoff(wait: Duration, staleWakes: Int, unanswered: Boolean): Boolean {
        val staleAnswers = answers.value
        val lastCut = lastNetworkCut
        val byNetwork = env.pace.race(wait) {
            merge(
                wakes.filter { it != staleWakes }.map {
                    if (lastCut != null) env.pace.pause(lastCut + NETWORK_CUT_EVERY - env.clock.monotonic())
                    true
                },
                answers.filter { unanswered && it != staleAnswers && env.clock.monotonic() >= nextAnswerCut }.map { false },
            ).first()
        }
        val now = env.clock.monotonic()
        if (byNetwork == false) nextAnswerCut = now + ANSWER_CUT_EVERY
        if (byNetwork != true) return false
        lastNetworkCut = now
        return lastCut == null || now - lastCut >= NETWORK_SETTLED
    }

    private class Attempt(val error: ClientError?, val live: Boolean, val stable: Boolean, val droppedByServer: Boolean, val unanswered: Boolean)

    private suspend fun attempt(): Attempt = traced {
        val opened = env.clock.monotonic()
        var live = false
        val network = networks.value
        var unavailable = false
        var unanswered = false
        var stable = false
        val error = try {
            catchNonCancel({ e ->
                unavailable = (e as? GrpcException)?.grpcStatus == GrpcStatus.UNAVAILABLE
                unanswered = e is ClientError.Offline || e is IOException && e !is GrpcException
                failureOf(e)
            }) {
                coroutineScope {
                    launch {
                        networks.first { it != network }
                        throw NetworkLeft()
                    }
                    try {
                        live = read(this) { live = true }
                    } finally {
                        currentCoroutineContext().job.cancelChildren()
                    }
                }
                null
            }
        } catch (e: CancellationException) {
            if (!currentCoroutineContext().isActive) {
                env.log.info(
                    "delivery_stream_cancelled",
                    "wanted" to wanted.value,
                    "live" to live,
                    "open_ms" to (env.clock.monotonic() - opened).inWholeMilliseconds,
                )
            }
            currentCoroutineContext().ensureActive()
            failureOf(e)
        } finally {
            stable = live && env.clock.monotonic() - opened >= STREAM_STABLE
            if (stable) lastNetworkCut = null
        }
        Attempt(error, live, stable, droppedByServer = live && unavailable, unanswered = unanswered)
    }

    private suspend fun read(scope: CoroutineScope, onLive: () -> Unit): Boolean {
        val f = flags.value
        val opened = env.clock.monotonic()
        return source.open(scope, SubscribeRequest(present = f.present)).consume {
            val queue = Channel<SubscribeResponse>(Channel.UNLIMITED)
            val worker = scope.launch { for (message in queue) apply(message) }
            var live = false
            catchNonCancel({ e ->
                queue.close()
                worker.join()
                throw e
            }) {
                while (true) {
                    val result = withTimeoutOrNull(STREAM_WATCHDOG) { receiveCatching() } ?: throw SilentStream()
                    val message = result.getOrNull()
                    if (message == null) {
                        result.exceptionOrNull()?.let { throw it }
                        break
                    }
                    message.heartbeat?.server_time?.let { serverClock.learn(instantOf(it)) }
                    if (!live) {
                        live = true
                        onLive()
                        mutableLink.value = StreamLink.Online(f)
                        env.log.info("delivery_stream_online", "open_ms" to (env.clock.monotonic() - opened).inWholeMilliseconds)
                    }
                    if (message.heartbeat != null) mutableHeartbeats.update { it + 1 }
                    queue.send(message)
                }
            }
            queue.close()
            worker.join()
            live
        }
    }

    private fun failureOf(e: Exception): ClientError {
        val reason = (e as? GrpcException)?.let { errorInfoOf(it)?.reason }
        env.log.info(
            "delivery_stream_ended",
            "reason" to reason,
            "at" to e.stackTrace.firstOrNull()?.let { "${it.className}.${it.methodName}:${it.lineNumber}" },
            cause = e,
        )
        e.suppressed.firstOrNull()?.let { env.log.info("delivery_stream_suppressed", cause = it) }
        return e.toClientError(env.log)
    }
}
