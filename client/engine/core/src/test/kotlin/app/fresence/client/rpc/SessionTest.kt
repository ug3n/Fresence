package app.fresence.client.rpc

import app.fresence.client.FakeHost
import app.fresence.client.SeededRunner
import app.fresence.client.TestClock
import app.fresence.client.TestEpoch
import app.fresence.client.aesKey
import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.FileStateStore
import app.fresence.client.store.KeyStore
import app.fresence.client.tempDir
import app.fresence.client.testEnv
import app.fresence.model.ClientError
import app.fresence.model.GoneReason
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.identity.v1.AuthProof
import fresence.identity.v1.ChallengeRequest
import fresence.identity.v1.ChallengeResponse
import fresence.identity.v1.GrpcSessionServiceClient
import fresence.identity.v1.SessionServiceClient
import fresence.identity.v1.SignInRequest
import fresence.identity.v1.SignInResponse
import fresence.local.v1.Keys
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Protocol
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import kotlin.coroutines.cancellation.CancellationException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val DEVICE_ID = "device-key".encodeUtf8()
private val ACCOUNT_ID = "account-id".encodeUtf8()
private val NONCE = "nonce-1".encodeUtf8()
private const val ORIGIN = "http://127.0.0.1:1"

private class FakeSigner : DeviceSigner {
    override val deviceId: ByteString = DEVICE_ID
    val signed = mutableListOf<ByteString>()

    override fun sign(message: ByteString): ByteString {
        signed += message
        return "sig".encodeUtf8()
    }
}

private class FakeSessions(private val lifetime: kotlin.time.Duration, private val clock: TestClock) : SessionServiceClient {
    var challenges = 0
    var signIns = 0
    var signInFailure: GrpcException? = null
    var network = CompletableDeferred(Unit)
    val requests = mutableListOf<SignInRequest>()

    override fun Challenge(): GrpcCall<ChallengeRequest, ChallengeResponse> {
        val answer = GrpcCall<ChallengeRequest, ChallengeResponse> { ChallengeResponse(nonce = NONCE) }
        return object : GrpcCall<ChallengeRequest, ChallengeResponse> by answer {
            override suspend fun execute(request: ChallengeRequest): ChallengeResponse {
                challenges++
                network.await()
                return answer.execute(request)
            }
        }
    }

    override fun SignIn() = GrpcCall<SignInRequest, SignInResponse> { request ->
        signIns++
        requests += request
        signInFailure?.let { throw it }
        val expiresAt = clock.now() + lifetime
        SignInResponse(
            token = "token-$signIns",
            expires_at = java.time.Instant.ofEpochSecond(expiresAt.epochSeconds, expiresAt.nanosecondsOfSecond.toLong()),
        )
    }
}

private class Fixture(scope: TestScope, lifetime: kotlin.time.Duration = 60.minutes) {
    val env: CoreEnv = scope.testEnv()
    val clock = env.clock as TestClock
    val sessions = FakeSessions(lifetime, clock)
    val signer = FakeSigner()
    val tokens = TokenCache(clock)
    val keys = KeyStore(env, FileStateStore(File(tempDir(), "keys.pb"), AesGcmCipher(key = ::aesKeyOnce), env.log))
    val session = Session(env, sessions, keys, ORIGIN, signer, tokens)

    init {
        scope.launch { keys.edit { Keys(account_id = ACCOUNT_ID) } }
    }
}

private const val CHALLENGE = "/fresence.identity.v1.SessionService/Challenge"

private val sharedKey = aesKey()

private fun aesKeyOnce() = sharedKey

private fun unauthenticated() = GrpcException(GrpcStatus.UNAUTHENTICATED, "invalid credentials", null, null)

@RunWith(SeededRunner::class)
class SessionTest {
    @Test
    fun `a token is served until five minutes before it expires`() = runTest {
        val tokens = TokenCache(TestClock(testScheduler))
        assertNull(tokens.current())

        tokens.set("t", TestEpoch + 10.minutes)
        assertEquals("t", tokens.current())

        advanceTimeBy(4.minutes + 59.seconds)
        assertEquals("t", tokens.current())

        advanceTimeBy(1.seconds)
        assertNull(tokens.current())
    }

    @Test
    fun `a token stays valid on a wall clock thirty one days ahead of the server`() = runTest {
        val inner = TestClock(testScheduler)
        val ahead = object : CoreClock {
            override fun now() = inner.now() + 31.days

            override fun monotonic() = inner.monotonic()
        }
        val tokens = TokenCache(ahead)

        tokens.set("t", TestEpoch + 1.hours, issuedAt = TestEpoch)
        assertEquals("t", tokens.current())

        advanceTimeBy(55.minutes)
        assertNull(tokens.current())
    }

    @Test
    fun `clear drops the token`() = runTest {
        val tokens = TokenCache(TestClock(testScheduler))
        tokens.set("t", TestEpoch + 10.minutes)
        tokens.clear()
        assertNull(tokens.current())
    }

    @Test
    fun `sign-in signs the context and the proof of this device and account`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()

        assertEquals("ok", f.session.call { "ok" })

        val request = f.sessions.requests.single()
        val proof = AuthProof.ADAPTER.decode(request.proof)
        assertEquals(DEVICE_ID, request.device_id)
        assertEquals(DEVICE_ID, proof.device_id)
        assertEquals(NONCE, proof.nonce)
        assertEquals(ORIGIN, proof.server_origin)
        assertEquals(ACCOUNT_ID, proof.account_id)
        assertEquals("sig".encodeUtf8(), request.sig)
        val expected = Buffer().writeUtf8("fresence/auth/v1").writeByte(0).write(request.proof).readByteString()
        assertEquals(expected, f.signer.signed.single())
        assertEquals("token-1", f.tokens.current())
    }

    @Test
    fun `calls reuse the token until it goes stale and then sign in again`() = runTest {
        val f = Fixture(this, lifetime = 10.minutes)
        testScheduler.runCurrent()

        f.session.call { }
        f.session.call { }
        assertEquals(1, f.sessions.signIns)

        advanceTimeBy(5.minutes)
        f.session.call { }
        assertEquals(2, f.sessions.signIns)
        assertEquals("token-2", f.tokens.current())
    }

    @Test
    fun `concurrent callers share one sign-in`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()

        List(5) { async { f.session.call { } } }.awaitAll()

        assertEquals(1, f.sessions.signIns)
    }

    @Test
    fun `an unauthenticated call signs in once more and retries`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()
        var attempts = 0

        val result = f.session.call {
            attempts++
            if (attempts == 1) throw unauthenticated()
            "done"
        }

        assertEquals("done", result)
        assertEquals(2, attempts)
        assertEquals(2, f.sessions.signIns)
    }

    @Test
    fun `a second unauthenticated answer is gone`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()
        var attempts = 0

        val error = assertFailsWith<ClientError> {
            f.session.call<Unit> {
                attempts++
                throw unauthenticated()
            }
        }

        assertEquals(ClientError.Gone(GoneReason.DeviceRevoked), error)
        assertEquals(2, attempts)
        assertEquals(2, f.sessions.signIns)
    }

    @Test
    fun `a write answered as unauthenticated is in doubt when the network goes before its repeat`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()

        assertEquals(listOf<ClientError>(ClientError.Offline, ClientError.Offline), f.lostAfterUnauthenticated { f.session.write(it) })
    }

    @Test
    fun `a call that tells an unsent request is in doubt too when the network goes after an unauthenticated answer`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()

        assertEquals(listOf<ClientError>(ClientError.Offline, ClientError.Offline), f.lostAfterUnauthenticated { f.session.callOrNotSent({}, it) })
    }

    @Test
    fun `a call is told of the doubt when a refusal follows an unauthenticated answer and not when it comes first`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()
        val refusal = GrpcException(GrpcStatus.RESOURCE_EXHAUSTED, "refused", null, null)
        var doubts = 0

        assertFailsWith<ClientError.Limit> { f.session.callOrNotSent<Unit>({ doubts++ }) { throw refusal } }
        assertEquals(0, doubts)
        var attempts = 0
        assertFailsWith<ClientError.Limit> {
            f.session.callOrNotSent<Unit>({ doubts++ }) { throw if (++attempts == 1) unauthenticated() else refusal }
        }

        assertEquals(1, doubts)
    }

    @Test
    fun `a call is told of the doubt when a refusal answers a request sent again over a new connection`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()
        FakeHost().use { host ->
            host.grpcStatuses[CHALLENGE] = GrpcStatus.RESOURCE_EXHAUSTED.code
            val http = buildHttp(host.url, "android/0.1.0", f.tokens).newBuilder().protocols(listOf(Protocol.HTTP_1_1)).build()
            val server = GrpcSessionServiceClient(buildGrpc(http, host.url))
            var doubts = 0
            suspend fun refused() = assertFailsWith<ClientError.Limit> {
                f.session.callOrNotSent({ doubts++ }) { server.Challenge().execute(ChallengeRequest()) }
            }

            refused()
            assertEquals(0, doubts)

            host.unanswered += CHALLENGE
            refused()
            assertEquals(3, host.requests[CHALLENGE])
            assertEquals(1, doubts)

            refused()
            assertEquals(1, doubts)
        }
    }

    private suspend fun Fixture.lostAfterUnauthenticated(send: suspend (suspend () -> Unit) -> Unit): List<ClientError> {
        val noSignIn = assertFailsWith<ClientError> {
            send {
                sessions.signInFailure = GrpcException(GrpcStatus.UNAVAILABLE, "unreachable", null, null)
                throw unauthenticated()
            }
        }
        sessions.signInFailure = null
        var attempts = 0
        val unsentRepeat = assertFailsWith<ClientError> {
            send {
                attempts++
                throw if (attempts == 1) unauthenticated() else IOException("unreachable").apply { addSuppressed(RequestNotSent()) }
            }
        }
        return listOf(noSignIn, unsentRepeat)
    }

    @Test
    fun `a refused sign-in is gone`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()
        f.sessions.signInFailure = unauthenticated()

        val error = assertFailsWith<ClientError> { f.session.call { } }

        assertEquals(ClientError.Gone(GoneReason.DeviceRevoked), error)
    }

    @Test
    fun `an unreachable server is offline`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()
        f.sessions.signInFailure = GrpcException(GrpcStatus.UNAVAILABLE, "down", null, null)

        assertEquals(ClientError.Offline, assertFailsWith<ClientError> { f.session.call { } })
    }

    @Test
    fun `other call errors are mapped, a foreign cancellation fails the call and the caller's own passes`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()

        val denied = assertFailsWith<ClientError> {
            f.session.call<Unit> { throw GrpcException(GrpcStatus.PERMISSION_DENIED, "no", null, null) }
        }
        assertEquals(ClientError.NotAllowed("denied"), denied)
        assertFailsWith<ClientError.Failed> { f.session.call<Unit> { throw CancellationException("stop") } }
        val own = launch {
            f.session.call<Unit> {
                cancel("stop")
                throw CancellationException("stop")
            }
        }
        own.join()
        assertTrue(own.isCancelled)
        assertEquals(1, f.sessions.signIns)
    }

    @Test
    fun `an upgrade stops every later call without reaching the server`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()
        val upgrade = ClientError.UpgradeRequired("1.2.0")
        assertFailsWith<ClientError.UpgradeRequired> { f.session.call<Unit> { throw upgrade } }
        var reached = false

        assertEquals(upgrade, assertFailsWith<ClientError> { f.session.call { reached = true } })
        assertEquals(upgrade, assertFailsWith<ClientError> { f.session.callPublic { reached = true } })

        assertEquals(upgrade, f.session.halted.value)
        assertEquals(false, reached)
    }

    @Test
    fun `a revoked device halts authenticated calls but may still read public data`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()
        f.sessions.signInFailure = unauthenticated()
        assertFailsWith<ClientError.Gone> { f.session.call { } }
        var reached = 0

        assertFailsWith<ClientError.Gone> { f.session.call { reached++ } }
        f.session.callPublic { reached++ }

        assertEquals(ClientError.Gone(GoneReason.DeviceRevoked), f.session.halted.value)
        assertEquals(1, reached)
    }

    @Test
    fun `a refused device stays halted until signing in again succeeds`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()
        f.sessions.signInFailure = unauthenticated()
        assertFailsWith<ClientError.Gone> { f.session.call { } }

        f.session.signInAgain()
        assertEquals(ClientError.Gone(GoneReason.DeviceRevoked), f.session.halted.value)

        f.sessions.signInFailure = null
        f.session.signInAgain()

        assertNull(f.session.halted.value)
        f.session.call { }
    }

    @Test
    fun `an upgrade learnt while refused is not lifted`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()
        f.sessions.signInFailure = unauthenticated()
        assertFailsWith<ClientError.Gone> { f.session.call { } }
        val upgrade = ClientError.UpgradeRequired("1.2.0")
        assertFailsWith<ClientError.UpgradeRequired> { f.session.callPublic<Unit> { throw upgrade } }
        f.sessions.signInFailure = null

        f.session.signInAgain()

        assertEquals(upgrade, f.session.halted.value)
    }

    @Test
    fun `a failed sign-in does not poison the next call`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()
        f.sessions.signInFailure = GrpcException(GrpcStatus.UNAVAILABLE, "down", null, null)
        assertFailsWith<ClientError> { f.session.call { } }

        f.sessions.signInFailure = null
        f.session.call { }

        assertEquals("token-2", f.tokens.current())
    }

    @Test
    fun `a sign-in under way when the network changes starts over on the new one`() = runTest {
        val f = Fixture(this)
        f.sessions.network = CompletableDeferred()
        val call = async { f.session.call { "answer" } }
        runCurrent()

        f.sessions.network = CompletableDeferred(Unit)
        f.session.networkChanged()
        runCurrent()

        assertTrue(call.isCompleted, "the call waits for the network that is gone")
        assertEquals("answer", call.await())
        assertEquals(2, f.sessions.challenges)
        assertEquals(1, f.sessions.signIns)
    }

    @Test
    fun `a cancelled caller does not stop the sign-in the others wait for`() = runTest {
        val f = Fixture(this)
        testScheduler.runCurrent()
        val first = launch { f.session.call { } }
        val second = async { f.session.call { "second" } }
        testScheduler.runCurrent()
        first.cancel()

        assertEquals("second", second.await())
        assertEquals(1, f.sessions.signIns)
    }
}
