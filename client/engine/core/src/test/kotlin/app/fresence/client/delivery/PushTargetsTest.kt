package app.fresence.client.delivery

import app.fresence.client.RecordingLogger
import app.fresence.client.SeededRunner
import app.fresence.client.TestClock
import app.fresence.client.aesKey
import app.fresence.client.identity.IdentityState
import app.fresence.client.rpc.KeyStoreSigner
import app.fresence.client.rpc.Session
import app.fresence.client.rpc.TokenCache
import app.fresence.client.runtime.CoreDispatchers
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.Pace
import app.fresence.client.runtime.Reconnect
import app.fresence.client.store.Stores
import app.fresence.client.tempDir
import app.fresence.client.testDispatcher
import app.fresence.model.AccountContent
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import com.squareup.wire.GrpcCall
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.PushProvider
import fresence.delivery.v1.SetPushTargetRequest
import fresence.delivery.v1.SetPushTargetResponse
import fresence.identity.v1.ChallengeRequest
import fresence.identity.v1.ChallengeResponse
import fresence.identity.v1.SessionServiceClient
import fresence.identity.v1.SignInRequest
import fresence.identity.v1.SignInResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.plus
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import org.junit.runner.RunWith
import java.io.IOException
import java.lang.reflect.Proxy
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration
import kotlin.time.Instant

// A pause that no timer ends: only what the code waits for besides time moves it on.
private object NoTimers : Pace {
    override fun now(): Duration = Duration.ZERO

    override suspend fun <T> race(wait: Duration, block: suspend () -> T): T? = block()
}

private class NeverSignedIn : SessionServiceClient {
    override fun Challenge(): GrpcCall<ChallengeRequest, ChallengeResponse> = error("must not authenticate")

    override fun SignIn(): GrpcCall<SignInRequest, SignInResponse> = error("must not authenticate")
}

private class Server {
    var reachable = false
    val registered = mutableListOf<String>()

    val client: DeliveryServiceClient = Proxy.newProxyInstance(
        DeliveryServiceClient::class.java.classLoader,
        arrayOf(DeliveryServiceClient::class.java),
    ) { _, method, _ ->
        check(method.name == "SetPushTarget") { "unexpected ${method.name}" }
        GrpcCall<SetPushTargetRequest, SetPushTargetResponse> { request ->
            if (!reachable) throw IOException("unreachable")
            registered += request.token
            SetPushTargetResponse()
        }
    } as DeliveryServiceClient
}

private fun TestScope.targets(server: Server, reconnect: Reconnect): PushTargets {
    val dispatcher = testDispatcher()
    val env = CoreEnv(
        scope = backgroundScope + dispatcher,
        dispatchers = CoreDispatchers.of(dispatcher),
        clock = TestClock(testScheduler),
        log = RecordingLogger(),
        pace = NoTimers,
    )
    val stores = Stores.open(env, tempDir()) { aesKey() }
    val tokens = TokenCache(env.clock).apply { set("token", Instant.DISTANT_FUTURE) }
    val session = Session(env, NeverSignedIn(), stores.keys, "http://127.0.0.1:1", KeyStoreSigner(stores.keys), tokens)
    val ready = IdentityState.Ready(AccountId("account".encodeUtf8()), DeviceId("device".encodeUtf8()), emptyMap(), AccountContent())
    return PushTargets(env, server.client, session, MutableStateFlow(ready), stores.sync, reconnect)
}

@RunWith(SeededRunner::class)
class PushTargetsTest {
    @Test
    fun aPushTargetIsRegisteredWhenTheNetworkReturns() = runTest {
        val server = Server()
        val reconnect = Reconnect(NoTimers)
        val targets = targets(server, reconnect)
        targets.start()
        targets.set(PushProvider.PUSH_PROVIDER_FCM, "token")
        runCurrent()
        assertEquals(emptyList(), server.registered)

        server.reachable = true
        reconnect.signal()
        runCurrent()

        assertEquals(listOf("token"), server.registered)
    }
}
