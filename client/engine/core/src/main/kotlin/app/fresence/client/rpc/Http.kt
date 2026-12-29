package app.fresence.client.rpc

import com.squareup.wire.GrpcClient
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.ConnectionPool
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.time.Duration
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

const val CLIENT_HEADER = "Fresence-Client"
private val UNARY_CALL_TIMEOUT = Duration.ofSeconds(30)
val DEFAULT_READ_TIMEOUT: Duration = Duration.ofSeconds(10)
private const val AUTHORIZATION = "Authorization"
private const val HTTP_OK = 200

// One client per Core: tus, downloads and gRPC derive from it. platformVersion is "<platform>/<version>" with the
// platform one of android, desktop-linux, desktop-windows.
fun buildHttp(origin: String, platformVersion: String, tokens: TokenCache, readTimeout: Duration = DEFAULT_READ_TIMEOUT): OkHttpClient = OkHttpClient.Builder()
    .readTimeout(readTimeout)
    .protocols(if (origin.startsWith("http://")) listOf(Protocol.H2_PRIOR_KNOWLEDGE) else listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
    .addInterceptor(HeadersInterceptor(platformVersion, tokens, origin.toHttpUrl()))
    .build()

// The connections of the network the device is on. OkHttp hands out a pooled connection of the network it left until a read
// on it times out, so a new network starts with an empty pool. Calls in flight end on the pool they started with, or are
// cancelled there.
internal class NetworkPool(private val first: OkHttpClient) {
    private val current = MutableStateFlow(first.connectionPool)

    fun renew(): ConnectionPool = current.getAndUpdate { ConnectionPool() }

    fun newCall(http: OkHttpClient, request: Request): Call = under(http).let {
        it.newCall(request.newBuilder().tag(ConnectionPool::class.java, it.connectionPool).build())
    }

    fun cancelCalls(left: ConnectionPool) = first.dispatcher.run { queuedCalls() + runningCalls() }
        .filter { it.request().tag(ConnectionPool::class.java) === left }
        .forEach(Call::cancel)

    fun under(http: OkHttpClient): OkHttpClient = current.value.let { if (it === http.connectionPool) http else http.newBuilder().connectionPool(it).build() }
}

internal fun buildGrpc(http: OkHttpClient, origin: String, pool: NetworkPool = NetworkPool(http), onAnswer: () -> Unit = {}): GrpcClient =
    GrpcClient.Builder().callFactory(TracingCallFactory(unaryHttp(http, onAnswer), pool)).baseUrl(origin).build()

// Subscribe stays open for as long as the session lives; STREAM_WATCHDOG catches its silence instead.
internal fun buildStreamGrpc(http: OkHttpClient, origin: String, pool: NetworkPool): GrpcClient =
    GrpcClient.Builder().callFactory(TracingCallFactory(http.newBuilder().readTimeout(Duration.ZERO).build(), pool)).baseUrl(origin).build()

// The whole call, reply body included, ends within UNARY_CALL_TIMEOUT. Tus uploads and downloads share http without
// it: a large file on a slow link may take longer. No read timeout: OkHttp 5.5.1 keeps the read timeout of the call that
// opened a CONNECT tunnel on the tunnel's socket, so behind an HTTP proxy the whole HTTP/2 connection, Subscribe on it
// included, dies after that long without a frame.
internal fun unaryHttp(http: OkHttpClient, onAnswer: () -> Unit = {}): OkHttpClient =
    http.newBuilder().callTimeout(UNARY_CALL_TIMEOUT).readTimeout(Duration.ZERO).addInterceptor(serverErrors).addInterceptor(answers(onAnswer)).build()

private fun answers(onAnswer: () -> Unit) = Interceptor { chain ->
    chain.proceed(chain.request()).also { if (it.code == HTTP_OK) onAnswer() }
}

internal sealed class BareAnswer(status: Int) : IOException("server answered HTTP $status")

// Wire reports a 5xx without grpc-status, a proxy's answer, as a plain IOException, no different from a lost connection.
internal class ServerErrorStatus(status: Int) : BareAnswer(status)

private const val HTTP_VERSION_NOT_SUPPORTED = 505

// A server older than this client answers a new method with UNIMPLEMENTED, and a new service with HTTP 404. Behind a proxy
// that speaks HTTP/1.1 to it connect-go answers a new method with a bare 505: it takes an unknown call for a two-way stream.
internal class UnknownRoute(status: Int) : BareAnswer(status)

// Runs a call such a server may lack; false when it does.
internal inline fun unlessMissing(call: () -> Unit): Boolean = try {
    call()
    true
} catch (e: IOException) {
    val missing = generateSequence<Throwable>(e) { it.cause }
        .any { it is UnknownRoute || it is GrpcException && it.grpcStatus == GrpcStatus.UNIMPLEMENTED }
    if (!missing) throw e
    false
}

private val serverErrors = Interceptor { chain ->
    val response = chain.proceed(chain.request())
    if (response.header("grpc-status") == null) {
        val failure = when {
            response.code == HTTP_NOT_FOUND || response.code == HTTP_VERSION_NOT_SUPPORTED -> UnknownRoute(response.code)
            response.code >= HTTP_SERVER_ERROR -> ServerErrorStatus(response.code)
            else -> null
        }
        if (failure != null) {
            response.close()
            throw failure
        }
    }
    response
}

// Tus, downloads and feedback reports keep the 10 s read timeout, so a tunnel they open dies idle after that long. They
// get a pool of their own: the Subscribe stream and the unary calls never ride a tunnel such a call opened.
internal fun mediaHttp(http: OkHttpClient): OkHttpClient = http.newBuilder().connectionPool(ConnectionPool()).build()

internal fun publicHttp(http: OkHttpClient): OkHttpClient = http.newBuilder().protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1)).build()

// Closing a pooled TLS socket writes to it, and Android refuses a write on the main thread.
// One switch for all the clients: a cancelled caller is thrown out on the way back from the first.
internal suspend fun shutDown(io: CoroutineContext, vararg clients: OkHttpClient) = withContext(NonCancellable + io) {
    clients.forEach {
        it.dispatcher.executorService.shutdown()
        it.connectionPool.evictAll()
    }
}

// The token and the trace go only to our origin: the same client also fetches release files, chess.com and image pages.
private class HeadersInterceptor(private val platformVersion: String, private val tokens: TokenCache, private val origin: HttpUrl) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val original = chain.request()
        val request = original.newBuilder().header(CLIENT_HEADER, platformVersion)
        val own = original.url.host == origin.host && original.url.port == origin.port
        if (own) {
            tokens.current()?.let { request.header(AUTHORIZATION, "Bearer $it") }
            request.header(TRACEPARENT, traceparent(original.tag(TraceId::class.java)?.value ?: newTraceId()))
        }
        return chain.proceed(request.build())
    }
}

suspend fun Call.await(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = continuation.resumeWithException(e)

        override fun onResponse(call: Call, response: Response) = continuation.resume(response) { _, value, _ -> value.close() }
    })
}
