package app.fresence.client.identity

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.AccountCodeStep
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.LinkCodeSide
import app.fresence.model.REASON_PROVISION_USED
import app.fresence.model.REASON_PROVISION_WITHDRAWN
import app.fresence.model.RoomId
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.AppendLinkRequest
import fresence.identity.v1.AppendLinkResponse
import fresence.identity.v1.ClaimKeyPackagesRequest
import fresence.identity.v1.ClaimKeyPackagesResponse
import fresence.identity.v1.GetChainRequest
import fresence.identity.v1.GetChainResponse
import fresence.identity.v1.PublishKeyPackagesRequest
import fresence.identity.v1.PublishKeyPackagesResponse
import fresence.identity.v1.ReceiveProvisionRequest
import fresence.identity.v1.ReceiveProvisionResponse
import fresence.identity.v1.SendProvisionRequest
import fresence.identity.v1.SendProvisionResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.withTimeout
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val CUT_CALLS = 3

private class AccountScreen(scope: CoroutineScope, account: TestDevice) {
    private val shown = CompletableDeferred<String>()
    private val asked = CompletableDeferred<AccountCodeStep.Request>()
    val result = scope.async {
        runCatching {
            account.accountCode().collect { step ->
                when (step) {
                    is AccountCodeStep.Code -> shown.complete(step.code)
                    is AccountCodeStep.Request -> asked.complete(step)
                }
            }
        }.onFailure {
            shown.completeExceptionally(it)
            asked.completeExceptionally(it)
        }
    }

    suspend fun code(): String = shown.await()

    suspend fun request(): AccountCodeStep.Request = asked.await()
}

private class Scan(scope: CoroutineScope, device: TestDevice, code: String) {
    private val shown = CompletableDeferred<String>()
    val result = scope.async {
        runCatching { device.joinByCode(code).collect { shown.complete(it) } }.onFailure { shown.completeExceptionally(it) }
    }

    suspend fun check(): String = shown.await()

    suspend fun refusal(): String? = (result.await().exceptionOrNull() as? ClientError.InvalidCode)?.reason
}

private fun <Q : Any, R : Any> GrpcCall<Q, R>.then(run: suspend (Q, suspend (Q) -> R) -> R): GrpcCall<Q, R> {
    val real = this
    return object : GrpcCall<Q, R> by real {
        override suspend fun execute(request: Q): R = run(request) { real.execute(it) }
    }
}

// Starts at the first AppendLink, so it is after the confirm: that one never leaves, the next loses its answer, and every
// other call of each device fails CUT_CALLS times.
private class Cut {
    private val appends = AtomicInteger()
    val dropped: MutableSet<String> = ConcurrentHashMap.newKeySet()

    fun accounts(device: String): (AccountServiceClient) -> AccountServiceClient = { real ->
        val failed = ConcurrentHashMap<String, AtomicInteger>()
        fun <Q : Any, R : Any> GrpcCall<Q, R>.cut(name: String): GrpcCall<Q, R> = then { request, call ->
            if (appends.get() > 0 && failed.computeIfAbsent(name) { AtomicInteger() }.getAndIncrement() < CUT_CALLS) {
                dropped += "$device $name"
                throw IOException("cut")
            }
            call(request)
        }
        object : AccountServiceClient by real {
            override fun AppendLink(): GrpcCall<AppendLinkRequest, AppendLinkResponse> = real.AppendLink().then { request, call ->
                when (appends.incrementAndGet()) {
                    1 -> throw IOException("never left")
                    2 -> {
                        call(request)
                        throw IOException("answer lost")
                    }
                    else -> call(request)
                }
            }

            override fun GetChain(): GrpcCall<GetChainRequest, GetChainResponse> = real.GetChain().cut("GetChain")

            override fun ReceiveProvision(): GrpcCall<ReceiveProvisionRequest, ReceiveProvisionResponse> = real.ReceiveProvision().cut("ReceiveProvision")

            override fun SendProvision(): GrpcCall<SendProvisionRequest, SendProvisionResponse> = real.SendProvision().cut("SendProvision")

            override fun PublishKeyPackages(): GrpcCall<PublishKeyPackagesRequest, PublishKeyPackagesResponse> =
                real.PublishKeyPackages().cut("PublishKeyPackages")

            override fun ClaimKeyPackages(): GrpcCall<ClaimKeyPackagesRequest, ClaimKeyPackagesResponse> = real.ClaimKeyPackages().cut("ClaimKeyPackages")
        }
    }
}

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.activeDevices(): Int = checkNotNull(identity.chain(account())).activeCount

private suspend fun TestDevice.awaitRoom(room: RoomId) = awaitModel("the room") { m -> m.rooms.any { it.id == room && !it.joining } }

private suspend fun TestDevice.leaves(room: RoomId): Int = identity.crypto.members(room.bytes.toByteArray()).size

class AccountCodeScenarioTest {
    @Test
    fun aPhoneThatScansTheCodeSeesTheRoomAndTheFriendSeesOneMember() = scenario {
        val computer = harness.device("computer").also { it.createAccount("Ann") }
        val friend = harness.device("friend").also { it.createAccount("Bob") }
        val home = computer.createRoom("Home")
        friend.joinAndWait(computer.invite(home, 1, 1.days))
        val phone = harness.device("phone")

        val screen = AccountScreen(this, computer)
        val scan = Scan(this, phone, screen.code())
        screen.request().confirm()
        scan.result.await().getOrThrow()
        screen.result.await().getOrThrow()

        assertEquals(computer.account(), phone.account())
        phone.awaitRoom(home)
        friend.awaitPasses(pass = { friend.rooms.refresh() }, probe = { friend.leaves(home) }, done = { it == 3 })
        assertEquals(3, friend.leaves(home))
        val members = friend.model.value.rooms.single { it.id == home }.members.filterNot { it.gone }.map { it.account }
        assertEquals(2, members.size)
        assertEquals(setOf(computer.account(), friend.account()), members.toSet())
    }

    @Test
    fun bothSidesShowTheSameCheckAndNothingIsAppendedBeforeTheConfirm() = scenario {
        val computer = harness.device("computer").also { it.createAccount("Ann") }
        val phone = harness.device("phone")

        val screen = AccountScreen(this, computer)
        val scan = Scan(this, phone, screen.code())
        val request = screen.request()

        assertEquals(request.check, scan.check())
        assertEquals(1, computer.activeDevices())
        assertNull(phone.model.value.me)
        request.confirm()
        scan.result.await().getOrThrow()
        screen.result.await().getOrThrow()
        assertEquals(2, computer.activeDevices())
    }

    @Test
    fun aRefusedPhoneIsToldAndCanMakeItsOwnAccount() = scenario {
        val computer = harness.device("computer").also { it.createAccount("Ann") }
        val phone = harness.device("phone")
        val screen = AccountScreen(this, computer)
        val scan = Scan(this, phone, screen.code())
        screen.request()

        screen.result.cancelAndJoin()

        assertEquals(REASON_PROVISION_WITHDRAWN, scan.refusal())
        assertEquals(1, computer.activeDevices())
        phone.createAccount("Nika")
        assertNotEquals(computer.account(), phone.account())
    }

    @Test
    fun aSecondPhoneIsToldTheCodeIsUsedAndTheFirstStillJoins() = scenario {
        val computer = harness.device("computer").also { it.createAccount("Ann") }
        val phone = harness.device("phone")
        val tablet = harness.device("tablet")
        val screen = AccountScreen(this, computer)
        val scan = Scan(this, phone, screen.code())
        val request = screen.request()

        assertEquals(REASON_PROVISION_USED, Scan(this, tablet, screen.code()).refusal())

        request.confirm()
        scan.result.await().getOrThrow()
        screen.result.await().getOrThrow()
        assertEquals(computer.account(), phone.account())
        assertEquals(2, computer.activeDevices())
    }

    @Test
    fun aCodeWithdrawnBeforeTheScanSaysSo() = scenario {
        val posted = CompletableDeferred<Unit>()
        val computer = harness.device("computer", wrapAccountService = { real ->
            object : AccountServiceClient by real {
                override fun SendProvision(): GrpcCall<SendProvisionRequest, SendProvisionResponse> = real.SendProvision().then { request, call ->
                    call(request).also { posted.complete(Unit) }
                }
            }
        }).also { it.createAccount("Ann") }
        val phone = harness.device("phone")
        val screen = AccountScreen(this, computer)
        val code = screen.code()

        screen.result.cancelAndJoin()
        posted.await()

        assertEquals(REASON_PROVISION_WITHDRAWN, Scan(this, phone, code).refusal())
        val spent = runCatching { phone.identity.refuseSpentCode(parseProvisionCode(code)) }.exceptionOrNull()
        assertEquals(ClientError.InvalidCode(REASON_PROVISION_WITHDRAWN), spent)
        phone.createAccount("Nika")
        assertNotEquals(computer.account(), phone.account())
    }

    @Test
    fun aNetworkCutRightAfterTheConfirmDoesNotStopTheLinking() = scenario {
        val cut = Cut()
        val computer = harness.device("computer", wrapAccountService = cut.accounts("computer")).also { it.createAccount("Ann") }
        val home = computer.createRoom("Home")
        val phone = harness.device("phone", wrapAccountService = cut.accounts("phone"))

        val screen = AccountScreen(this, computer)
        val scan = Scan(this, phone, screen.code())
        screen.request().confirm()
        scan.result.await().getOrThrow()
        screen.result.await().getOrThrow()

        assertTrue("computer ClaimKeyPackages" in cut.dropped && "phone SendProvision" in cut.dropped, "dropped: ${cut.dropped}")
        assertEquals(computer.account(), phone.account())
        assertEquals(2, computer.activeDevices())
        val leaves = computer.awaitPasses(pass = { computer.rooms.refresh() }, probe = { computer.leaves(home) }, done = { it == 2 })
        assertEquals(2, leaves)
        phone.awaitRoom(home)
    }

    @Test
    fun aLinkThatCannotBeAppendedTellsThePhoneAtOnce() = scenario {
        val computer = harness.device("computer", wrapAccountService = { real ->
            object : AccountServiceClient by real {
                override fun AppendLink(): GrpcCall<AppendLinkRequest, AppendLinkResponse> =
                    real.AppendLink().then { _, _ -> throw GrpcException(GrpcStatus.PERMISSION_DENIED, null) }
            }
        }).also { it.createAccount("Ann") }
        val phone = harness.device("phone")
        val screen = AccountScreen(this, computer)
        val scan = Scan(this, phone, screen.code())

        screen.request().confirm()

        assertTrue(screen.result.await().isFailure)
        assertEquals(REASON_PROVISION_WITHDRAWN, scan.refusal())
    }

    @Test
    fun aNewDevicesCodeOfAnotherServerIsStillANewDevicesAndAnAccountsIsRefused() = scenario {
        val phone = harness.device("phone")

        assertEquals(LinkCodeSide.NewDevice, phone.linkCodeSide(codeOfElsewhere(Side.NEW)))
        val refused = runCatching { phone.linkCodeSide(codeOfElsewhere(Side.LIVE)) }.exceptionOrNull()
        assertEquals("other_server", (refused as? ClientError.InvalidCode)?.reason)
    }

    @Test
    fun aCodeShownRightAfterALongSleepIsAliveForWhoeverScansIt() = scenario {
        val computer = harness.device("computer").also { it.createAccount("Ann") }
        val phone = harness.device("phone")
        val clock = computer.core.serverClock
        val asleep = PROVISION_WINDOW * 2
        clock.learn(clock.now() - asleep)

        val screen = AccountScreen(this, computer)
        val scan = Scan(this, phone, screen.code())
        scan.check()
        screen.request().confirm()
        scan.result.await().getOrThrow()
        screen.result.await().getOrThrow()

        assertEquals(computer.account(), phone.account())
    }

    @Test
    fun aCodeIsShownByTheTimeKnownSoFarWhenTheRelayIsUnreachable() = scenario {
        showsACodeByTheTimeKnownSoFar(harness) { throw IOException("unreachable") }
    }

    @Test
    fun aCodeIsShownWithinSecondsWhenTheRelayNeverAnswers() = scenario {
        showsACodeByTheTimeKnownSoFar(harness) { awaitCancellation() }
    }

    private suspend fun showsACodeByTheTimeKnownSoFar(harness: NextHarness, relay: suspend () -> Nothing) {
        val computer = harness.device("computer", wrapAccountService = { real ->
            object : AccountServiceClient by real {
                override fun ReceiveProvision(): GrpcCall<ReceiveProvisionRequest, ReceiveProvisionResponse> = real.ReceiveProvision().then { _, _ -> relay() }
            }
        }).also { it.createAccount("Ann") }
        val clock = computer.core.serverClock
        clock.learn(clock.now())
        val before = clock.now()

        val expires = withTimeout(10.seconds) { computer.identity.showAccountCode().code.expires }

        assertTrue(expires in before + PROVISION_WINDOW..clock.now() + PROVISION_WINDOW, "expires $expires, shown at $before")
    }

    @Test
    fun aPhoneWhoseClockRunsAheadStillJoinsByALiveCode() = scenario {
        val computer = harness.device("computer").also { it.createAccount("Ann") }
        val phone = harness.device("phone")
        val screen = AccountScreen(this, computer)
        val code = screen.code()
        phone.core.serverClock.learn(computer.core.serverClock.now() + PROVISION_WINDOW * 2)

        val scan = Scan(this, phone, code)
        scan.check()
        screen.request().confirm()
        scan.result.await().getOrThrow()
        screen.result.await().getOrThrow()

        assertEquals(computer.account(), phone.account())
    }

    private fun codeOfElsewhere(side: Side): String {
        val key = ByteArray(32).toByteString()
        return ProvisionCode("https://elsewhere.example", side, ByteArray(16).toByteString(), key, key, key, Instant.fromEpochSeconds(0)).toText()
    }

    companion object {
        @ClassRule
        @JvmField
        val harness = NextHarness(quick = true)
    }
}
