package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import com.squareup.wire.GrpcCall
import fresence.rooms.v1.DeviceRef
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import org.junit.ClassRule
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private fun photo(seed: Int): LocalFile {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, 1, 0xE0.toByte(), 2, 0x80.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    val file = File.createTempFile("fresence-forged", ".jpg").apply { deleteOnExit() }
    file.writeBytes(head + Random(seed).nextBytes(10_000))
    return LocalFile(file.path)
}

private class Forger {
    @Volatile
    var extraRemoved: DeviceRef? = null

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendCommit(): GrpcCall<SendCommitRequest, SendCommitResponse> {
            val call = real.SendCommit()
            return object : GrpcCall<SendCommitRequest, SendCommitResponse> by call {
                override suspend fun execute(request: SendCommitRequest): SendCommitResponse {
                    val extra = extraRemoved ?: return call.execute(request)
                    val meta = checkNotNull(request.meta)
                    return call.execute(request.copy(meta = meta.copy(removed = meta.removed + extra)))
                }
            }
        }
    }
}

class RoomsForgedRemovalScenarioTest {
    @Test
    fun aDeviceRemovedOnlyByAnotherAccountsMetaComesBackThroughANewInvite() = scenario {
        try {
            val forger = Forger()
            val victim = harness.device("Vic").also { it.createAccount("Vic") }
            val mallory = harness.device("Mal", wrapRoomService = forger::wrap).also { it.createAccount("Mal") }
            val cy = harness.device("Cy").also { it.createAccount("Cy") }
            val room = mallory.createRoom("Dinner")
            for (d in listOf(victim, cy)) {
                d.join(mallory.invite(room, 1, 1.days))
                d.core.rooms.refresh()
                d.awaitModel { m -> m.rooms.any { it.id == room && !it.joining } }
            }
            victim.core.rooms.refresh()
            mallory.core.rooms.refresh()

            val me = checkNotNull(victim.awaitModel { it.me != null }.me)
            forger.extraRemoved = DeviceRef(me.account.bytes, me.device.bytes)
            mallory.kick(room, checkNotNull(cy.awaitModel { it.me != null }.me).account)
            forger.extraRemoved = null

            victim.core.rooms.refresh()

            victim.join(mallory.invite(room, 1, 1.days))
            mallory.core.rooms.refresh()
            victim.core.rooms.refresh()
            victim.awaitModel("Vic active again after the new invite", 30.seconds) { m -> m.rooms.any { it.id == room && !it.joining } }

            victim.post(photo(2), MediaKind.KIND_PHOTO, setOf(room), 1.hours, false)
            victim.awaitModel("Vic's own post lands", 30.seconds) { m -> m.media.uploads.isEmpty() && m.media.items[room].orEmpty().isNotEmpty() }
            mallory.core.rooms.refresh()
            mallory.awaitModel("Mal reads Vic's post", 30.seconds) { m -> m.media.items[room].orEmpty().isNotEmpty() }
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aDeviceThatRejoinsInOneCommitShowsTheFriendsCards() = scenario {
        try {
            val forger = Forger()
            val victim = harness.device("Vic").also { it.createAccount("Vic") }
            val mallory = harness.device("Mal", wrapRoomService = forger::wrap).also { it.createAccount("Mal") }
            val cy = harness.device("Cy").also { it.createAccount("Cy") }
            val room = mallory.createRoom("Dinner")
            for (d in listOf(victim, cy)) {
                d.join(mallory.invite(room, 1, 1.days))
                d.core.rooms.refresh()
                d.awaitModel { m -> m.rooms.any { it.id == room && !it.joining } }
            }
            val before = checkNotNull(mallory.awaitModel { it.me != null }.me).account
            victim.awaitModel("the friend's card before", 30.seconds) { m -> m.cards[room]?.get(before)?.card?.name == "Mal" }
            victim.core.rooms.refresh()
            mallory.core.rooms.refresh()

            val me = checkNotNull(victim.awaitModel { it.me != null }.me)
            forger.extraRemoved = DeviceRef(me.account.bytes, me.device.bytes)
            mallory.kick(room, checkNotNull(cy.awaitModel { it.me != null }.me).account)
            forger.extraRemoved = null

            victim.core.rooms.refresh()

            victim.join(mallory.invite(room, 1, 1.days))
            mallory.core.rooms.refresh()
            victim.core.rooms.refresh()
            victim.awaitModel("Vic active again after the new invite", 30.seconds) { m -> m.rooms.any { it.id == room && !it.joining } }

            val friend = checkNotNull(mallory.awaitModel { it.me != null }.me).account
            victim.awaitModel("the friend's card after the rejoin", 30.seconds) { m -> m.cards[room]?.get(friend)?.card?.name == "Mal" }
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
