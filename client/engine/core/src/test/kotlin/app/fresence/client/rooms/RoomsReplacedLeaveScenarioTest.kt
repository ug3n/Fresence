package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.ClientError
import app.fresence.model.PendingTarget
import app.fresence.model.RoomId
import com.squareup.wire.GrpcCall
import fresence.rooms.v1.GetWelcomesRequest
import fresence.rooms.v1.GetWelcomesResponse
import fresence.rooms.v1.RequestJoinRequest
import fresence.rooms.v1.RequestJoinResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

private val TTL = 1.days

private class LaptopLine {
    val welcomesHeld = AtomicBoolean()
    val commitsDown = AtomicBoolean()
    val welcomed = AtomicBoolean()
    private val asked = AtomicReference<RequestJoinRequest>()
    private lateinit var server: RoomServiceClient

    suspend fun deliverRequest() {
        server.RequestJoin().execute(checkNotNull(asked.get()) { "the laptop never asked" })
    }

    fun wrap(real: RoomServiceClient): RoomServiceClient {
        server = real
        return object : RoomServiceClient by real {
            override fun RequestJoin(): GrpcCall<RequestJoinRequest, RequestJoinResponse> {
                val call = real.RequestJoin()
                return object : GrpcCall<RequestJoinRequest, RequestJoinResponse> by call {
                    override suspend fun execute(request: RequestJoinRequest): RequestJoinResponse {
                        asked.compareAndSet(null, request)
                        throw IOException("request on its way")
                    }
                }
            }

            override fun GetWelcomes(): GrpcCall<GetWelcomesRequest, GetWelcomesResponse> {
                val call = real.GetWelcomes()
                return object : GrpcCall<GetWelcomesRequest, GetWelcomesResponse> by call {
                    override suspend fun execute(request: GetWelcomesRequest): GetWelcomesResponse =
                        if (welcomesHeld.get()) GetWelcomesResponse() else call.execute(request).also { if (it.welcomes.isNotEmpty()) welcomed.set(true) }
                }
            }

            override fun SendCommit(): GrpcCall<SendCommitRequest, SendCommitResponse> {
                val call = real.SendCommit()
                return object : GrpcCall<SendCommitRequest, SendCommitResponse> by call {
                    override suspend fun execute(request: SendCommitRequest): SendCommitResponse =
                        if (commitsDown.get()) throw IOException("commit unsent") else call.execute(request)
                }
            }
        }
    }
}

private suspend fun TestDevice.inRoom(room: RoomId) {
    core.rooms.refresh()
    awaitModel("$name in the room") { m -> m.rooms.any { it.id == room && !it.joining } }
}

class RoomsReplacedLeaveScenarioTest {
    @Test
    fun aStoredLeaveGoesOnAfterThePersonsOtherDeviceReplacedTheLeaf() = scenario {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val phone = harness.device("Bob phone").also { it.createAccount("Bob") }
        phone.join(ann.invite(room, maxUses = 1, ttl = TTL))
        phone.inRoom(room)
        ann.core.rooms.setRole(room, checkNotNull(phone.model.value.me).account, Role.ADMIN)
        val line = LaptopLine().apply { welcomesHeld.set(true) }
        val laptop = harness.device("Bob laptop", wrapRoomService = line::wrap)
        laptop.joinAccountOf(phone)
        phone.core.rooms.refresh()
        laptop.join(phone.invite(room, maxUses = 1, ttl = TTL))
        line.welcomesHeld.set(false)
        laptop.inRoom(room)
        laptop.awaitModel("the join is answered") { m -> m.pending.none { it.target is PendingTarget.Join } }

        line.commitsDown.set(true)
        assertFailsWith<ClientError> { laptop.core.leave(room) }
        phone.stop()
        line.deliverRequest()
        laptop.stop()
        val phoneBack = harness.device("Bob phone", home = phone.home)
        phoneBack.core.rooms.refresh()
        val backLine = LaptopLine()
        val back = harness.device("Bob laptop", home = laptop.home, wrapRoomService = backLine::wrap)
        back.core.rooms.refresh()

        ann.awaitModel("Bob is out") { m -> m.rooms.single { it.id == room }.members.size == 1 }
        back.awaitModel("the room is off the laptop") { m -> m.rooms.none { it.id == room } }
        phoneBack.awaitModel("the room is off the phone") { m -> m.rooms.none { it.id == room } }
        assertTrue(backLine.welcomed.get(), "the phone never replaced the laptop's leaf")
        back.core.rooms.refresh()
        assertFalse(back.model.value.rooms.any { it.id == room })
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
