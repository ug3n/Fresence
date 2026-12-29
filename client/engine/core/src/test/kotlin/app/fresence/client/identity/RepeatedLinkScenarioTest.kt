package app.fresence.client.identity

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.AccountCodeStep
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.REASON_PROVISION_WITHDRAWN
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.PublishKeyPackagesRequest
import fresence.identity.v1.PublishKeyPackagesResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import org.junit.ClassRule
import org.junit.Test
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.activeDevices(): Int = checkNotNull(identity.chain(account())).activeCount

private suspend fun CoroutineScope.showCodeTo(existing: TestDevice, phone: TestDevice): Deferred<Result<Unit>> {
    var adding: Deferred<Result<Unit>>? = null
    phone.newDeviceCode().collect { code -> adding = async { runCatching { existing.addDevice(code) } } }
    return checkNotNull(adding)
}

private fun refusingFirstKeyPackages(real: AccountServiceClient): AccountServiceClient = object : AccountServiceClient by real {
    private val refused = AtomicBoolean()

    override fun PublishKeyPackages(): GrpcCall<PublishKeyPackagesRequest, PublishKeyPackagesResponse> {
        val call = real.PublishKeyPackages()
        return object : GrpcCall<PublishKeyPackagesRequest, PublishKeyPackagesResponse> by call {
            override suspend fun execute(request: PublishKeyPackagesRequest): PublishKeyPackagesResponse {
                if (refused.compareAndSet(false, true)) throw GrpcException(GrpcStatus.INTERNAL, null)
                return call.execute(request)
            }
        }
    }
}

private suspend fun CoroutineScope.scanCodeOf(existing: TestDevice, phone: TestDevice): Result<Unit> {
    val shown = CompletableDeferred<String>()
    val screen = launch {
        existing.accountCode().collect { step ->
            when (step) {
                is AccountCodeStep.Code -> shown.complete(step.code)
                is AccountCodeStep.Request -> step.confirm()
            }
        }
    }
    return runCatching { phone.joinByCode(shown.await()).collect {} }.also { screen.cancelAndJoin() }
}

private suspend fun CoroutineScope.phoneWhoseLinkFailed(computer: TestDevice): TestDevice {
    val phone = RepeatedLinkScenarioTest.harness.device("phone", wrapAccountService = ::refusingFirstKeyPackages)
    showCodeTo(computer, phone).cancelAndJoin()
    assertNull(phone.model.value.me)
    assertEquals(2, computer.activeDevices())
    return phone
}

class RepeatedLinkScenarioTest {
    @Test
    fun aCodeShownAgainAfterAFailedLinkLeavesOneNewDeviceOnTheAccount() = scenario {
        val computer = harness.device("computer").also { it.createAccount("Ann") }
        val phone = phoneWhoseLinkFailed(computer)

        showCodeTo(computer, phone).await().getOrThrow()

        assertEquals(computer.account(), phone.account())
        assertEquals(2, computer.activeDevices())
    }

    @Test
    fun aPhoneRemovedAfterAFailedLinkIsLinkedByTheNextCode() = scenario {
        val computer = harness.device("computer").also { it.createAccount("Ann") }
        val phone = phoneWhoseLinkFailed(computer)
        val failed = assertNotNull(computer.identity.chain(computer.account())).linkedDevices().last()
        computer.core.revokeDevice(DeviceId(failed.sign_key))

        showCodeTo(computer, phone).await().getOrThrow()

        assertEquals(computer.account(), phone.account())
        assertEquals(2, computer.activeDevices())
    }

    @Test
    fun anotherAccountLinksThePhoneByTheCodeAfterTheOneItCannotTake() = scenario {
        val computer = harness.device("computer").also { it.createAccount("Ann") }
        val other = harness.device("other").also { it.createAccount("Bob") }
        val phone = phoneWhoseLinkFailed(computer)

        val refused = showCodeTo(other, phone).await().exceptionOrNull()
        showCodeTo(other, phone).await().getOrThrow()

        assertEquals(ClientError.InvalidCode(REASON_PROVISION_WITHDRAWN), refused)
        assertEquals(other.account(), phone.account())
        assertEquals(2, other.activeDevices())
    }

    @Test
    fun aPhoneWhoseLinkFailedAndWhoseAccountWasDeletedLinksToAnotherAtOnce() = scenario {
        val computer = harness.device("computer").also { it.createAccount("Ann") }
        val other = harness.device("other").also { it.createAccount("Bob") }
        val phone = phoneWhoseLinkFailed(computer)
        computer.core.deleteAccount()

        showCodeTo(other, phone).await().getOrThrow()

        assertEquals(other.account(), phone.account())
        assertEquals(2, other.activeDevices())
    }

    @Test
    fun aJoinRepeatedAfterItFailedLeavesOneNewDeviceOnTheAccount() = scenario {
        val computer = harness.device("computer").also { it.createAccount("Ann") }
        val phone = harness.device("phone", wrapAccountService = ::refusingFirstKeyPackages)
        assertTrue(scanCodeOf(computer, phone).isFailure)
        assertEquals(2, computer.activeDevices())

        scanCodeOf(computer, phone).getOrThrow()

        assertEquals(computer.account(), phone.account())
        assertEquals(2, computer.activeDevices())
    }

    companion object {
        @ClassRule
        @JvmField
        val harness = NextHarness(quick = true)
    }
}
