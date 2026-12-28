package app.fresence.client.identity

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.scenario
import app.fresence.client.showDeviceCode
import app.fresence.model.DeviceId
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.AnyMessage
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.ClaimKeyPackagesRequest
import fresence.identity.v1.ClaimKeyPackagesResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withTimeout
import okio.ByteString
import org.junit.ClassRule
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private fun welcomeQuota(): GrpcException {
    val info = AnyMessage.pack(ErrorInfo(reason = "welcome_quota", domain = "fresence"))
    val status = GrpcStatus.RESOURCE_EXHAUSTED
    return GrpcException(status, "message", Status(code = status.code, details = listOf(info)).encode(), null)
}

// The DS of a device whose Welcome queue is full: every commit that adds a device of `full` is refused.
internal class FullQueues {
    val full = AtomicReference<(ByteString) -> Boolean>({ false })
    val claimed = MutableStateFlow(emptyList<ByteString>())

    fun rooms(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendCommit(): GrpcCall<SendCommitRequest, SendCommitResponse> {
            val call = real.SendCommit()
            return object : GrpcCall<SendCommitRequest, SendCommitResponse> by call {
                override suspend fun execute(request: SendCommitRequest): SendCommitResponse {
                    if (request.welcomes.any { welcome -> welcome.to?.device_id?.let(full.get()) == true }) throw welcomeQuota()
                    return call.execute(request)
                }
            }
        }
    }

    fun accounts(real: AccountServiceClient): AccountServiceClient = object : AccountServiceClient by real {
        override fun ClaimKeyPackages(): GrpcCall<ClaimKeyPackagesRequest, ClaimKeyPackagesResponse> {
            val call = real.ClaimKeyPackages()
            return object : GrpcCall<ClaimKeyPackagesRequest, ClaimKeyPackagesResponse> by call {
                override suspend fun execute(request: ClaimKeyPackagesRequest): ClaimKeyPackagesResponse {
                    claimed.update { it + request.device_ids }
                    return call.execute(request)
                }
            }
        }
    }
}

private suspend fun TestDevice.me() = checkNotNull(awaitModel { it.me != null }.me)

private suspend fun TestDevice.groupKeys(): Set<DeviceId> =
    identity.crypto.members(accountGroupId(me().account)).map { DeviceId(ByteString.of(*it.key)) }.toSet()

// The DS is one: every device that can commit goes through `ds`, or it adds what the others are refused.
private fun deviceBehind(ds: FullQueues, name: String, claims: FullQueues = ds): TestDevice =
    AccountGroupRefusedAddScenarioTest.harness.device(name, wrapAccountService = claims::accounts, wrapRoomService = ds::rooms)

private suspend fun phoneWithFullQueues(queues: FullQueues): TestDevice {
    val phone = deviceBehind(queues, "phone")
    phone.createAccount("Ann")
    return phone
}

private suspend fun TestDevice.pairedUnadded(phone: TestDevice, queues: FullQueues): DeviceId {
    val code = showDeviceCode()
    phone.addDevice(code)
    val id = me().device
    withTimeout(30.seconds) { queues.claimed.first { id.bytes in it } }
    return id
}

class AccountGroupRefusedAddScenarioTest {
    @Test
    fun aRefusedAddDoesNotClaimAnotherKeyPackageOnEveryPass() = scenario {
        val queues = FullQueues().apply { full.set { true } }
        val phone = phoneWithFullQueues(queues)
        val laptop = harness.device("laptop").pairedUnadded(phone, queues)
        runCatching { phone.identity.connect() }
        val claims = queues.claimed.value.size

        repeat(3) { runCatching { phone.identity.connect() } }
        assertEquals(claims, queues.claimed.value.size, "a held add claims nothing")

        queues.full.set { false }
        pace.advance(2.hours)
        val keys = phone.awaitPasses(pass = {}, probe = { phone.groupKeys() }, done = { laptop in it })
        assertTrue(laptop in keys, "the hold ends and the device is added")
    }

    @Test
    fun aRefusedAddDoesNotFailTheRestOfTheConnectPass() = scenario {
        val queues = FullQueues().apply { full.set { true } }
        val phone = phoneWithFullQueues(queues)
        harness.device("laptop").pairedUnadded(phone, queues)
        pace.advance(2.hours)

        phone.identity.connect()

        assertEquals(setOf(phone.me().device), phone.groupKeys())
    }

    @Test
    fun aDeviceWithAFullWelcomeQueueDoesNotKeepAnotherOutOfTheAccountGroup() = scenario {
        val queues = FullQueues().apply { full.set { true } }
        val phone = phoneWithFullQueues(queues)
        val laptop = deviceBehind(queues, "laptop").pairedUnadded(phone, queues)
        val tabletClaims = FullQueues()
        val tabletDevice = deviceBehind(queues, "tablet", tabletClaims)
        val tablet = tabletDevice.pairedUnadded(phone, queues)

        queues.full.set { it == laptop.bytes }
        pace.advance(2.hours)

        val keys = phone.awaitPasses(pass = { runCatching { phone.identity.connect() } }, probe = { phone.groupKeys() }, done = { tablet in it })
        assertTrue(tablet in keys)

        val tried = tabletDevice.awaitPasses(
            pass = { runCatching { tabletDevice.identity.connect() } },
            probe = { tabletClaims.claimed.value },
            done = { laptop.bytes in it },
        )
        assertTrue(laptop.bytes in tried, "the tablet, now in the group, tries the laptop too")
        runCatching { tabletDevice.identity.connect() }
        phone.identity.connect()
        assertTrue(laptop !in phone.groupKeys())
    }

    companion object {
        val pace = TestPace(rate = 1.0)

        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = pace, quick = true)
    }
}
