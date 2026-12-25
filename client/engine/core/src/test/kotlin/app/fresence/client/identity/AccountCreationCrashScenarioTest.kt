package app.fresence.client.identity

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.scenario
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.SessionState
import com.squareup.wire.GrpcCall
import fresence.content.v1.BatteryTile
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.Widget
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.CreateAccountRequest
import fresence.identity.v1.CreateAccountResponse
import fresence.identity.v1.PublishKeyPackagesRequest
import fresence.identity.v1.PublishKeyPackagesResponse
import fresence.local.v1.AccountSetup
import fresence.rooms.v1.CreateGroupRequest
import fresence.rooms.v1.CreateGroupResponse
import fresence.rooms.v1.RoomServiceClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

// The call the process dies in: before it leaves the device, or after the server answered.
private class DyingCall(private val answered: Boolean) {
    val reached = CompletableDeferred<Unit>()

    fun <S : Any, R : Any> of(call: GrpcCall<S, R>) = object : GrpcCall<S, R> by call {
        override suspend fun execute(request: S): R {
            if (answered) call.execute(request)
            reached.complete(Unit)
            awaitCancellation()
        }
    }
}

private fun dyingInCreateGroup(dying: DyingCall): (RoomServiceClient) -> RoomServiceClient = { real ->
    object : RoomServiceClient by real {
        override fun CreateGroup() = dying.of(real.CreateGroup())
    }
}

private fun dyingInPublish(dying: DyingCall): (AccountServiceClient) -> AccountServiceClient = { real ->
    object : AccountServiceClient by real {
        override fun PublishKeyPackages() = dying.of(real.PublishKeyPackages())
    }
}

private fun losingTheFirstCreateGroup(lost: CompletableDeferred<Unit> = CompletableDeferred()): (RoomServiceClient) -> RoomServiceClient = { real ->
    object : RoomServiceClient by real {
        override fun CreateGroup(): GrpcCall<CreateGroupRequest, CreateGroupResponse> {
            val call = real.CreateGroup()
            return object : GrpcCall<CreateGroupRequest, CreateGroupResponse> by call {
                override suspend fun execute(request: CreateGroupRequest) =
                    if (lost.complete(Unit)) throw IOException("connection lost") else call.execute(request)
            }
        }
    }
}

private fun counting(registered: AtomicInteger): (AccountServiceClient) -> AccountServiceClient = { real ->
    object : AccountServiceClient by real {
        override fun CreateAccount(): GrpcCall<CreateAccountRequest, CreateAccountResponse> {
            val call = real.CreateAccount()
            return object : GrpcCall<CreateAccountRequest, CreateAccountResponse> by call {
                override suspend fun execute(request: CreateAccountRequest) = call.execute(request).also { registered.incrementAndGet() }
            }
        }
    }
}

private fun withAFullStock(lastResorts: AtomicInteger): (AccountServiceClient) -> AccountServiceClient = { real ->
    object : AccountServiceClient by real {
        override fun PublishKeyPackages(): GrpcCall<PublishKeyPackagesRequest, PublishKeyPackagesResponse> {
            val call = real.PublishKeyPackages()
            return object : GrpcCall<PublishKeyPackagesRequest, PublishKeyPackagesResponse> by call {
                override suspend fun execute(request: PublishKeyPackagesRequest): PublishKeyPackagesResponse {
                    if (request.key_packages.isNotEmpty()) throw ClientError.Limit("key_package_quota", null)
                    return call.execute(request).also { if (request.last_resort_key_package.size > 0) lastResorts.incrementAndGet() }
                }
            }
        }
    }
}

private fun batteryOf(device: DeviceId) =
    Layout(detail = listOf(Widget(place = Place(cols = 2, rows = 1), battery = BatteryTile(devices = listOf(device.bytes)))))

private fun creationScenario(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        block()
    } finally {
        AccountCreationCrashScenarioTest.harness.stopDevices()
    }
}

private suspend fun CoroutineScope.killedWhileCreating(first: TestDevice, dying: DyingCall) {
    val creating = launch { first.createAccount("Dora") }
    dying.reached.await()
    first.kill()
    creating.cancelAndJoin()
}

private suspend fun NextHarness.assertSetUpAfterRestart(first: TestDevice) {
    val back = device("dora again", home = first.home)
    back.awaitModel("the account set up") { it.me?.content?.main_card?.name == "Dora" && it.me?.content?.devices?.size == 1 }
    val tablet = device("dora tablet")
    tablet.joinAccountOf(back)
    tablet.awaitModel("the name on a second device") { it.me?.content?.main_card?.name == "Dora" }
}

class AccountCreationCrashScenarioTest {
    @Test
    fun aKillBeforeTheAccountGroupReachedTheServerStillEndsInASetUpAccount() = creationScenario {
        val dying = DyingCall(answered = false)
        val first = harness.device("dora", wrapRoomService = dyingInCreateGroup(dying))
        killedWhileCreating(first, dying)

        harness.assertSetUpAfterRestart(first)
    }

    @Test
    fun aKillAfterTheServerMadeTheAccountGroupStillEndsInASetUpAccount() = creationScenario {
        val dying = DyingCall(answered = true)
        val first = harness.device("dora", wrapRoomService = dyingInCreateGroup(dying))
        killedWhileCreating(first, dying)

        harness.assertSetUpAfterRestart(first)
    }

    @Test
    fun aKillBeforeTheCardWasNamedStillEndsInACardWithTiles() = creationScenario {
        val dying = DyingCall(answered = true)
        val first = harness.device("dora", wrapRoomService = dyingInCreateGroup(dying), starterLayout = { batteryOf(it) })
        killedWhileCreating(first, dying)

        val back = harness.device("dora again", home = first.home, starterLayout = { batteryOf(it) })

        back.awaitModel("the tiles of this device") { model ->
            model.me?.let { it.content.main_card?.layout == batteryOf(it.device) } == true
        }
    }

    @Test
    fun aSetUpFinishedAfterARestartKeepsACardWhoseTilesWereRemoved() = creationScenario {
        val first = harness.device("dora", starterLayout = { batteryOf(it) })
        first.createAccount("Dora")
        first.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout())) }
        first.core.stores.keys.edit { it.copy(unfinished_setup = AccountSetup(name = "Dora")) }
        first.kill()

        val back = harness.device("dora again", home = first.home, starterLayout = { batteryOf(it) })

        assertNull(back.awaitPasses(pass = {}, probe = { back.identity.unfinishedSetup }, done = { it == null }))
        val card = checkNotNull(back.awaitModel("the card") { it.me?.content?.main_card != null }.me?.content?.main_card)
        assertEquals(Layout(), card.layout)
    }

    @Test
    fun aKillWhilePublishingKeyPackagesStillEndsInASetUpAccount() = creationScenario {
        val dying = DyingCall(answered = true)
        val first = harness.device("dora", wrapAccountService = dyingInPublish(dying))
        killedWhileCreating(first, dying)

        harness.assertSetUpAfterRestart(first)
    }

    @Test
    fun aDevicePairedBeforeTheAccountGroupExistsIsAddedOnceItDoes() = creationScenario {
        val dying = DyingCall(answered = false)
        val first = harness.device("dora", wrapRoomService = dyingInCreateGroup(dying))
        killedWhileCreating(first, dying)
        val lost = CompletableDeferred<Unit>()
        val back = harness.device("dora again", home = first.home, wrapRoomService = losingTheFirstCreateGroup(lost))
        lost.await()
        val tablet = harness.device("dora tablet")
        tablet.joinAccountOf(back)

        harness.setOffline(true)
        back.awaitModel("offline") { it.session != SessionState.Online }
        harness.setOffline(false)

        tablet.awaitModel("the name on the paired device") { it.me?.content?.main_card?.name == "Dora" }
    }

    @Test
    fun aFullKeyPackageStockStillLeavesALastResortKeyPackage() = creationScenario {
        val lastResorts = AtomicInteger()
        val device = harness.device("fay", wrapAccountService = withAFullStock(lastResorts))

        device.createAccount("Fay")

        assertEquals(1, lastResorts.get())
    }

    @Test
    fun creatingAgainAfterALostConnectionRegistersNoSecondAccount() = creationScenario {
        val registered = AtomicInteger()
        val device = harness.device("eve", wrapAccountService = counting(registered), wrapRoomService = losingTheFirstCreateGroup())

        assertFailsWith<ClientError.Offline> { device.createAccount("Eve") }
        device.createAccount("Eve")

        assertEquals(1, registered.get())
        device.awaitModel("the named account") { it.me?.content?.main_card?.name == "Eve" }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
