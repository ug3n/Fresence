package app.fresence.client.delivery.feed

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.crypto.instantOf
import app.fresence.client.crypto.wireOf
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.RoomId
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.AnyMessage
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.rooms.v1.GetLogRequest
import fresence.rooms.v1.GetLogResponse
import fresence.rooms.v1.RoomServiceClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private val TTL = 1.days

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private fun TestDevice.firstSynced(room: RoomId) = core.stores.sync.state.value.room_first_synced_at[room.bytes.hex()]

private suspend fun TestDevice.firstSyncedWhere(room: RoomId, present: Boolean) =
    withTimeout(30.seconds) { core.stores.sync.state.first { (room.bytes.hex() in it.room_first_synced_at) == present } }.room_first_synced_at[room.bytes.hex()]

private class RefusedAsRemoved {
    @Volatile
    var room: RoomId? = null

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun GetLog(): GrpcCall<GetLogRequest, GetLogResponse> {
            val call = real.GetLog()
            return object : GrpcCall<GetLogRequest, GetLogResponse> by call {
                override suspend fun execute(request: GetLogRequest): GetLogResponse {
                    if (request.group_id != room?.bytes) return call.execute(request)
                    val status = GrpcStatus.PERMISSION_DENIED
                    val info = AnyMessage.pack(ErrorInfo(reason = "device_removed", domain = "fresence"))
                    throw GrpcException(status, "removed", Status(code = status.code, details = listOf(info)).encode(), null)
                }
            }
        }
    }
}

class FirstSyncedScenarioTest {
    @Test
    fun aRoomMyAccountLeftAndJoinedAgainIsFirstSyncedAtTheNewJoin() = scenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Home")
        val bob = harness.person("Bob")
        val cleo = harness.person("Cleo")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        cleo.joinAndWait(ann.invite(room, 1, TTL))
        val first = assertNotNull(bob.firstSyncedWhere(room, present = true))

        bob.core.leave(room)
        assertNull(bob.firstSyncedWhere(room, present = false), "leaving ends the first-synced time")

        bob.joinAndWait(ann.invite(room, 1, TTL))
        val second = assertNotNull(bob.firstSyncedWhere(room, present = true))
        assertNotEquals(first, second)
        assertTrue(second > first, "the new join time, not the old one")
    }

    @Test
    fun aRoomTheServerRefusedAsRemovedIsFirstSyncedAtTheNewJoin() = scenario {
        val refused = RefusedAsRemoved()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Home")
        val bob = harness.device("Bob", wrapRoomService = refused::wrap).also { it.createAccount("Bob") }
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val first = assertNotNull(bob.firstSyncedWhere(room, present = true))

        refused.room = room
        ann.core.kick(room, checkNotNull(bob.awaitModel { it.me != null }.me).account)
        bob.core.rooms.refresh()
        assertNull(bob.firstSyncedWhere(room, present = false), "a removal the log refuses ends the first-synced time")

        refused.room = null
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val second = assertNotNull(bob.firstSyncedWhere(room, present = true))
        assertTrue(instantOf(second) > instantOf(first), "the new join time, not the old one")
    }

    @Test
    fun aRestartBeforeTheRoomsLoadKeepsTheFirstSyncedTimes() = scenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Home")
        val bob = harness.person("Bob")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val first = assertNotNull(bob.firstSyncedWhere(room, present = true))
        bob.stop()

        val back = harness.device("Bob", home = bob.home, start = false)
        assertEquals(first, back.firstSynced(room), "the stored time is there before anything starts")
        back.core.start()
        back.awaitModel(what = "the room back on Bob") { m -> m.rooms.any { it.id == room && !it.joining } && room in m.feedSyncedAt }
        assertEquals(first, back.firstSynced(room), "a start with the rooms not loaded yet drops nothing")
    }

    @OptIn(FlowPreview::class)
    @Test
    fun theFeedSyncedTimeFollowsTheStoredFirstSyncedTime() = scenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Home")
        val bob = harness.person("Bob")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val first = instantOf(assertNotNull(bob.firstSyncedWhere(room, present = true)))
        val later = first + 1.days
        withContext(Dispatchers.Default) {
            withTimeout(60.seconds) { bob.core.feed.view.debounce(3.seconds).first() }
            bob.core.stores.sync.update { it.copy(room_first_synced_at = it.room_first_synced_at + (room.bytes.hex() to wireOf(later))) }
            withTimeout(10.seconds) { bob.core.feed.view.first { it.syncedAt[room] == later } }
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
