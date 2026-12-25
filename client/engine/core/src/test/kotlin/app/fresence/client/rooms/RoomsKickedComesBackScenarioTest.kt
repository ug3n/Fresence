package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.LocalFile
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import org.junit.ClassRule
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private fun photo(seed: Int): LocalFile {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, 1, 0xE0.toByte(), 2, 0x80.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    val file = File.createTempFile("fresence-kicked", ".jpg").apply { deleteOnExit() }
    file.writeBytes(head + Random(seed).nextBytes(10_000))
    return LocalFile(file.path)
}

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private fun TestDevice.holds(room: RoomId, account: AccountId): Boolean =
    checkNotNull(rooms.state.value.rooms[room]?.policy).members.any { it.account == account.bytes }

private suspend fun TestDevice.joinsThrough(link: String, room: RoomId, host: TestDevice) {
    join(link)
    host.core.rooms.refresh()
    core.rooms.refresh()
    awaitModel("$name is in the room", 30.seconds) { m -> m.rooms.any { it.id == room && !it.joining } }
    host.core.rooms.refresh()
}

private suspend fun TestDevice.seesItIsGone(room: RoomId) {
    core.rooms.refresh()
    awaitModel("$name sees the room gone", 30.seconds) { m -> m.rooms.none { it.id == room } }
}

class RoomsKickedComesBackScenarioTest {
    private suspend fun person(name: String) = harness.device(name).also { it.createAccount(name) }

    private suspend fun comesBack(removeVic: suspend (mal: TestDevice, vic: TestDevice, room: RoomId) -> Unit) {
        try {
            val victim = harness.device("Vic").also { it.createAccount("Vic") }
            val mallory = harness.device("Mal").also { it.createAccount("Mal") }
            val room = mallory.createRoom("Dinner")
            victim.join(mallory.invite(room, 1, 1.days))
            victim.core.rooms.refresh()
            victim.awaitModel { m -> m.rooms.any { it.id == room && !it.joining } }
            mallory.core.rooms.refresh()

            removeVic(mallory, victim, room)
            victim.core.rooms.refresh()
            victim.awaitModel("Vic sees the room gone", 30.seconds) { m -> m.rooms.none { it.id == room } }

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
    fun aKickedAccountStaysOutThroughTheInviteItJoinedWith() = scenario {
        try {
            val host = person("Mal")
            val victim = person("Vic")
            val room = host.createRoom("Dinner")
            val link = host.invite(room, 3, 1.days)
            victim.joinsThrough(link, room, host)
            host.kick(room, victim.account())
            victim.seesItIsGone(room)

            victim.join(link)
            host.core.rooms.refresh()

            assertFalse(host.holds(room, victim.account()))
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aKickedAccountStaysOutThroughAnotherMembersInviteMadeBeforeTheKick() = scenario {
        try {
            val host = person("Ann")
            val inviter = person("Bob")
            val victim = person("Vic")
            val room = host.createRoom("Dinner")
            inviter.joinsThrough(host.invite(room, 1, 1.days), room, host)
            host.rooms.setRole(room, inviter.account(), Role.ADMIN)
            victim.joinsThrough(host.invite(room, 1, 1.days), room, host)
            inviter.core.rooms.refresh()
            val pending = inviter.invite(room, 5, 1.days)
            inviter.stop()
            host.kick(room, victim.account())
            victim.seesItIsGone(room)

            victim.join(pending)
            val back = harness.device("Bob again", home = inviter.home)
            back.core.rooms.refresh()
            host.core.rooms.refresh()
            assertFalse(host.holds(room, victim.account()))

            val other = person("Cat")
            other.joinsThrough(pending, room, back)
            host.core.rooms.refresh()
            assertTrue(host.holds(room, other.account()))

            victim.joinsThrough(back.invite(room, 1, 1.days), room, back)
            host.core.rooms.refresh()
            assertTrue(host.holds(room, victim.account()))
        } finally {
            harness.stopDevices()
        }
    }

    @Test
    fun aKickedAccountComesBackThroughANewInvite() = scenario {
        comesBack { mal, vic, room -> mal.kick(room, checkNotNull(vic.awaitModel { it.me != null }.me).account) }
    }

    @Test
    fun anAccountThatLeftComesBackThroughANewInvite() = scenario {
        comesBack { mal, vic, room ->
            vic.leave(room)
            mal.core.rooms.refresh()
        }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
