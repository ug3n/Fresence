package app.fresence.client.rooms

import app.fresence.client.FaultInjector
import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitWelcomeCommits
import app.fresence.client.scenario
import app.fresence.client.stickerTexts
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.RoomId
import app.fresence.model.RoomView
import com.squareup.wire.GrpcCall
import fresence.rooms.v1.CreateGroupRequest
import fresence.rooms.v1.CreateGroupResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
import org.junit.ClassRule
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private val TTL = 1.days

private fun faultScenario(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        block()
    } finally {
        RoomsFaultScenarioTest.faults.clear()
        RoomsFaultScenarioTest.harness.stopDevices()
    }
}

private suspend fun NextHarness.person(name: String, wrap: (RoomServiceClient) -> RoomServiceClient = { it }): TestDevice =
    device(name, wrapRoomService = wrap).also { it.createAccount(name) }

private suspend fun TestDevice.settled(id: RoomId, predicate: (RoomView) -> Boolean = { true }): RoomView {
    core.rooms.refresh()
    return awaitModel { m -> m.rooms.any { it.id == id && predicate(it) } }.rooms.single { it.id == id }
}

private suspend fun NextHarness.joined(host: TestDevice, name: String, room: RoomId): TestDevice {
    val guest = person(name)
    val before = host.identity.crypto.epoch(room.bytes.toByteArray())
    guest.join(host.invite(room, maxUses = 1, ttl = TTL))
    guest.settled(room) { !it.joining }
    host.awaitWelcomeCommits(guest, room.bytes.toByteArray(), before)
    return guest
}

private fun groceryCount(m: AppModel, room: RoomId, target: AccountId): Int = m.stickerTexts(room, target).count { it == "Groceries" }

private suspend fun TestDevice.groceriesSeen(room: RoomId, target: AccountId): Int {
    core.rooms.refresh()
    return groceryCount(awaitModel(30.seconds) { groceryCount(it, room, target) >= 1 }, room, target)
}

private class SeenCommits {
    val sent = java.util.concurrent.CopyOnWriteArrayList<SendCommitRequest>()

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

private class CrashingCreate(private val armed: AtomicBoolean) : (RoomServiceClient) -> RoomServiceClient {
    override fun invoke(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun CreateGroup(): GrpcCall<CreateGroupRequest, CreateGroupResponse> {
            val call = real.CreateGroup()
            return object : GrpcCall<CreateGroupRequest, CreateGroupResponse> by call {
                override suspend fun execute(request: CreateGroupRequest): CreateGroupResponse {
                    if (armed.get()) throw CrashedError()
                    return call.execute(request)
                }
            }
        }
    }
}

private class CrashedError : Error("process died")

class RoomsFaultScenarioTest {
    @Test
    fun aCrashDuringRoomCreationLeavesNoLocalRoomTheServerNeverHad() = faultScenario {
        val armed = AtomicBoolean(false)
        val ann = harness.person("Ann", CrashingCreate(armed))
        armed.set(true)
        assertFailsWith<CrashedError> { ann.core.rooms.create("Dinner") }
        ann.core.rooms.refresh()
        assertEquals(emptyList(), ann.awaitModel { it.me != null }.rooms)
    }

    @Test
    fun aSendCommitReplyLostAfterTheCommitWasStoredReturnsFromTheLogAndIsNotShownAsFailed() = faultScenario {
        val seen = SeenCommits()
        val ann = harness.person("Ann", seen::wrap)
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val before = seen.sent.size

        faults.arm("SendCommit", "reply_lost")
        ann.setRoomName(room, "Supper")

        assertEquals("Supper", ann.settled(room) { it.name.value == "Supper" }.name.value)
        assertEquals("Supper", bob.settled(room) { it.name.value == "Supper" }.name.value)
        assertEquals(1, seen.sent.drop(before).map { it.commit }.toSet().size, "every send of the commit carries the same bytes")
        ann.setRoomName(room, "Lunch")
        assertEquals("Lunch", bob.settled(room) { it.name.value == "Lunch" }.name.value)
    }

    @Test
    fun aSendCommitThatNeverStoredLosesToAnotherDeviceCommitAndTheRoomTakesANewOne() = faultScenario {
        val phone = harness.person("Ann")
        val room = phone.createRoom("Dinner")
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        laptop.settled(room) { !it.joining }

        faults.arm("SendCommit", "fail")
        runCatching { phone.setRoomName(room, "Supper") }
        faults.clear()
        laptop.setRoomName(room, "Lunch")

        assertEquals("Lunch", phone.settled(room) { it.name.value == "Lunch" }.name.value)
        phone.setRoomName(room, "Brunch")
        assertEquals("Brunch", laptop.settled(room) { it.name.value == "Brunch" }.name.value)
    }

    @Test
    fun aGetLogPageCutAfterOneEntryIsFollowedByTheRestOfTheLog() = faultScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        bob.stop()

        listOf("One", "Two", "Three").forEach { ann.setRoomName(room, it) }
        faults.arm("GetLog", "cut_page", times = 1000, keep = 1)
        val back = harness.device("Bob again", home = bob.home)

        assertEquals("Three", back.settled(room) { it.name.value == "Three" }.name.value)
        faults.clear()
        back.core.rooms.refresh()
        assertEquals(emptyList(), back.log.fields("warn:rooms_entry_skipped"))
        assertEquals(2, back.settled(room).members.size)
    }

    @Test
    fun aRoomThatWaitedForAChainIsReadAgainWithoutANewNotice() = faultScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Quiet")
        val bob = harness.joined(ann, "Bob", room)
        bob.stop()
        harness.joined(ann, "Cat", room)

        faults.arm("GetChain", "fail", times = 1000)
        val back = harness.device("Bob again", home = bob.home)
        assertEquals(emptySet(), back.core.rooms.catchUp(listOf(room.bytes)))
        assertEquals(setOf(room.bytes), back.core.rooms.stale.value.keys)

        faults.clear()
        back.awaitModel { m -> m.rooms.any { it.id == room && it.members.size == 3 } }
        back.core.rooms.stale.first { it.isEmpty() }
    }

    @Test
    fun aRoomThatCannotGoOnCountsAsReadAndOneThatWaitsForAChainDoesNot() = faultScenario {
        val ann = harness.person("Ann")
        val rooms = listOf("Read", "Broken", "Waiting").map { ann.createRoom(it) }
        val (read, broken, waiting) = rooms
        val bob = harness.joined(ann, "Bob", read)
        for (room in listOf(broken, waiting)) {
            bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
            bob.settled(room) { !it.joining }
        }
        bob.stop()
        repeat(3) { ann.setRoomName(broken, "Name $it") }
        harness.expireLog(broken.bytes.toByteArray(), keepLast = 1)
        harness.joined(ann, "Cat", waiting)

        faults.arm("GetChain", "fail", times = 1000)
        val back = harness.device("Bob again", home = bob.home)
        val ids = rooms.map { it.bytes }
        assertEquals(setOf(read.bytes, broken.bytes), back.core.rooms.catchUp(ids))
        assertEquals(listOf(false, true, false), rooms.map { back.settled(it).broken != null })

        faults.clear()
        assertEquals(ids.toSet(), back.core.rooms.catchUp(ids))
    }

    @Test
    fun aSendMessageReplyLostShowsTheStoredPlaintextOnceAfterTheEchoAndARestart() = faultScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)

        faults.arm("SendMessage", "reply_lost")
        val bobId = checkNotNull(bob.awaitModel { it.me != null }.me).account
        runCatching { ann.stickText(room, bobId, "Groceries") }

        assertEquals(1, ann.groceriesSeen(room, bobId))
        assertEquals(1, bob.groceriesSeen(room, bobId))
        ann.stop()
        val back = harness.device("laptop", home = ann.home)
        assertEquals(1, back.groceriesSeen(room, bobId))
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
        val faults = FaultInjector(harness)
    }
}
