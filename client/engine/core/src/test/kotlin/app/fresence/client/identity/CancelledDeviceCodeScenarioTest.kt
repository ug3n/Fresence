package app.fresence.client.identity

import app.fresence.client.NextHarness
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.ClientError
import com.squareup.wire.GrpcCall
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.PublishKeyPackagesRequest
import fresence.identity.v1.PublishKeyPackagesResponse
import fresence.identity.v1.SendProvisionRequest
import fresence.identity.v1.SendProvisionResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

private fun holdingProvision(real: AccountServiceClient, reached: CompletableDeferred<Unit>, release: CompletableDeferred<Unit>) =
    object : AccountServiceClient by real {
        override fun SendProvision(): GrpcCall<SendProvisionRequest, SendProvisionResponse> {
            val call = real.SendProvision()
            return object : GrpcCall<SendProvisionRequest, SendProvisionResponse> by call {
                override suspend fun execute(request: SendProvisionRequest): SendProvisionResponse {
                    reached.complete(Unit)
                    release.await()
                    return call.execute(request)
                }
            }
        }
    }

private fun holdingPublish(real: AccountServiceClient, reached: CompletableDeferred<Unit>, release: CompletableDeferred<Unit>) =
    object : AccountServiceClient by real {
        override fun PublishKeyPackages(): GrpcCall<PublishKeyPackagesRequest, PublishKeyPackagesResponse> {
            val call = real.PublishKeyPackages()
            return object : GrpcCall<PublishKeyPackagesRequest, PublishKeyPackagesResponse> by call {
                override suspend fun execute(request: PublishKeyPackagesRequest): PublishKeyPackagesResponse {
                    reached.complete(Unit)
                    release.await()
                    return call.execute(request)
                }
            }
        }
    }

class CancelledDeviceCodeScenarioTest {
    @Test
    fun aCancelledCodeNeverMovesTheDeviceToAnotherAccount() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val computer = harness.device("computer")
        val shown = CompletableDeferred<String>()
        val screen = launch { computer.newDeviceCode().collect(shown::complete) }
        val code = shown.await()
        screen.cancelAndJoin()
        computer.createAccount("Nika")
        val own = computer.awaitModel { it.me != null }.me?.account

        assertFailsWith<ClientError.InvalidCode> { phone.addDevice(code) }

        assertEquals(own, computer.awaitModel { it.me != null }.me?.account)
    }

    @Test
    fun backingOutAfterTheOtherDeviceConfirmedEndsInItsAccount() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val joining = CompletableDeferred<Unit>()
        val send = CompletableDeferred<Unit>()
        val computer = harness.device("computer", wrapAccountService = { holdingProvision(it, joining, send) })
        val shown = CompletableDeferred<String>()
        val screen = launch { computer.newDeviceCode().collect(shown::complete) }
        val adding = async { phone.addDevice(shown.await()) }
        joining.await()

        screen.cancelAndJoin()
        val own = async { runCatching { computer.createAccount("Nika") } }
        send.complete(Unit)
        adding.await()

        assertEquals("account_exists", (own.await().exceptionOrNull() as? ClientError.Failed)?.reason)
        val joined = computer.awaitModel { it.me != null }.me?.account
        assertEquals(phone.awaitModel { it.me != null }.me?.account, joined)
    }

    @Test
    fun openingTheCodeAgainWhileTheDeviceJoinsShowsNoNewCode() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val publishing = CompletableDeferred<Unit>()
        val publish = CompletableDeferred<Unit>()
        val computer = harness.device("computer", wrapAccountService = { holdingPublish(it, publishing, publish) })
        val shown = CompletableDeferred<String>()
        val screen = launch { computer.newDeviceCode().collect(shown::complete) }
        val adding = async { phone.addDevice(shown.await()) }
        publishing.await()

        screen.cancelAndJoin()
        val again = async { runCatching { computer.newDeviceCode().first() } }
        withTimeoutOrNull(2.seconds) { again.join() }
        publish.complete(Unit)
        adding.await()

        assertEquals("account_exists", (again.await().exceptionOrNull() as? ClientError.Failed)?.reason)
    }

    companion object {
        @ClassRule
        @JvmField
        val harness = NextHarness()
    }
}
