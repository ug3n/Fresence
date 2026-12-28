package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitWelcomeCommits
import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.SystemClock
import app.fresence.client.scenario
import app.fresence.client.sweepCrashPoints
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import app.fresence.model.RoomView
import com.squareup.wire.GrpcCall
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.ClaimKeyPackagesRequest
import fresence.identity.v1.ClaimKeyPackagesResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import okio.ByteString
import org.junit.ClassRule
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days

private val TTL = 1.days

private class ClaimLog {
    val claimed = java.util.concurrent.CopyOnWriteArrayList<ClaimKeyPackagesRequest>()

    fun wrap(real: AccountServiceClient): AccountServiceClient = object : AccountServiceClient by real {
        override fun ClaimKeyPackages(): GrpcCall<ClaimKeyPackagesRequest, ClaimKeyPackagesResponse> {
            val call = real.ClaimKeyPackages()
            return object : GrpcCall<ClaimKeyPackagesRequest, ClaimKeyPackagesResponse> by call {
                override suspend fun execute(request: ClaimKeyPackagesRequest): ClaimKeyPackagesResponse {
                    claimed.add(request)
                    return call.execute(request)
                }
            }
        }
    }
}

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.settled(id: RoomId, predicate: (RoomView) -> Boolean = { true }): RoomView {
    core.rooms.refresh()
    return awaitModel { m -> m.rooms.any { it.id == id && predicate(it) } }.rooms.single { it.id == id }
}

private suspend fun TestDevice.noRoom(id: RoomId) {
    core.rooms.refresh()
    awaitModel { m -> m.rooms.none { it.id == id } }
}

private enum class Fate { PASS, LOST_BEFORE_SERVER, LOST_REPLY, EPOCH_MOVED }

private class SendFates {
    private val queue = java.util.concurrent.ConcurrentLinkedQueue<Fate>()
    fun arm(vararg fates: Fate) = queue.addAll(fates)

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendCommit(): GrpcCall<SendCommitRequest, SendCommitResponse> {
            val call = real.SendCommit()
            return object : GrpcCall<SendCommitRequest, SendCommitResponse> by call {
                override suspend fun execute(request: SendCommitRequest): SendCommitResponse = when (queue.poll() ?: Fate.PASS) {
                    Fate.PASS -> call.execute(request)
                    Fate.LOST_BEFORE_SERVER -> throw IOException("request lost")
                    Fate.LOST_REPLY -> {
                        call.execute(request)
                        throw IOException("reply lost")
                    }
                    Fate.EPOCH_MOVED -> throw ClientError.Failed("epoch_moved")
                }
            }
        }
    }
}

private class SentCommits {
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

    fun adds() = sent.map { r -> r.meta?.added.orEmpty().map { it.device_id }.toSet() to r.welcomes.mapNotNull { it.to?.device_id }.toSet() }
        .filter { (added, _) -> added.isNotEmpty() }
}

// The line of one device: it goes down right after the server took a commit, before the answer is read.
private class LineAfterCommit {
    val cutAfterCommit = java.util.concurrent.atomic.AtomicBoolean(false)
    val cut = java.util.concurrent.atomic.AtomicBoolean(false)

    private fun <Q : Any, A : Any> down(call: GrpcCall<Q, A>, after: () -> Unit = {}): GrpcCall<Q, A> = object : GrpcCall<Q, A> by call {
        override suspend fun execute(request: Q): A {
            if (cut.get()) throw IOException("line down")
            return call.execute(request).also { after() }
        }
    }

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendCommit() = down(real.SendCommit()) {
            if (cutAfterCommit.compareAndSet(true, false)) {
                cut.set(true)
                throw IOException("line down")
            }
        }

        override fun SendMessage() = down(real.SendMessage())

        override fun GetLog() = down(real.GetLog())
    }
}

private suspend fun TestDevice.deviceId() = checkNotNull(awaitModel { it.me != null }.me).device

private fun roomScenario(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        block()
    } finally {
        RoomsScenarioTest.harness.stopDevices()
    }
}

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

class RoomsScenarioTest {
    @Test
    fun twoRoomsCreatedAtTheSameInstantOnOneDeviceBothExist() = roomScenario {
        val start = SystemClock.now()
        val stopped = object : CoreClock {
            override fun now() = start

            override fun monotonic() = SystemClock.monotonic()
        }
        val ann = harness.device("Ann", clock = stopped).also { it.createAccount("Ann") }

        val rooms = listOf(async { ann.createRoom("One") }, async { ann.createRoom("Two") }).awaitAll()

        assertEquals(2, rooms.toSet().size)
        assertEquals(setOf("One", "Two"), rooms.map { ann.settled(it).name.value }.toSet())
    }

    @Test
    fun anInviterOfflineAtTheRequestAnswersWhenBackAndTheJoinerSeesTheRoom() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val bob = harness.person("Bob")
        ann.stop()

        bob.join(link)
        val waiting = bob.awaitModel { m -> m.rooms.any { it.id == room && it.joining } }.rooms.single { it.id == room }

        val back = harness.device("laptop", home = ann.home)
        back.settled(room) { it.members.size == 2 }
        val joined = bob.settled(room) { !it.joining }
        assertEquals("Dinner", joined.name.value)
        assertEquals(2, joined.members.size)
        assertEquals(listOf(1), back.settled(room).invites.map { it.uses })
        assertEquals("Ann", waiting.inviter?.name?.value)
        assertEquals(back.account(), waiting.inviter?.account)
        assertEquals(waiting.inviter, joined.inviter, "the Welcome lost who invited here")
        assertNull(back.settled(room).inviter)
    }

    @Test
    fun aRoomThatStillWaitsForItsInviterCanBeLeft() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val bob = harness.person("Bob")
        ann.stop()
        bob.join(link)
        bob.awaitModel { m -> m.rooms.any { it.id == room && it.joining } }

        bob.leave(room)

        bob.noRoom(room)
        assertFailsWith<ClientError.NotFound> { bob.leave(room) }
        val back = harness.device("laptop", home = ann.home)
        back.awaitModel { m -> m.rooms.any { it.id == room && it.invites.single().uses == 1 } }
        bob.noRoom(room)
        back.settled(room) { it.members.size == 1 }
        bob.noRoom(room)
        assertEquals(1, back.identity.crypto.members(room.bytes.toByteArray()).size)
    }

    @Test
    fun aRoomLeftWhileItWaitedCanBeJoinedAgainByANewLink() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val first = ann.invite(room, maxUses = 1, ttl = TTL)
        val second = ann.invite(room, maxUses = 1, ttl = TTL)
        val bob = harness.person("Bob")
        ann.stop()
        bob.join(first)
        bob.leave(room)

        bob.join(second)

        assertTrue(bob.awaitModel { m -> m.rooms.any { it.id == room } }.rooms.single { it.id == room }.joining)
        val back = harness.device("laptop", home = ann.home)
        back.settled(room) { it.members.size == 2 }
        bob.settled(room) { !it.joining && it.members.size == 2 }
    }

    @Test
    fun aDeadLinkOpenedAfterLeavingAWaitingRoomLeavesNoMemberBehind() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val dead = ann.invite(room, maxUses = 1, ttl = TTL)
        ann.core.revokeInvite(room, ann.settled(room) { it.invites.size == 1 }.invites.single().seq)
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val bob = harness.person("Bob")
        ann.stop()
        bob.join(link)
        bob.leave(room)

        assertFailsWith<ClientError> { bob.join(dead) }

        bob.noRoom(room)
        val back = harness.device("laptop", home = ann.home)
        back.awaitModel { m -> m.rooms.any { r -> r.id == room && r.invites.any { it.uses == 1 } } }
        bob.noRoom(room)
        back.settled(room) { it.members.size == 1 }
        bob.noRoom(room)
    }

    @Test
    fun aReplayedJoinRequestAddsNobody() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 3, ttl = TTL)
        val bob = harness.person("Bob")
        bob.join(link)
        ann.settled(room) { it.members.size == 2 }

        ann.core.rooms.refresh()
        ann.core.rooms.refresh()

        assertEquals(2, ann.settled(room).members.size)
        assertEquals(1, ann.settled(room).invites.single().uses)
    }

    @Test
    fun anInviteWithTwoUsesRefusesTheThirdAccount() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 2, ttl = TTL)
        harness.person("Bob").join(link)
        harness.person("Cleo").join(link)
        val dan = harness.person("Dan")

        assertEquals(3, ann.settled(room) { it.members.size == 3 }.members.size)
        ann.core.rooms.refresh()
        assertFailsWith<ClientError.NotFound> { dan.join(link) }
        assertEquals(3, ann.settled(room).members.size)
        assertTrue(dan.core.rooms.state.value.rooms[room]?.policy == null)
    }

    @Test
    fun aMemberWhoIsNotAnAdminCannotKick() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.person("Bob")
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.settled(room) { !it.joining }

        assertFailsWith<ClientError.NotAllowed> { bob.kick(room, ann.account()) }

        assertEquals(2, ann.settled(room).members.size)
    }

    @Test
    fun aMemberWhoIsNotAnAdminInvitesAFriendIntoANewRoom() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.person("Bob")
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.settled(room) { !it.joining }
        val cleo = harness.person("Cleo")

        cleo.join(bob.invite(room, maxUses = 1, ttl = TTL))

        assertEquals(3, cleo.settled(room) { !it.joining && it.members.size == 3 }.members.size)
        assertEquals(3, ann.settled(room) { it.members.size == 3 }.members.size)
    }

    @Test
    fun aLeaveCommittedByAPlainMemberLeavesTheRoomAliveOnEveryDevice() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.person("Bob")
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.settled(room) { !it.joining }
        val cleo = harness.person("Cleo")
        cleo.join(ann.invite(room, maxUses = 1, ttl = TTL))
        cleo.settled(room) { !it.joining && it.members.size == 3 }
        ann.stop()

        bob.leave(room)

        val bobAccount = bob.account()
        val seen = cleo.settled(room) { v -> v.members.none { it.account == bobAccount } }
        assertEquals(2, seen.members.size)
        val back = harness.device("laptop", home = ann.home)
        assertEquals(2, back.settled(room) { v -> v.members.none { it.account == bobAccount } }.members.size)
        assertEquals(2, cleo.settled(room).members.size)
    }

    @Test
    fun anAccountWithTwoDevicesLeavingTheRoomDoesNotLeaveItsSiblingInTheRoom() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.person("Bob")
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.settled(room) { !it.joining }
        val phone = harness.device("Bob phone")
        phone.joinAccountOf(bob)
        phone.settled(room) { !it.joining }
        ann.settled(room) { v -> v.members.size == 2 }
        ann.stop()

        bob.leave(room)

        repeat(5) {
            bob.core.rooms.refresh()
            phone.core.rooms.refresh()
        }
        val phoneKey = phone.deviceId().bytes
        assertTrue(bob.identity.crypto.members(room.bytes.toByteArray()).none { it.key.contentEquals(phoneKey.toByteArray()) })
    }

    @Test
    fun aLeaveCutOffAfterTheOtherDeviceIsOutDoesNotBringTheRoomBackThere() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val line = LineAfterCommit()
        val laptop = harness.device("Bob laptop", wrapRoomService = line::wrap).also { it.createAccount("Bob") }
        laptop.join(ann.invite(room, maxUses = 1, ttl = TTL))
        laptop.settled(room) { !it.joining }
        val phone = harness.device("Bob phone")
        phone.joinAccountOf(laptop)
        phone.settled(room) { !it.joining }
        ann.settled(room) { v -> v.members.size == 2 }

        line.cutAfterCommit.set(true)
        assertFailsWith<ClientError> { laptop.leave(room) }
        phone.noRoom(room)
        line.cut.set(false)

        repeat(3) {
            laptop.core.rooms.refresh()
            phone.core.rooms.refresh()
            ann.core.rooms.refresh()
        }
        laptop.noRoom(room)
        phone.noRoom(room)
        ann.settled(room) { v -> v.members.size == 1 }
    }

    @Test
    fun aKickedAccountLeavesTheRoomOnItsOwnDeviceAndStaysBanned() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.person("Bob")
        bob.join(ann.invite(room, maxUses = 3, ttl = TTL))
        bob.settled(room) { !it.joining }

        ann.kick(room, bob.account())

        assertEquals(setOf(ann.account()), ann.settled(room) { it.members.size == 1 }.members.map { it.account }.toSet())
        bob.noRoom(room)
    }

    @Test
    fun everyAccountLeavingAtOnceEndsWithNoRoomOnAnyDevice() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.person("Bob")
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.settled(room) { !it.joining }

        listOf(async { ann.leave(room) }, async { bob.leave(room) }).awaitAll()
        ann.core.rooms.refresh()
        bob.core.rooms.refresh()
        ann.core.rooms.refresh()

        ann.noRoom(room)
        bob.noRoom(room)
    }

    @Test
    fun aRenameIsAPolicyChangeEveryMemberSees() = roomScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.person("Bob")
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.settled(room) { !it.joining }

        ann.setRoomName(room, "Supper")

        assertEquals("Supper", bob.settled(room) { it.name.value == "Supper" }.name.value)
        assertFailsWith<ClientError.NotAllowed> { bob.setRoomName(room, "Lunch") }
    }

    @Test
    fun aCommitWhoseRequestWasLostIsSentAgainAfterARestartAndAppliedOnce() = roomScenario {
        val fates = SendFates()
        val ann = harness.device("Ann", wrapRoomService = fates::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.person("Bob")
        val before = ann.identity.crypto.epoch(room.bytes.toByteArray())
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.settled(room) { !it.joining }
        ann.awaitWelcomeCommits(bob, room.bytes.toByteArray(), before)

        fates.arm(Fate.LOST_BEFORE_SERVER, Fate.LOST_BEFORE_SERVER)
        assertFailsWith<ClientError> { ann.setRoomName(room, "Supper") }
        ann.stop()
        val back = harness.device("laptop", home = ann.home)

        assertEquals("Supper", back.settled(room) { it.name.value == "Supper" }.name.value)
        assertEquals("Supper", bob.settled(room) { it.name.value == "Supper" }.name.value)
    }

    @Test
    fun aCommitWhoseReplyWasLostIsAppliedOnceAndTheRoomStaysUsable() = roomScenario {
        val fates = SendFates()
        val ann = harness.device("Ann", wrapRoomService = fates::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.person("Bob")
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.settled(room) { !it.joining }

        fates.arm(Fate.LOST_REPLY)
        ann.setRoomName(room, "Supper")
        ann.stop()
        val back = harness.device("laptop", home = ann.home)

        assertEquals("Supper", back.settled(room) { it.name.value == "Supper" }.name.value)
        assertEquals("Supper", bob.settled(room) { it.name.value == "Supper" }.name.value)
        back.setRoomName(room, "Lunch")
        assertEquals("Lunch", bob.settled(room) { it.name.value == "Lunch" }.name.value)
    }

    @Test
    fun aKickWhoseReplyWasLostIsNotShownAsFailedAndRemovesTheMember() = roomScenario {
        val fates = SendFates()
        val ann = harness.device("Ann", wrapRoomService = fates::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.person("Bob")
        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.settled(room) { !it.joining }
        ann.settled(room) { it.members.size == 2 }

        fates.arm(Fate.LOST_REPLY)
        ann.kick(room, bob.account())

        assertEquals(setOf(ann.account()), ann.settled(room) { it.members.size == 1 }.members.map { it.account }.toSet())
        bob.noRoom(room)
    }

    @Test
    fun aRenameThatLosesTheEpochRaceSixTimesInARowIsStillApplied() = roomScenario {
        val fates = SendFates()
        val ann = harness.device("Ann", wrapRoomService = fates::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")

        fates.arm(*Array(6) { Fate.EPOCH_MOVED })
        ann.setRoomName(room, "Lunch")

        assertEquals("Lunch", ann.settled(room) { it.name.value == "Lunch" }.name.value)
    }

    @Test
    fun anAnswerThatLosesTheEpochRaceClaimsTheJoinersKeyPackageOnce() = roomScenario {
        val fates = SendFates()
        val claims = ClaimLog()
        val ann = harness.device("Ann", wrapRoomService = fates::wrap, wrapAccountService = claims::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val bob = harness.person("Bob")
        val bobAccount = bob.account().bytes

        fates.arm(*Array(3) { Fate.EPOCH_MOVED })
        bob.join(link)

        bob.settled(room) { !it.joining }
        assertEquals(1, claims.claimed.count { it.account_id == bobAccount })
    }

    @Test
    fun aStaleAnswerToTheSentAgainCommitClearsItAndTheRoomTakesANewOne() = roomScenario {
        val fates = SendFates()
        val ann = harness.device("Ann", wrapRoomService = fates::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")

        fates.arm(Fate.LOST_BEFORE_SERVER, Fate.EPOCH_MOVED)
        ann.setRoomName(room, "Lunch")

        assertEquals("Lunch", ann.settled(room) { it.name.value == "Lunch" }.name.value)
    }

    @Test
    fun aCrashAfterAnyStorageWriteOfASentAndMergedCommitLeavesNoStagedRequestBehind() = roomScenario {
        sweepCrashPoints { index, point ->
            val ann = harness.device("Ann $index", afterMlsWrite = point.hook).also { it.createAccount("Ann $index") }
            val room = ann.createRoom("Dinner")
            val renamed = point.during { runCatching { ann.setRoomName(room, "Lunch $index") } }
            check(point.crashed || renamed.isSuccess) { "$point: $renamed" }
            ann.kill()

            val back = harness.device("Ann again $index", home = ann.home)
            back.settled(room)
            val staged = back.core.stores.mls.row("pending", room.bytes) != null
            val pending = back.identity.crypto.commitTag(room.bytes.toByteArray()) != null
            assertEquals(pending, staged, "$point: staged request iff pending commit")
            back.setRoomName(room, "Supper $index")
            assertEquals("Supper $index", back.settled(room) { it.name.value == "Supper $index" }.name.value, "$point")
        }
    }

    @Test
    fun aMalformedOrForeignLinkIsAnInvalidCode() = roomScenario {
        val ann = harness.person("Ann")

        assertFailsWith<ClientError.InvalidCode> { ann.previewInvite("https://example.test/join#not-a-link") }
        assertFailsWith<ClientError.InvalidCode> { ann.join("nonsense") }
    }

    @Test
    fun aJoinRequestWithAnUnusableKeyPackageDoesNotKeepTheNextRequestUnanswered() = roomScenario {
        val spoiled = java.util.concurrent.atomic.AtomicReference<ByteString?>(null)
        val ann = harness.device("Ann", wrapAccountService = { real ->
            object : AccountServiceClient by real {
                override fun ClaimKeyPackages(): GrpcCall<ClaimKeyPackagesRequest, ClaimKeyPackagesResponse> {
                    val call = real.ClaimKeyPackages()
                    return object : GrpcCall<ClaimKeyPackagesRequest, ClaimKeyPackagesResponse> by call {
                        override suspend fun execute(request: ClaimKeyPackagesRequest): ClaimKeyPackagesResponse {
                            val response = call.execute(request)
                            if (request.account_id != spoiled.get()) return response
                            return response.copy(key_packages = response.key_packages.map { it.copy(key_package = ByteString.of(1, 2, 3)) })
                        }
                    }
                }
            }
        }).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 2, ttl = TTL)
        val bob = harness.person("Bob")
        val cleo = harness.person("Cleo")
        val cleoAccount = cleo.account()
        spoiled.set(bob.account().bytes)

        bob.join(link)
        cleo.join(link)

        val members = ann.settled(room) { m -> m.members.any { it.account == cleoAccount } }.members.map { it.account }.toSet()
        assertEquals(setOf(ann.account(), cleoAccount), members)
    }

    @Test
    fun aCommitAddingAJoinersTwoDevicesSendsAWelcomeToEach() = roomScenario {
        val commits = SentCommits()
        val ann = harness.device("Ann", wrapRoomService = commits::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.device("Bob", wrapRoomService = commits::wrap).also { it.createAccount("Bob") }
        val bobLaptop = harness.device("Bob laptop", wrapRoomService = commits::wrap)
        bobLaptop.joinAccountOf(bob)
        val bobDevices = setOf(bob.deviceId().bytes, bobLaptop.deviceId().bytes)

        bob.join(ann.invite(room, maxUses = 1, ttl = TTL))
        bob.settled(room) { !it.joining }
        bobLaptop.settled(room) { !it.joining }

        assertEquals(bobDevices, commits.adds().flatMap { it.first }.toSet() intersect bobDevices)
        commits.adds().forEach { (added, welcomed) -> assertEquals(added, welcomed) }
    }

    @Test
    fun aCommitAddingAnOwnNewDeviceToARoomSendsItAWelcome() = roomScenario {
        val commits = SentCommits()
        val phone = harness.device("phone", wrapRoomService = commits::wrap).also { it.createAccount("Ann") }
        val room = phone.createRoom("Home")
        val laptop = harness.device("laptop")

        laptop.joinAccountOf(phone)
        laptop.settled(room) { !it.joining }

        assertTrue(commits.adds().any { (added, _) -> laptop.deviceId().bytes in added })
        commits.adds().forEach { (added, welcomed) -> assertEquals(added, welcomed) }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
