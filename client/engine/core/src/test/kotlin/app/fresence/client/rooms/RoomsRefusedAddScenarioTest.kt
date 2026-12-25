package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.delivery.StreamLink
import app.fresence.client.identity.FullQueues
import app.fresence.client.identity.accountGroupId
import app.fresence.client.scenario
import app.fresence.model.DeviceId
import app.fresence.model.RoomId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import okio.ByteString
import org.junit.ClassRule
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours

private suspend fun TestDevice.me() = checkNotNull(awaitModel { it.me != null }.me)

private suspend fun TestDevice.leaves(group: ByteArray): Set<DeviceId> = identity.crypto.members(group).map { DeviceId(ByteString.of(*it.key)) }.toSet()

private suspend fun TestDevice.leaves(room: RoomId): Set<DeviceId> = leaves(room.bytes.toByteArray())

private fun FullQueues.claims(device: DeviceId): Int = claimed.value.count { it == device.bytes }

private suspend fun ann(queues: FullQueues): TestDevice {
    val phone = RoomsRefusedAddScenarioTest.harness.device("phone", wrapAccountService = queues::accounts, wrapRoomService = queues::rooms)
    phone.createAccount("Ann")
    return phone
}

// Stopped once it is in the account group, so that only the phone, the one with the full queues, adds it to rooms.
private suspend fun TestDevice.pairedSibling(name: String): DeviceId {
    val sibling = RoomsRefusedAddScenarioTest.harness.device(name)
    sibling.joinAccountOf(this)
    val id = sibling.me().device
    val group = accountGroupId(me().account)
    val keys = awaitPasses(pass = {}, probe = { leaves(group) }, done = { id in it })
    check(id in keys) { "$name is not in the account group" }
    sibling.stop()
    return id
}

private suspend fun TestDevice.holdStream() {
    core.setPresent(true)
    delivery.state.first { it.link is StreamLink.Online }
}

// A refused room is tended again by the notice retries; this waits until they are done with it.
private suspend fun TestDevice.settleRooms() {
    repeat(2) { rooms.refresh() }
    rooms.stale.first { it.isEmpty() }
}

private fun refusedAddScenario(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        block()
    } finally {
        RoomsRefusedAddScenarioTest.harness.stopDevices()
    }
}

class RoomsRefusedAddScenarioTest {
    @Test
    fun aRefusedAddToARoomDoesNotClaimAnotherKeyPackageOnEveryPass() = refusedAddScenario {
        val queues = FullQueues()
        val phone = ann(queues)
        val laptop = phone.pairedSibling("laptop")
        val before = queues.claims(laptop)
        queues.full.set { true }
        val room = phone.createRoom("Dinner")

        repeat(4) { phone.rooms.refresh() }
        assertEquals(before + 1, queues.claims(laptop), "a held add claims nothing")

        queues.full.set { false }
        pace.advance(2.hours)
        val keys = phone.awaitPasses(pass = { phone.rooms.refresh() }, probe = { phone.leaves(room) }, done = { laptop in it })
        assertTrue(laptop in keys, "the hold ends and the device is added")
    }

    @Test
    fun aJoinerWithAFullWelcomeQueueIsNotClaimedOnEveryPass() = refusedAddScenario {
        val queues = FullQueues()
        val phone = ann(queues)
        val room = phone.createRoom("Dinner")
        val bob = harness.device("bob")
        bob.createAccount("Bob")
        val device = bob.me().device
        queues.full.set { it == device.bytes }
        bob.join(phone.invite(room, maxUses = 1, ttl = 1.days))
        phone.log.awaitCount(1, "info:rooms_join_answer_failed")

        repeat(3) { phone.rooms.refresh() }
        assertEquals(1, queues.claims(device), "a held joiner claims nothing")

        queues.full.set { false }
        pace.advance(2.hours)
        val joined = bob.awaitPasses(
            pass = {
                phone.rooms.refresh()
                bob.rooms.refresh()
            },
            probe = { bob.model.value.rooms.any { it.id == room && !it.joining } },
            done = { it },
        )
        assertTrue(joined, "the request stayed pending and the join completes")
    }

    @Test
    fun aDeviceWithAFullWelcomeQueueDoesNotKeepAnotherOutOfARoom() = refusedAddScenario {
        val queues = FullQueues()
        val phone = ann(queues)
        val laptop = phone.pairedSibling("laptop")
        val tablet = phone.pairedSibling("tablet")
        queues.full.set { it == laptop.bytes }
        val room = phone.createRoom("Dinner")

        val keys = phone.awaitPasses(pass = { phone.rooms.refresh() }, probe = { phone.leaves(room) }, done = { tablet in it })

        assertTrue(tablet in keys)
        assertTrue(laptop !in keys)
    }

    @Test
    fun aHeldAddToARoomIsNotLeftWaitingOnAStreamThatStaysUp() = refusedAddScenario {
        val queues = FullQueues()
        val phone = ann(queues)
        val laptop = phone.pairedSibling("laptop")
        phone.holdStream()
        val before = queues.claims(laptop)
        queues.full.set { true }
        val room = phone.createRoom("Dinner")
        phone.settleRooms()
        assertEquals(before + 1, queues.claims(laptop), "a held add claims nothing")

        pace.advance(2.hours)
        phone.log.awaitCount(2, "warn:rooms_group_failed")
        phone.settleRooms()
        assertEquals(before + 2, queues.claims(laptop), "one claim for each hold that ends")

        queues.full.set { false }
        pace.advance(3.hours)

        val keys = phone.awaitPasses(pass = {}, probe = { phone.leaves(room) }, done = { laptop in it })
        assertTrue(laptop in keys, "the timer adds the device with no notice, reconnect or refresh")
    }

    @Test
    fun aHeldJoinIsNotLeftWaitingOnAStreamThatStaysUp() = refusedAddScenario {
        val queues = FullQueues()
        val phone = ann(queues)
        val room = phone.createRoom("Dinner")
        phone.holdStream()
        val bob = harness.device("bob")
        bob.createAccount("Bob")
        val device = bob.me().device
        queues.full.set { it == device.bytes }
        bob.join(phone.invite(room, maxUses = 1, ttl = 1.days))
        phone.log.awaitCount(1, "info:rooms_join_answer_failed")

        queues.full.set { false }
        pace.advance(2.hours)

        val joined = bob.awaitPasses(
            pass = { bob.rooms.refresh() },
            probe = { bob.model.value.rooms.any { it.id == room && !it.joining } },
            done = { it },
        )
        assertTrue(joined, "the timer answers the request with no notice, reconnect or refresh of the inviter")
    }

    companion object {
        val pace = TestPace(rate = 1.0)

        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = pace, quick = true)
    }
}
