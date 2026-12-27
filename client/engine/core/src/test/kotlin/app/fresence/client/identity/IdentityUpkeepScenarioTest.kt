package app.fresence.client.identity

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.client.showDeviceCode
import app.fresence.model.ClientError
import app.fresence.model.GoneReason
import app.fresence.model.SessionState
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import com.squareup.wire.GrpcStreamingCall
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.SubscribeRequest
import fresence.delivery.v1.SubscribeResponse
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.ClaimKeyPackagesRequest
import fresence.identity.v1.ClaimKeyPackagesResponse
import fresence.identity.v1.DeleteStaleKeyPackagesRequest
import fresence.identity.v1.DeleteStaleKeyPackagesResponse
import fresence.identity.v1.GetChainRequest
import fresence.identity.v1.GetChainResponse
import fresence.identity.v1.PublishKeyPackagesRequest
import fresence.identity.v1.PublishKeyPackagesResponse
import fresence.identity.v1.SendProvisionRequest
import fresence.identity.v1.SendProvisionResponse
import fresence.identity.v1.SessionServiceClient
import fresence.identity.v1.SignInRequest
import fresence.identity.v1.SignInResponse
import fresence.local.v1.RemovalReason
import fresence.rooms.v1.CreateGroupRequest
import fresence.rooms.v1.CreateGroupResponse
import fresence.rooms.v1.RoomServiceClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.seconds

// The upkeep of KeyPackages starts with this call, so refusing it fails the upkeep as a whole.
private class Upkeep {
    val down = AtomicBoolean()
    val refused = CompletableDeferred<Unit>()
    val published = CompletableDeferred<Unit>()

    fun wrap(real: AccountServiceClient): AccountServiceClient = object : AccountServiceClient by real {
        override fun DeleteStaleKeyPackages(): GrpcCall<DeleteStaleKeyPackagesRequest, DeleteStaleKeyPackagesResponse> {
            val call = real.DeleteStaleKeyPackages()
            return object : GrpcCall<DeleteStaleKeyPackagesRequest, DeleteStaleKeyPackagesResponse> by call {
                override suspend fun execute(request: DeleteStaleKeyPackagesRequest): DeleteStaleKeyPackagesResponse {
                    if (!down.get()) return call.execute(request)
                    refused.complete(Unit)
                    throw IOException("down")
                }
            }
        }

        override fun PublishKeyPackages(): GrpcCall<PublishKeyPackagesRequest, PublishKeyPackagesResponse> {
            val call = real.PublishKeyPackages()
            return object : GrpcCall<PublishKeyPackagesRequest, PublishKeyPackagesResponse> by call {
                override suspend fun execute(request: PublishKeyPackagesRequest): PublishKeyPackagesResponse =
                    call.execute(request).also { published.complete(Unit) }
            }
        }
    }
}

private fun deafStream(real: DeliveryServiceClient): DeliveryServiceClient = object : DeliveryServiceClient by real {
    override fun Subscribe(): GrpcStreamingCall<SubscribeRequest, SubscribeResponse> = throw IOException("down")
}

private class ChainReads {
    val down = AtomicBoolean()
    val failed = CompletableDeferred<Unit>()

    fun wrap(real: AccountServiceClient): AccountServiceClient = object : AccountServiceClient by real {
        override fun GetChain(): GrpcCall<GetChainRequest, GetChainResponse> {
            val call = real.GetChain()
            return object : GrpcCall<GetChainRequest, GetChainResponse> by call {
                override suspend fun execute(request: GetChainRequest): GetChainResponse {
                    if (!down.get()) return call.execute(request)
                    failed.complete(Unit)
                    throw IOException("down")
                }
            }
        }
    }
}

private class RefusingRooms {
    val on = AtomicBoolean()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun CreateGroup(): GrpcCall<CreateGroupRequest, CreateGroupResponse> {
            val call = real.CreateGroup()
            return object : GrpcCall<CreateGroupRequest, CreateGroupResponse> by call {
                override suspend fun execute(request: CreateGroupRequest): CreateGroupResponse {
                    if (!on.get()) return call.execute(request)
                    throw GrpcException(GrpcStatus.UNAUTHENTICATED, "invalid credentials", null, null)
                }
            }
        }
    }
}

private class RefusingDevice {
    val on = AtomicBoolean()
    val askedAgain = CompletableDeferred<Unit>()
    private val signIns = AtomicInteger()
    private val rooms = RefusingRooms()

    fun rooms(real: RoomServiceClient): RoomServiceClient = rooms.apply { on.set(false) }.wrap(real)

    fun refuseEverything() {
        rooms.on.set(true)
        on.set(true)
    }

    fun acceptAgain() {
        on.set(false)
        rooms.on.set(false)
    }

    fun sessions(real: SessionServiceClient): SessionServiceClient = object : SessionServiceClient by real {
        override fun SignIn(): GrpcCall<SignInRequest, SignInResponse> {
            val call = real.SignIn()
            return object : GrpcCall<SignInRequest, SignInResponse> by call {
                override suspend fun execute(request: SignInRequest): SignInResponse {
                    if (!on.get()) return call.execute(request)
                    if (signIns.incrementAndGet() == 3) askedAgain.complete(Unit)
                    throw GrpcException(GrpcStatus.UNAUTHENTICATED, "invalid credentials", null, null)
                }
            }
        }
    }
}

private suspend fun TestDevice.linkTo(phone: TestDevice) {
    phone.addDevice(showDeviceCode())
    awaitModel { it.me != null }
}

private fun unclaimable(real: AccountServiceClient, down: AtomicBoolean): AccountServiceClient = object : AccountServiceClient by real {
    override fun ClaimKeyPackages(): GrpcCall<ClaimKeyPackagesRequest, ClaimKeyPackagesResponse> {
        val call = real.ClaimKeyPackages()
        return object : GrpcCall<ClaimKeyPackagesRequest, ClaimKeyPackagesResponse> by call {
            override suspend fun execute(request: ClaimKeyPackagesRequest): ClaimKeyPackagesResponse =
                if (down.get()) throw IOException("down") else call.execute(request)
        }
    }
}

private fun neverReady(real: AccountServiceClient): AccountServiceClient {
    val sent = AtomicInteger()
    return object : AccountServiceClient by real {
        override fun SendProvision(): GrpcCall<SendProvisionRequest, SendProvisionResponse> {
            val call = real.SendProvision()
            return object : GrpcCall<SendProvisionRequest, SendProvisionResponse> by call {
                override suspend fun execute(request: SendProvisionRequest): SendProvisionResponse {
                    val isJoin = sent.incrementAndGet() == 1
                    return if (isJoin) call.execute(request) else SendProvisionResponse()
                }
            }
        }
    }
}

private suspend fun TestDevice.signedOut() = awaitModel { it.session is SessionState.Gone }.session

private suspend fun TestDevice.me() = checkNotNull(awaitModel { it.me != null }.me)

class IdentityUpkeepScenarioTest {
    @Test
    fun aComputerRefusedBeforeItReadItsClosedChainSaysItWasSignedOut() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val laptop = harness.device("laptop", wrapStream = ::deafStream).also { it.linkTo(phone) }
        phone.deleteAccount()

        assertFailsWith<ClientError.Gone> { laptop.createRoom("Home") }

        assertEquals(SessionState.Gone(GoneReason.AccountClosed), laptop.signedOut())
    }

    @Test
    fun aRefusedComputerThatIsOfflineSaysItWasSignedOutOnceItReadsItsChain() = scenario {
        val chain = ChainReads()
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val laptop = harness.device("laptop", wrapStream = ::deafStream, wrapAccountService = chain::wrap).also { it.linkTo(phone) }
        phone.deleteAccount()
        chain.down.set(true)
        assertFailsWith<ClientError.Gone> { laptop.createRoom("Home") }
        withTimeout(30.seconds) { chain.failed.await() }

        chain.down.set(false)

        assertEquals(SessionState.Gone(GoneReason.AccountClosed), laptop.signedOut())
    }

    @Test
    fun aRefusalTheChainDoesNotProveKeepsTheAccountAndIsLogged() = scenario {
        val rooms = RefusingRooms()
        val computer = harness.device("computer", wrapRoomService = rooms::wrap).also { it.createAccount("Ann") }
        val account = computer.me().account
        rooms.on.set(true)

        assertFailsWith<ClientError.Gone> { computer.createRoom("Home") }

        computer.log.awaitCount(1, "warn:identity_refused_chain_open")
        assertEquals(RemovalReason.REMOVAL_REASON_UNSPECIFIED, computer.model.value.config.removed)
        assertEquals(account, computer.me().account)
    }

    @Test
    fun aRefusedComputerWorksAgainWithoutARestartOnceTheServerAcceptsIt() = scenario {
        val server = RefusingDevice()
        val computer = harness.device("computer", wrapRoomService = server::rooms, wrapSessionService = server::sessions)
            .also { it.createAccount("Ann") }
        val account = computer.me().account
        server.refuseEverything()
        assertFailsWith<ClientError.Gone> { computer.createRoom("Home") }
        computer.awaitModel { it.session == SessionState.Refused }
        withTimeout(30.seconds) { server.askedAgain.await() }

        server.acceptAgain()

        computer.awaitModel { it.session == SessionState.Online }
        computer.createRoom("Home")
        assertEquals(account, computer.me().account)
        assertEquals(RemovalReason.REMOVAL_REASON_UNSPECIFIED, computer.model.value.config.removed)
    }

    @Test
    fun aCreationTheServerRefusedGoesThroughOnTheNextTryWithoutARestart() = scenario {
        val server = RefusingDevice()
        val computer = harness.device("computer", wrapRoomService = server::rooms, wrapSessionService = server::sessions)
        server.refuseEverything()
        assertFailsWith<ClientError.Gone> { computer.createAccount("Ann") }

        server.acceptAgain()
        computer.createAccount("Ann")

        computer.awaitModel { it.me != null && it.session == SessionState.Online }
        Unit
    }

    @Test
    fun aDeviceRefusedWhileCreatingAnAccountCanStillBePairedWithoutARestart() = scenario {
        val server = RefusingDevice()
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val laptop = harness.device("laptop", wrapRoomService = server::rooms, wrapSessionService = server::sessions)
        server.refuseEverything()
        assertFailsWith<ClientError.Gone> { laptop.createAccount("Bob") }

        server.acceptAgain()
        laptop.linkTo(phone)

        assertEquals(phone.me().account, laptop.me().account)
    }

    @Test
    fun aRevocationIsStillNoticedAfterTheUpkeepOfAnEarlierChainChangeFailed() = scenario {
        val upkeep = Upkeep()
        val phone = harness.device("phone", wrapAccountService = upkeep::wrap).also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        val me = phone.me()
        upkeep.down.set(true)
        laptop.joinAccountOf(phone)
        withTimeout(30.seconds) { upkeep.refused.await() }

        laptop.revokeDevice(me.device)
        phone.identity.chain(me.account)

        val gone = withTimeout(30.seconds) { phone.identity.state.first { it is IdentityState.Gone } }
        assertEquals(IdentityState.Gone(GoneReason.DeviceRevoked), gone)
    }

    @Test
    fun aDeviceRevokedWhileItWasOffStartsUpWithoutReportingAnError() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        phone.createRoom("Home")
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        val me = phone.me()
        phone.stop()
        laptop.revokeDevice(me.device)

        val restarted = harness.device("phone again", home = phone.home)
        restarted.awaitModel(30.seconds) { it.session == SessionState.Gone(GoneReason.DeviceRevoked) }
        restarted.log.awaitCount(1, "warn:identity_server_refused")
        restarted.stop()

        assertEquals(emptyList(), restarted.log.events.filter { it.startsWith("error:") })
    }

    @Test
    fun keyPackagesLeftByAStartWithoutTheServerArePublishedOnceItAnswers() = scenario {
        val first = harness.device("Bob").also { it.createAccount("Bob") }
        first.stop()
        val upkeep = Upkeep().apply { down.set(true) }
        harness.device("Bob again", home = first.home, wrapAccountService = upkeep::wrap)
        withTimeout(30.seconds) { upkeep.refused.await() }

        upkeep.down.set(false)

        withTimeout(30.seconds) { upkeep.published.await() }
    }

    @Test
    fun aLinkedDeviceGetsItsRoomsWhenTheFirstAddDidNotAnswer() = scenario {
        val down = AtomicBoolean(true)
        val phone = harness.device("phone", wrapStream = ::deafStream, wrapAccountService = { unclaimable(it, down) })
        phone.createAccount("Ann")
        val home = phone.createRoom("Home")
        val computer = harness.device("computer")
        phone.addDevice(computer.showDeviceCode())

        down.set(false)

        computer.awaitModel(30.seconds) { model -> model.rooms.any { it.id == home && !it.joining } }
    }

    @Test
    fun aLinkedDeviceWhoseReadyNeverArrivesStillGetsItsRooms() = scenario {
        val phone = harness.device("phone", wrapStream = ::deafStream).also { it.createAccount("Ann") }
        val home = phone.createRoom("Home")
        val computer = harness.device("computer", wrapAccountService = ::neverReady)
        val code = computer.showDeviceCode()
        val adding = launch { phone.addDevice(code) }

        computer.awaitModel(30.seconds) { model -> model.rooms.any { it.id == home && !it.joining } }
        adding.cancel()
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
