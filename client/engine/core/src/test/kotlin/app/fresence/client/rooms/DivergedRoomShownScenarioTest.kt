package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestEpoch
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.RoomView
import com.squareup.wire.GrpcCall
import fresence.rooms.v1.EntryKind
import fresence.rooms.v1.GetLogRequest
import fresence.rooms.v1.GetLogResponse
import fresence.rooms.v1.LogEntry
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import org.junit.ClassRule
import java.io.File
import java.time.Instant
import kotlin.random.Random
import kotlin.test.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

// A server that shows its sender alone a commit it never stored: the next commit of another member gives the room a second
// history at the same epoch.
private class TwoHistories {
    @Volatile
    var splitting = false

    @Volatile
    private var onlySender: SendCommitRequest? = null

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendCommit(): GrpcCall<SendCommitRequest, SendCommitResponse> {
            val call = real.SendCommit()
            return object : GrpcCall<SendCommitRequest, SendCommitResponse> by call {
                override suspend fun execute(request: SendCommitRequest): SendCommitResponse {
                    if (!splitting) return call.execute(request)
                    onlySender = request
                    return SendCommitResponse()
                }
            }
        }

        override fun GetLog(): GrpcCall<GetLogRequest, GetLogResponse> {
            val call = real.GetLog()
            return object : GrpcCall<GetLogRequest, GetLogResponse> by call {
                override suspend fun execute(request: GetLogRequest): GetLogResponse {
                    val page = call.execute(request)
                    val commit = onlySender?.takeIf { it.group_id == request.group_id } ?: return page
                    onlySender = null
                    val seq = page.head_seq + 1
                    val at = Instant.ofEpochSecond(TestEpoch.epochSeconds)
                    val entry = LogEntry(seq = seq, epoch = commit.epoch, kind = EntryKind.ENTRY_KIND_COMMIT, message = commit.commit, at = at)
                    return page.copy(entries = page.entries + entry, head_seq = seq)
                }
            }
        }
    }
}

private fun photo(): LocalFile {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, 1, 0xE0.toByte(), 2, 0x80.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    val file = File.createTempFile("fresence-diverged", ".jpg").apply { deleteOnExit() }
    file.writeBytes(head + Random(1).nextBytes(10_000))
    return LocalFile(file.path)
}

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.awaitRoom(what: String, room: RoomId, predicate: (RoomView) -> Boolean) =
    awaitModel(what, 30.seconds) { m -> m.rooms.any { it.id == room && predicate(it) } }

class DivergedRoomShownScenarioTest {
    @Test
    fun aRoomWhoseMembersHoldDifferentHistoriesIsShownDivergedAlsoAfterARestart() = scenario {
        try {
            val server = TwoHistories()
            val ann = harness.device("Ann", wrapRoomService = server::wrap).also { it.createAccount("Ann") }
            val bob = harness.device("Bob").also { it.createAccount("Bob") }
            val room = ann.createRoom("Dinner")
            bob.join(ann.invite(room, 1, 1.days))
            bob.awaitRoom("Bob is in", room) { !it.joining }
            ann.rooms.refresh()
            ann.rooms.setRole(room, bob.account(), Role.ADMIN)
            bob.rooms.refresh()

            server.splitting = true
            ann.rooms.setName(room, "Lost")
            server.splitting = false
            bob.rooms.setName(room, "Supper")
            bob.post(photo(), MediaKind.KIND_PHOTO, setOf(room), 1.hours, false)
            bob.awaitModel("Bob's post lands", 30.seconds) { m -> m.media.uploads.isEmpty() && m.media.items[room].orEmpty().isNotEmpty() }
            ann.rooms.refresh()

            ann.awaitRoom("Ann sees the room diverged", room) { it.diverged == "epoch_tag_mismatch" }
            ann.stop()
            harness.device("Ann", home = ann.home).awaitRoom("still diverged after a restart", room) { it.diverged == "epoch_tag_mismatch" }
        } finally {
            harness.stopDevices()
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
