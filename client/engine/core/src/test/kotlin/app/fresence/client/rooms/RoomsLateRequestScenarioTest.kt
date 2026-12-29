package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.RoomId
import com.squareup.wire.GrpcCall
import fresence.rooms.v1.RequestJoinRequest
import fresence.rooms.v1.RequestJoinResponse
import fresence.rooms.v1.RoomServiceClient
import kotlinx.coroutines.CoroutineScope
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days

private val TTL = 1.days

private class FirstRequestDelayed {
    private val kept = AtomicReference<RequestJoinRequest>()
    private lateinit var server: RoomServiceClient

    suspend fun deliver() {
        server.RequestJoin().execute(checkNotNull(kept.get()))
    }

    fun wrap(real: RoomServiceClient): RoomServiceClient {
        server = real
        return object : RoomServiceClient by real {
            override fun RequestJoin(): GrpcCall<RequestJoinRequest, RequestJoinResponse> {
                val call = real.RequestJoin()
                return object : GrpcCall<RequestJoinRequest, RequestJoinResponse> by call {
                    override suspend fun execute(request: RequestJoinRequest): RequestJoinResponse {
                        if (kept.compareAndSet(null, request) || kept.get().request_id == request.request_id) throw IOException("request on its way")
                        return call.execute(request)
                    }
                }
            }
        }
    }
}

private suspend fun TestDevice.inRoom(room: RoomId, members: Int) {
    core.rooms.refresh()
    awaitModel("$name in a room of $members") { m -> m.rooms.any { it.id == room && !it.joining && it.members.size == members } }
}

private suspend fun NextHarness.person(name: String, wrap: (RoomServiceClient) -> RoomServiceClient = { it }): TestDevice =
    device(name, wrapRoomService = wrap).also { it.createAccount(name) }

private suspend fun NextHarness.brokenAgain(device: TestDevice, room: RoomId, admin: TestDevice): TestDevice {
    device.stop()
    repeat(3) { admin.core.rooms.setName(room, "Name $it") }
    expireLog(room.bytes.toByteArray(), keepLast = 1)
    return device("${device.name} again", home = device.home).also { back ->
        back.core.rooms.refresh()
        back.awaitModel("${back.name} sees the room broken") { m -> m.rooms.any { it.id == room && it.broken != null } }
    }
}

private suspend fun TestDevice.isRefused(room: RoomId) {
    core.rooms.refresh()
    awaitModel("$name is told the join is refused") { m -> m.rooms.any { it.id == room && it.refused } }
}

private suspend fun assertRoomWorks(room: RoomId, admin: TestDevice, others: List<TestDevice>) {
    val devices = others + admin
    devices.forEach { it.core.rooms.refresh() }
    assertEquals(devices.associate { it.name to null }, devices.associate { it.name to it.rooms.state.value.rooms.getValue(room).broken })
    admin.core.rooms.setName(room, "Supper")
    devices.forEach { device ->
        device.core.rooms.refresh()
        device.awaitModel("${device.name} reads the next commit") { m -> m.rooms.any { it.id == room && !it.joining && it.name.value == "Supper" } }
    }
}

private fun lateRequest(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        block()
    } finally {
        RoomsLateRequestScenarioTest.harness.stopDevices()
    }
}

class RoomsLateRequestScenarioTest {
    @Test
    fun aLateRequestOfAPhoneWhoseLaptopIsInTooBreaksTheRoomForNobody() = lateRequest {
        val late = FirstRequestDelayed()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val laptop = harness.person("Bob")
        val phone = harness.device("Bob phone", wrapRoomService = late::wrap)
        phone.joinAccountOf(laptop)
        phone.join(ann.invite(room, maxUses = 2, ttl = TTL))
        laptop.join(ann.invite(room, maxUses = 1, ttl = TTL))
        laptop.inRoom(room, 2)
        phone.inRoom(room, 2)

        late.deliver()
        ann.core.rooms.refresh()

        assertRoomWorks(room, ann, listOf(laptop, phone))
    }

    @Test
    fun aLateRequestToAMemberWhoIsNotAnAdminBreaksTheRoomForNobody() = lateRequest {
        val late = FirstRequestDelayed()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val cat = harness.person("Cat")
        cat.join(ann.invite(room, maxUses = 1, ttl = TTL))
        cat.inRoom(room, 2)
        val bob = harness.person("Bob", late::wrap)
        bob.join(cat.invite(room, maxUses = 1, ttl = TTL))
        bob.join(cat.invite(room, maxUses = 1, ttl = TTL))
        bob.inRoom(room, 3)

        late.deliver()
        cat.core.rooms.refresh()

        assertRoomWorks(room, ann, listOf(cat, bob))
    }

    @Test
    fun aBrokenPhoneWhoseLaptopIsInTheRoomIsRefusedEveryTimeInsteadOfWaiting() = lateRequest {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val laptop = harness.person("Bob")
        laptop.join(ann.invite(room, maxUses = 1, ttl = TTL))
        laptop.inRoom(room, 2)
        val phone = harness.device("Bob phone")
        phone.joinAccountOf(laptop)
        phone.inRoom(room, 2)
        val broken = harness.brokenAgain(phone, room, ann)

        repeat(2) {
            broken.join(ann.invite(room, maxUses = 1, ttl = TTL))
            ann.core.rooms.refresh()
            broken.isRefused(room)
        }

        assertRoomWorks(room, ann, listOf(laptop))
    }

    @Test
    fun aBrokenDeviceAskingAMemberWhoIsNotAnAdminIsRefusedAndGetsInByTheAdminsLink() = lateRequest {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val cat = harness.person("Cat")
        cat.join(ann.invite(room, maxUses = 1, ttl = TTL))
        cat.inRoom(room, 2)
        val bob = harness.person("Bob")
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.inRoom(room, 3)
        val broken = harness.brokenAgain(bob, room, ann)

        broken.join(cat.invite(room, maxUses = 1, ttl = TTL))
        cat.core.rooms.refresh()
        broken.isRefused(room)

        broken.join(ann.invite(room, maxUses = 1, ttl = TTL))
        ann.core.rooms.refresh()
        broken.inRoom(room, 3)
        assertRoomWorks(room, ann, listOf(cat, broken))
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
