package app.fresence.client.identity

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.WallJumpClock
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.scenario
import app.fresence.client.showDeviceCode
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.SessionState
import com.squareup.wire.GrpcCall
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.AppendLinkRequest
import fresence.identity.v1.AppendLinkResponse
import fresence.identity.v1.ClaimKeyPackagesRequest
import fresence.identity.v1.ClaimKeyPackagesResponse
import fresence.identity.v1.DeleteStaleKeyPackagesRequest
import fresence.identity.v1.DeleteStaleKeyPackagesResponse
import fresence.identity.v1.GetChainRequest
import fresence.identity.v1.GetChainResponse
import fresence.identity.v1.PublishKeyPackagesRequest
import fresence.identity.v1.PublishKeyPackagesResponse
import fresence.identity.v1.ReceiveProvisionRequest
import fresence.identity.v1.ReceiveProvisionResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.deviceId(): DeviceId = checkNotNull(awaitModel { it.me != null }.me).device

private suspend fun TestDevice.accountGroupKeys(): Set<DeviceId> =
    identity.crypto.members(accountGroupId(account())).map { DeviceId(it.key.toByteString()) }.toSet()

private suspend fun TestDevice.joinAccountOfDespite(existing: TestDevice) {
    val code = showDeviceCode()
    runCatching { existing.addDevice(code) }
    awaitModel { it.me != null }
}

private suspend fun TestDevice.activeInChain(): Int = checkNotNull(identity.chain(account())).activeCount

private suspend fun TestDevice.awaitGroupKeys(count: Int, pass: suspend TestDevice.() -> Unit = { identity.connect() }): Set<DeviceId> =
    awaitPasses(pass = { pass() }, probe = { accountGroupKeys() }, done = { it.size == count })

private fun <Q : Any, R : Any> GrpcCall<Q, R>.then(run: suspend (Q, suspend (Q) -> R) -> R): GrpcCall<Q, R> {
    val real = this
    return object : GrpcCall<Q, R> by real {
        override suspend fun execute(request: Q): R = run(request) { real.execute(it) }
    }
}

class IdentityMlsScenarioTest {
    @Test
    fun aNewDeviceShowingItsCodeJoinsTheChainTheAccountGroupAndGetsTheAccountData() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")

        laptop.joinAccountOf(phone)

        val account = phone.account()
        assertEquals(account, laptop.account())
        assertEquals(2, phone.activeInChain())
        val both = setOf(phone.deviceId(), laptop.deviceId())
        assertEquals(both, phone.awaitGroupKeys(2))
        assertEquals(both, laptop.awaitGroupKeys(2))
        val name = laptop.awaitModel { it.me?.content?.main_card?.name == "Ann" }.me?.content?.main_card?.name
        assertEquals("Ann", name)
    }

    @Test
    fun aNewlyLinkedDeviceJoinsEveryRoomOfTheAccount() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val home = phone.createRoom("Home")
        val work = phone.createRoom("Work")
        val laptop = harness.device("laptop")

        laptop.joinAccountOf(phone)

        val wanted = setOf(home, work)
        val seen = laptop.awaitModel("both rooms on the new device") { m -> m.rooms.filter { !it.joining }.map { it.id }.toSet() == wanted }
        assertEquals(wanted, seen.rooms.filter { !it.joining }.map { it.id }.toSet())
        assertEquals(setOf(phone.deviceId(), laptop.deviceId()), phone.accountGroupKeys())
    }

    @Test
    fun aSwappedProvisioningMessageAppendsNoLink() = scenario {
        val swapping = AtomicBoolean(true)
        val swapped = CompletableDeferred<Unit>()
        val phone = harness.device("phone", wrapAccountService = { real ->
            object : AccountServiceClient by real {
                override fun ReceiveProvision(): GrpcCall<ReceiveProvisionRequest, ReceiveProvisionResponse> = real.ReceiveProvision().then { request, call ->
                    val response = call(request)
                    if (!swapping.get()) {
                        response
                    } else {
                        swapped.complete(Unit)
                        response.copy(
                            messages = response.messages.map {
                                it.copy(
                                    message = it.message.toByteArray().also { b ->
                                        b[b.size - 1] =
                                            (b[b.size - 1] + 1).toByte()
                                    }.toByteString(),
                                )
                            },
                        )
                    }
                }
            }
        }).also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")

        val joining = async { phone.addDevice(laptop.showDeviceCode()) }
        swapped.await()
        joining.cancel()

        assertEquals(1, phone.activeInChain())
    }

    @Test
    fun aDeviceAddedWhileAnotherDeviceAppendsALinkIsStillAdded() = scenario {
        val racing = AtomicBoolean(false)
        val mute = AtomicBoolean(false)
        val rival = CompletableDeferred<TestDevice>()
        val tablet = harness.device("tablet")
        val phone = harness.device("phone", wrapAccountService = { real ->
            object : AccountServiceClient by real {
                override fun AppendLink(): GrpcCall<AppendLinkRequest, AppendLinkResponse> = real.AppendLink().then { request, call ->
                    if (racing.compareAndSet(true, false)) {
                        mute.set(true)
                        try {
                            rival.await().identity.revoke(tablet.deviceId())
                            call(request)
                        } finally {
                            mute.set(false)
                        }
                    } else {
                        call(request)
                    }
                }

                override fun GetChain(): GrpcCall<GetChainRequest, GetChainResponse> = real.GetChain().then { request, call ->
                    if (mute.get()) throw IOException("muted") else call(request)
                }
            }
        }).also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        tablet.joinAccountOf(phone)
        rival.complete(laptop)
        val watch = harness.device("watch")
        racing.set(true)

        watch.joinAccountOf(phone)

        assertEquals(3, phone.activeInChain())
    }

    @Test
    fun aPairingInterruptedAfterTheAddDeviceLinkAddsTheDeviceOnTheNextConnect() = scenario {
        val failNext = AtomicBoolean(false)
        val phone = harness.device("phone", wrapAccountService = { real ->
            object : AccountServiceClient by real {
                override fun AppendLink(): GrpcCall<AppendLinkRequest, AppendLinkResponse> = real.AppendLink().then { request, call ->
                    val response = call(request)
                    if (failNext.compareAndSet(true, false)) throw IOException("interrupted after the link")
                    response
                }
            }
        }).also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        failNext.set(true)

        laptop.joinAccountOfDespite(phone)

        assertEquals(setOf(phone.deviceId()), phone.accountGroupKeys())
        assertEquals(2, phone.activeInChain())
        phone.identity.connect()
        assertEquals(setOf(phone.deviceId(), laptop.deviceId()), phone.accountGroupKeys())
    }

    @Test
    fun anExhaustedKeyPackageStockAddsNothingAndTheNextConnectRetries() = scenario {
        val exhausted = AtomicBoolean(true)
        val phone = harness.device("phone", wrapAccountService = { real ->
            object : AccountServiceClient by real {
                override fun ClaimKeyPackages(): GrpcCall<ClaimKeyPackagesRequest, ClaimKeyPackagesResponse> = real.ClaimKeyPackages().then { request, call ->
                    if (exhausted.get()) ClaimKeyPackagesResponse() else call(request)
                }
            }
        }).also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")

        laptop.joinAccountOf(phone)
        phone.identity.connect()
        assertEquals(setOf(phone.deviceId()), phone.accountGroupKeys())

        exhausted.set(false)
        assertEquals(setOf(phone.deviceId(), laptop.deviceId()), phone.awaitGroupKeys(2))
    }

    @Test
    fun aDeviceWithNoOneUseKeyPackagesLeftIsStillAddedAndJoinsTheRooms() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val home = phone.createRoom("Home")
        val laptop = harness.device("laptop", wrapAccountService = { real ->
            object : AccountServiceClient by real {
                override fun PublishKeyPackages(): GrpcCall<PublishKeyPackagesRequest, PublishKeyPackagesResponse> =
                    real.PublishKeyPackages().then { request, call -> call(request.copy(key_packages = emptyList())) }
            }
        })

        laptop.joinAccountOf(phone)

        assertEquals(setOf(phone.deviceId(), laptop.deviceId()), phone.awaitGroupKeys(2))
        val seen = laptop.awaitModel("the room on the new device") { m -> m.rooms.any { it.id == home && !it.joining } }
        assertEquals(setOf(home), seen.rooms.filter { !it.joining }.map { it.id }.toSet())
    }

    @Test
    fun aRefreshThatTendsAnAccountGroupMissingADeviceAddsItWithoutDeadlockingOnTheRoomsQueue() = scenario {
        val failNext = AtomicBoolean(false)
        val phone = harness.device("phone", wrapAccountService = { real ->
            object : AccountServiceClient by real {
                override fun AppendLink(): GrpcCall<AppendLinkRequest, AppendLinkResponse> = real.AppendLink().then { request, call ->
                    val response = call(request)
                    if (failNext.compareAndSet(true, false)) throw IOException("interrupted after the link")
                    response
                }
            }
        }).also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        failNext.set(true)
        laptop.joinAccountOfDespite(phone)
        assertEquals(setOf(phone.deviceId()), phone.accountGroupKeys())

        withTimeout(20.seconds) { phone.rooms.refresh() }

        assertEquals(setOf(phone.deviceId(), laptop.deviceId()), phone.accountGroupKeys())
    }

    @Test
    fun aDeviceOnAClockThirtyOneDaysAheadStaysSignedInAndReplacesItsStaleKeyPackages() = scenario {
        val clock = WallJumpClock()
        val deleted = AtomicInteger()
        val published = AtomicInteger()
        val phone = harness.device("phone", clock = clock, wrapAccountService = { real ->
            object : AccountServiceClient by real {
                override fun DeleteStaleKeyPackages(): GrpcCall<DeleteStaleKeyPackagesRequest, DeleteStaleKeyPackagesResponse> =
                    real.DeleteStaleKeyPackages().then { request, call -> call(request).also { deleted.addAndGet(it.deleted.toInt()) } }

                override fun PublishKeyPackages(): GrpcCall<PublishKeyPackagesRequest, PublishKeyPackagesResponse> =
                    real.PublishKeyPackages().then { request, call -> call(request).also { published.addAndGet(request.key_packages.size) } }
            }
        }).also { it.createAccount("Ann") }
        phone.account()
        val before = published.get()

        clock.by = 31.days
        phone.identity.connect()

        assertEquals(SessionState.Online, phone.awaitModel { it.me != null }.session)
        assertTrue(deleted.get() > 0, "the stale KeyPackages were deleted")
        assertTrue(published.get() >= before + deleted.get(), "at least as many were published in their place")
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
