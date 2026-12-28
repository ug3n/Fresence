package app.fresence.client.rpc

import app.fresence.client.FakeHost
import app.fresence.client.RecordingLogger
import app.fresence.client.TestClock
import app.fresence.client.aesKey
import app.fresence.client.delivery.PresenceFlags
import app.fresence.client.delivery.Stream
import app.fresence.client.delivery.StreamSource
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.ServerClock
import app.fresence.client.runtime.SystemClock
import app.fresence.client.scenario
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.FileStateStore
import app.fresence.client.store.KeyStore
import app.fresence.client.tempDir
import app.fresence.client.testEnv
import app.fresence.model.ClientError
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.delivery.v1.SubscribeResponse
import fresence.identity.v1.ChallengeRequest
import fresence.identity.v1.GrpcSessionServiceClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okio.ByteString
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import kotlin.concurrent.thread
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private val TRACEPARENT_FORMAT = Regex("00-([0-9a-f]{32})-[0-9a-f]{16}-01")
private const val CHALLENGE = "/fresence.identity.v1.SessionService/Challenge"
private const val GRPC_INTERNAL = 13
private const val GRPC_UNAVAILABLE = 14
private const val PIPE_READ = 64
private const val HTTP_BAD_GATEWAY = 502
private const val HTTP_VERSION_NOT_SUPPORTED = 505

private val sharedKey = aesKey()

private fun http1(host: FakeHost, tokens: TokenCache): OkHttpClient =
    buildHttp(host.url, "android/0.1.0", tokens).newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()

class TraceTest {
    @Test
    fun everyRequestToTheOriginCarriesItsOwnTraceparentAndOtherHostsNone() = runTest {
        FakeHost().use { own ->
            FakeHost().use { other ->
                own.serve("/x", "")
                other.serve("/x", "")
                val client = http1(own, TokenCache(TestClock(testScheduler)))

                client.newCall(Request.Builder().url("${own.url}/x").build()).await().close()
                client.newCall(Request.Builder().url("${own.url}/x").build()).await().close()
                client.newCall(Request.Builder().url("${other.url}/x").build()).await().close()

                assertEquals(2, own.traceparents.size)
                assertTrue(own.traceparents.all { TRACEPARENT_FORMAT.matches(it) }, own.traceparents.toString())
                assertNotEquals(own.traceparents[0], own.traceparents[1])
                assertEquals(emptyList(), other.traceparents)
            }
        }
    }

    @Test
    fun aFailedCallIsLoggedWithTheTraceItSentToTheServer() = runTest {
        FakeHost().use { host ->
            host.grpcStatuses[CHALLENGE] = GRPC_INTERNAL
            val log = RecordingLogger()
            val env = testEnv(TracedLogger(log))
            val tokens = TokenCache(env.clock)
            val sessions = GrpcSessionServiceClient(buildGrpc(http1(host, tokens), host.url))
            val keys = KeyStore(env, FileStateStore(File(tempDir(), "keys.pb"), AesGcmCipher(key = { sharedKey }), log))
            val session = Session(env, sessions, keys, host.url, NoSigner, tokens)

            assertFailsWith<ClientError.Failed> { session.callPublic { sessions.Challenge().execute(ChallengeRequest()) } }

            val sent = TRACEPARENT_FORMAT.matchEntire(host.traceparents.single())!!.groupValues[1]
            assertEquals(sent, log.fields("warn:rpc_failed").single()["trace_id"])
        }
    }

    @Test
    fun aLineCarriesTheTraceInsideATracedBlockAndItsChildrenOnly() = runTest {
        val log = RecordingLogger()
        val traced = TracedLogger(log)
        var trace: String? = null

        traced {
            trace = currentTraceId()
            traced.warn("handled", "code" to 1)
            coroutineScope { launch { traced.info("child") } }
        }
        traced.info("outside")

        assertEquals(mapOf("code" to 1, "trace_id" to assertNotNull(trace)), log.fields("warn:handled").single())
        assertEquals(mapOf("trace_id" to trace), log.fields("info:child").single())
        assertEquals(emptyMap(), log.fields("info:outside").single())
    }

    @Test
    fun aWriteThatNeverReachedTheServerIsNotSentAndOneThatMayHaveIsOffline() = runTest {
        val refused = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        assertEquals(ClientError.NotSent, challengeFailure("http://127.0.0.1:$refused"))

        ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { server ->
            thread(isDaemon = true) {
                while (!server.isClosed) {
                    val client = runCatching { server.accept() }.getOrNull() ?: break
                    client.use { it.getInputStream().read(ByteArray(PIPE_READ)) }
                }
            }
            assertEquals(ClientError.Offline, challengeFailure("http://127.0.0.1:${server.localPort}"))
        }

        FakeHost().use { host ->
            host.grpcStatuses[CHALLENGE] = GRPC_UNAVAILABLE
            assertEquals(ClientError.Offline, challengeFailure(host.url))
        }
    }

    @Test
    fun anAnswerWithoutAGrpcStatusIsNotTakenForALostConnection() = runTest {
        FakeHost().use { host ->
            for (status in listOf(HTTP_BAD_GATEWAY, HTTP_NOT_FOUND, HTTP_VERSION_NOT_SUPPORTED)) {
                host.statuses[CHALLENGE] = status
                assertFalse(lostConnection(host.url), "$status")
            }
        }
        val refused = ServerSocket(0, 1, InetAddress.getLoopbackAddress()).use { it.localPort }
        assertTrue(lostConnection("http://127.0.0.1:$refused"))
    }

    @Test
    fun aCallTheServerBehindAProxyLacksCountsAsMissing() = runTest {
        FakeHost().use { host ->
            val sessions = GrpcSessionServiceClient(buildGrpc(OkHttpClient(), host.url))
            for (status in listOf(HTTP_NOT_FOUND, HTTP_VERSION_NOT_SUPPORTED)) {
                host.statuses[CHALLENGE] = status
                assertFalse(unlessMissing { sessions.Challenge().execute(ChallengeRequest()) }, "$status")
            }
            host.statuses[CHALLENGE] = HTTP_BAD_GATEWAY
            assertFails { unlessMissing { sessions.Challenge().execute(ChallengeRequest()) } }
        }
    }

    private suspend fun lostConnection(origin: String): Boolean {
        val sessions = GrpcSessionServiceClient(buildGrpc(OkHttpClient(), origin))
        val judged: suspend () -> Boolean = {
            tellingLost({ failure, lost ->
                assertEquals(ClientError.Offline, failure)
                lost
            }) {
                mapErrors(RecordingLogger()) { sessions.Challenge().execute(ChallengeRequest()) }
                error("the call did not fail")
            }
        }
        return withContext(Dispatchers.IO) { judged() }
    }

    private suspend fun challengeFailure(origin: String): ClientError {
        val sessions = GrpcSessionServiceClient(buildGrpc(OkHttpClient(), origin))
        val failure = assertFails { withContext(Dispatchers.IO) { sessions.Challenge().execute(ChallengeRequest()) } }
        return failure.toWriteError()
    }

    @Test
    fun aFailureAfterTheStreamOpensIsLoggedWithTheTraceOfThatOpening() = scenario {
        val log = RecordingLogger()
        val opened = CompletableDeferred<String?>()
        val failed = CompletableDeferred<ClientError>()
        val stream = Stream(
            env = CoreEnv(this, CoreDispatchers.Default, SystemClock, TracedLogger(log)),
            source = StreamSource { _, _ ->
                opened.complete(currentTraceId())
                Channel<SubscribeResponse>().apply { close(GrpcException(GrpcStatus.INTERNAL, "internal error", null, null)) }
            },
            wanted = MutableStateFlow(true),
            flags = MutableStateFlow(PresenceFlags(present = true)),
            serverClock = ServerClock(TestClock(TestCoroutineScheduler())),
            onFailure = { failed.complete(it) },
            apply = {},
            random = Random(7),
        )
        val job = launch { stream.run() }
        try {
            val sent = assertNotNull(opened.await())
            assertEquals(ClientError.Failed("internal"), failed.await())
            assertEquals(sent, log.fields("warn:rpc_failed").first()["trace_id"])
        } finally {
            job.cancelAndJoin()
        }
    }
}

private object NoSigner : DeviceSigner {
    override val deviceId: ByteString = ByteString.EMPTY

    override fun sign(message: ByteString): ByteString = error("a public call signs nothing")
}
