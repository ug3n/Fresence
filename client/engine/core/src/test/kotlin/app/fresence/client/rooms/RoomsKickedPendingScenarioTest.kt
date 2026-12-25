package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.scenario
import app.fresence.model.AccountId
import com.squareup.wire.GrpcCall
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private class Cut {
    val on = AtomicBoolean()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendCommit(): GrpcCall<SendCommitRequest, SendCommitResponse> {
            val call = real.SendCommit()
            return object : GrpcCall<SendCommitRequest, SendCommitResponse> by call {
                override suspend fun execute(request: SendCommitRequest): SendCommitResponse {
                    if (on.get()) throw IOException("request lost")
                    return call.execute(request)
                }
            }
        }
    }
}

class RoomsKickedPendingScenarioTest {
    @Test
    fun aKickedMemberWithAStagedCommitStillLeavesTheRoom() = scenario {
        try {
            val ann = harness.device("Ann").also { it.createAccount("Ann") }
            val cut = Cut()
            val bob = harness.device("Bob", wrapRoomService = cut::wrap).also { it.createAccount("Bob") }
            val cy = harness.device("Cy").also { it.createAccount("Cy") }
            val room = ann.createRoom("Dinner")
            for (d in listOf(bob, cy)) {
                d.join(ann.invite(room, 1, 1.days))
                d.core.rooms.refresh()
                d.awaitModel { m -> m.rooms.any { it.id == room && !it.joining } }
            }
            ann.core.rooms.refresh()
            bob.core.rooms.refresh()

            cut.on.set(true)
            cy.leave(room)
            val group = room.bytes.toByteArray()
            val staged = bob.awaitPasses(
                pass = { runCatching { bob.core.rooms.refresh() } },
                probe = { bob.identity.crypto.commitTag(group) },
                done = { it != null },
            )
            check(staged != null) { "bob never staged a commit" }

            val bobAccount: AccountId = checkNotNull(bob.awaitModel { it.me != null }.me).account
            ann.kick(room, bobAccount)
            cut.on.set(false)

            bob.core.rooms.refresh()
            bob.awaitModel(20.seconds) { m -> m.rooms.none { it.id == room } }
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
