package app.fresence.client.identity

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

private suspend fun TestDevice.deviceId(): DeviceId = checkNotNull(awaitModel { it.me != null }.me).device

private suspend fun TestDevice.leaves(room: RoomId): List<DeviceId> = identity.crypto.members(room.bytes.toByteArray()).map { DeviceId(it.key.toByteString()) }

private suspend fun TestDevice.awaitJoined(rooms: Set<RoomId>) =
    awaitModel("every room joined", timeout = 150.seconds) { m -> m.rooms.filter { !it.joining }.map { it.id }.toSet() == rooms }

class PairingPastTheClaimWindowScenarioTest {
    @Test
    fun aDevicePairedIntoMoreRoomsThanTheClaimWindowIsAddedToEveryOneByTwoConcurrentAdders() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val tablet = harness.device("tablet")
        tablet.joinAccountOf(phone)
        val rooms = (1..ROOMS).map { phone.createRoom("R$it") }.toSet()
        tablet.awaitJoined(rooms)
        val laptop = harness.device("laptop")

        laptop.joinAccountOf(phone)
        listOf(async { phone.core.rooms.refresh() }, async { tablet.core.rooms.refresh() }).awaitAll()

        laptop.awaitJoined(rooms)
        val devices = setOf(phone.deviceId(), tablet.deviceId(), laptop.deviceId())
        withTimeoutOrNull(150.seconds) { phone.core.rooms.state.first { rooms.all { phone.leaves(it).toSet() == devices } } }
        for (room in rooms) {
            val keys = phone.leaves(room)
            assertEquals(devices, keys.toSet(), "members of a room")
            assertEquals(devices.size, keys.size, "a device added twice")
        }
    }

    companion object {
        private const val ROOMS = 17

        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
