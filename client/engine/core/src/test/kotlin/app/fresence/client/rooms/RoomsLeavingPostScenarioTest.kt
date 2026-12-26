package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.UploadStatus
import com.squareup.wire.GrpcCall
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import org.junit.ClassRule
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private val WAIT = 30.seconds

private fun photo(): LocalFile {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, 1, 0xE0.toByte(), 2, 0x80.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    val file = File.createTempFile("fresence-leaving", ".jpg").apply { deleteOnExit() }
    file.writeBytes(head + ByteArray(10_000))
    return LocalFile(file.path)
}

private fun SendMessageRequest.isLeaveProposalOf(room: RoomId?): Boolean = group_id == room?.bytes && slot.size == 0

private class HeldLeave {
    @Volatile
    var group: RoomId? = null
    val arrived = CompletableDeferred<Unit>()
    val released = CompletableDeferred<Unit>()

    fun rooms(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = client.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    if (request.isLeaveProposalOf(group)) {
                        arrived.complete(Unit)
                        released.await()
                    }
                    return call.execute(request)
                }
            }
        }
    }
}

private suspend fun TestDevice.joins(host: TestDevice, room: RoomId) {
    join(host.invite(room, 1, 1.days))
    awaitModel("$name asked to join", WAIT) { m -> m.rooms.any { it.id == room } }
    host.core.rooms.refresh()
    core.rooms.refresh()
    awaitModel("$name is in the room", WAIT) { m -> m.rooms.any { it.id == room && !it.joining && it.broken == null } }
    host.core.rooms.refresh()
}

class RoomsLeavingPostScenarioTest {
    @Test
    fun aPhotoPostedWhileItsAuthorsLeaveIsOnItsWayIsShownAsNotSentAndNeverReachesTheRoom() = scenario {
        try {
            val leave = HeldLeave()
            val mal = harness.device("Mal").also { it.createAccount("Mal") }
            val vic = harness.device("Vic", wrapRoomService = leave::rooms).also { it.createAccount("Vic") }
            val room = mal.createRoom("Dinner")
            vic.joins(mal, room)
            leave.group = room
            val leaving = async { vic.leave(room) }
            leave.arrived.await()

            val id = vic.post(photo(), MediaKind.KIND_PHOTO, setOf(room), 1.hours, false)
            val posted = vic.awaitModel("Vic's photo is sent or refused", WAIT) { m ->
                m.media.items[room].orEmpty().isNotEmpty() || m.media.uploads.any { it.id == id && it.status is UploadStatus.Failed }
            }

            assertEquals(
                listOf<UploadStatus>(UploadStatus.Failed(ClientError.NotFound(RoomReason.NOT_FOUND))),
                posted.media.uploads.map { it.status },
                "the photo went to the room its author is leaving",
            )
            leave.released.complete(Unit)
            leaving.await()
            mal.core.rooms.refresh()
            assertEquals(emptyList(), mal.model.value.media.items[room].orEmpty())
        } finally {
            harness.stopDevices()
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace())
    }
}
