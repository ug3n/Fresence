package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.mls.CommitIntent
import com.squareup.wire.GrpcCall
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import org.junit.ClassRule
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

private class RecordedCommits {
    val sent = CopyOnWriteArrayList<SendCommitRequest>()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendCommit(): GrpcCall<SendCommitRequest, SendCommitResponse> {
            val call = real.SendCommit()
            return object : GrpcCall<SendCommitRequest, SendCommitResponse> by call {
                override suspend fun execute(request: SendCommitRequest): SendCommitResponse {
                    sent.add(request)
                    return call.execute(request)
                }
            }
        }
    }
}

class RoomsCommitMetaScenarioTest {
    @Test
    fun aCommitStagedAfterAKickReportsNoRemovedDevices() = scenario {
        try {
            val commits = RecordedCommits()
            val ann = harness.device("Ann", wrapRoomService = commits::wrap).also { it.createAccount("Ann") }
            val bob = harness.device("Bob").also { it.createAccount("Bob") }
            val room = ann.createRoom("Dinner")
            bob.join(ann.invite(room, 1, 1.days))
            bob.core.rooms.refresh()
            bob.awaitModel { m -> m.rooms.any { it.id == room && !it.joining } }
            ann.core.rooms.refresh()
            val bobAccount = checkNotNull(bob.awaitModel { it.me != null }.me).account

            ann.kick(room, bobAccount)
            val afterKick = commits.sent.size
            val group = room.bytes.toByteArray()
            ann.core.rooms.committing(group) {
                val rows = ann.core.rooms.transport.stage(group, emptyList(), emptyList())
                ann.identity.crypto.commit(group, CommitIntent(emptyList(), emptyList(), ann.identity.crypto.extensions(group), false), rows = rows)
                assertTrue(ann.core.rooms.transport.send(group))
            }

            assertEquals(1, commits.sent[afterKick - 1].meta?.removed?.size)
            assertEquals(emptyList(), commits.sent[afterKick].meta?.removed)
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
