package app.fresence.client.rooms

import app.fresence.client.FaultInjector
import app.fresence.client.Hold
import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.awaitWelcomeCommits
import app.fresence.client.crypto.MlsStateLost
import app.fresence.client.scenario
import app.fresence.client.sweepSampledCrashPoints
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import app.fresence.model.RoomView
import com.squareup.wire.GrpcCall
import fresence.content.v1.Card
import fresence.rooms.v1.RevokeInviteRequest
import fresence.rooms.v1.RevokeInviteResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private val TTL = 1.days

private fun edgeScenario(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        block()
    } finally {
        RoomsEdgeScenarioTest.faults.clear()
        RoomsEdgeScenarioTest.harness.stopDevices()
    }
}

private suspend fun NextHarness.person(name: String, wrap: (RoomServiceClient) -> RoomServiceClient = { it }): TestDevice =
    device(name, wrapRoomService = wrap).also { it.createAccount(name) }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.settled(id: RoomId, predicate: (RoomView) -> Boolean = { true }): RoomView {
    core.rooms.refresh()
    return awaitModel { m -> m.rooms.any { it.id == id && predicate(it) } }.rooms.single { it.id == id }
}

private suspend fun TestDevice.noRoom(id: RoomId) {
    core.rooms.refresh()
    awaitModel { m -> m.rooms.none { it.id == id } }
}

private suspend fun NextHarness.joined(host: TestDevice, name: String, room: RoomId, wrap: (RoomServiceClient) -> RoomServiceClient = { it }): TestDevice {
    val guest = person(name, wrap)
    val before = host.identity.crypto.epoch(room.bytes.toByteArray())
    guest.join(host.invite(room, maxUses = 1, ttl = TTL))
    guest.settled(room) { !it.joining }
    host.awaitWelcomeCommits(guest, room.bytes.toByteArray(), before)
    return guest
}

private class Trace {
    val drop = AtomicBoolean()
    val held = CopyOnWriteArrayList<SendCommitRequest>()
    lateinit var real: RoomServiceClient

    fun wrap(client: RoomServiceClient): RoomServiceClient {
        real = client
        return object : RoomServiceClient by client {
            override fun SendCommit(): GrpcCall<SendCommitRequest, SendCommitResponse> {
                val call = client.SendCommit()
                return object : GrpcCall<SendCommitRequest, SendCommitResponse> by call {
                    override suspend fun execute(request: SendCommitRequest): SendCommitResponse {
                        if (drop.get()) {
                            held.add(request)
                            throw IOException("no answer")
                        }
                        return call.execute(request)
                    }
                }
            }
        }
    }
}

private class Unreachable {
    val down = AtomicBoolean()

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> = failing(client.SendMessage())
    }

    private fun <Q : Any, R : Any> failing(call: GrpcCall<Q, R>): GrpcCall<Q, R> = object : GrpcCall<Q, R> by call {
        override suspend fun execute(request: Q): R = if (down.get()) throw IOException("no answer") else call.execute(request)
    }
}

// A PrivateMessage keeps content_type in the clear, after version, wire format, a short group_id and the epoch.
internal fun SendMessageRequest.carriesProposal() = message[5 + message[4] + Long.SIZE_BYTES].toInt() == 2

private class LostReply {
    val next = AtomicBoolean()
    val proposals = AtomicInteger()

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = client.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    val answer = call.execute(request)
                    if (!request.carriesProposal()) return answer
                    proposals.incrementAndGet()
                    if (next.getAndSet(false)) throw IOException("reply lost")
                    return answer
                }
            }
        }
    }
}

class RoomsEdgeScenarioTest {
    @Test
    fun aLeaveProposedOfflineIsSentAgainAfterReconnect() = edgeScenario {
        val server = Unreachable()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room, server::wrap)
        server.down.set(true)
        assertFailsWith<ClientError.Offline> { bob.core.rooms.leave(room) }

        server.down.set(false)
        bob.core.rooms.refresh()

        ann.settled(room) { it.members.size == 1 }
        bob.noRoom(room)
    }

    // Ann is away for both sends, so one commit meets two Remove proposals of one leaf.
    @Test
    fun aLeaveWhoseSendReplyIsLostStillEndsForEveryone() = edgeScenario {
        val server = LostReply()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room, server::wrap)
        ann.kill()
        server.next.set(true)
        assertFailsWith<ClientError.Offline> { bob.core.rooms.leave(room) }
        bob.core.rooms.refresh()
        assertEquals(2, server.proposals.get())

        val back = harness.device("Ann again", home = ann.home)

        back.settled(room) { it.members.size == 1 }
        bob.noRoom(room)
        assertEquals(emptyList(), back.log.fields("error:room_broken"))
        assertEquals(emptyList(), back.log.fields("warn:rooms_group_failed"))
    }

    @Test
    fun aLeaveWhoseProposalIsNotSentShowsTheRoomLeaving() = edgeScenario {
        val server = Unreachable()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room, server::wrap)

        server.down.set(true)
        assertFailsWith<ClientError.Offline> { bob.core.rooms.leave(room) }

        assertTrue(bob.core.rooms.state.value.rooms.getValue(room).leaving)
    }

    @Test
    fun backRightAfterLeavingARoomStillLeavesIt() = edgeScenario {
        val hold = Hold()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room) { real ->
            object : RoomServiceClient by real {
                override fun GetLog() = hold.on(real.GetLog())
            }
        }

        hold.cancelCaller { bob.leave(room) }

        bob.noRoom(room)
        ann.settled(room) { it.members.size == 1 }
    }

    @Test
    fun aLeaveTheKickOvertookStillLeavesTheRoom() = edgeScenario {
        val hold = Hold()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room) { real ->
            object : RoomServiceClient by real {
                override fun SendMessage() = hold.on(real.SendMessage())
            }
        }
        val member = bob.account()
        ann.awaitModel { it.cards[room]?.get(member) != null }

        hold.overtake({ bob.leave(room) }) { ann.kick(room, member) }

        bob.noRoom(room)
        ann.settled(room) { it.members.size == 1 }
    }

    @Test
    fun aLeaveOfAnAccountWithTwoDevicesTheKickOvertookStillLeavesTheRoom() = edgeScenario {
        val hold = Hold()
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room) { real ->
            object : RoomServiceClient by real {
                override fun SendCommit() = hold.on(real.SendCommit())
            }
        }
        val phone = harness.device("Bob phone")
        phone.joinAccountOf(bob)
        phone.settled(room) { !it.joining && it.broken == null }
        val member = bob.account()

        hold.overtake({ bob.leave(room) }) { ann.kick(room, member) }

        bob.noRoom(room)
        phone.noRoom(room)
        ann.settled(room) { it.members.size == 1 }
    }

    @Test
    fun backRightAfterRemovingAMemberStillRemovesThem() = edgeScenario {
        val hold = Hold()
        val ann = harness.person("Ann") { real ->
            object : RoomServiceClient by real {
                override fun GetLog() = hold.on(real.GetLog())
            }
        }
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val member = bob.account()

        hold.cancelCaller { ann.kick(room, member) }

        ann.settled(room) { it.members.size == 1 }
        bob.noRoom(room)
    }

    @Test
    fun backRightAfterRevokingAnInviteStillRevokesItOnTheServer() = edgeScenario {
        val hold = Hold()
        val ann = harness.person("Ann") { real ->
            object : RoomServiceClient by real {
                override fun RevokeInvite() = hold.on(real.RevokeInvite())
            }
        }
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val invite = ann.settled(room) { it.invites.size == 1 }.invites.single().seq

        hold.cancelCaller { ann.revokeInvite(room, invite) }

        ann.settled(room) { r -> r.invites.all { it.revoked } }
        val bob = harness.person("Bob")
        assertFailsWith<ClientError.NotFound> { bob.join(link) }
    }

    @Test
    fun anInviteRevokedOfflineStaysLiveInTheList() = edgeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        ann.invite(room, maxUses = 1, ttl = TTL)
        val invite = ann.settled(room) { it.invites.size == 1 }.invites.single().seq

        harness.setOffline(true)
        try {
            assertFailsWith<ClientError.Offline> { ann.core.revokeInvite(room, invite) }
        } finally {
            harness.setOffline(false)
        }

        ann.invite(room, maxUses = 1, ttl = TTL)
        val listed = ann.settled(room) { it.invites.size == 2 }.invites
        assertFalse(listed.single { it.seq == invite }.revoked)
    }

    @Test
    fun revokingAgainAfterALostReplyMarksTheInviteRevoked() = edgeScenario {
        val lose = AtomicBoolean(true)
        val ann = harness.person("Ann") { real ->
            object : RoomServiceClient by real {
                override fun RevokeInvite(): GrpcCall<RevokeInviteRequest, RevokeInviteResponse> {
                    val call = real.RevokeInvite()
                    return object : GrpcCall<RevokeInviteRequest, RevokeInviteResponse> by call {
                        override suspend fun execute(request: RevokeInviteRequest): RevokeInviteResponse {
                            val answer = call.execute(request)
                            if (lose.getAndSet(false)) throw IOException("reply lost")
                            return answer
                        }
                    }
                }
            }
        }
        val room = ann.createRoom("Dinner")
        ann.invite(room, maxUses = 1, ttl = TTL)
        val invite = ann.settled(room) { it.invites.size == 1 }.invites.single().seq
        assertFailsWith<ClientError.Offline> { ann.core.revokeInvite(room, invite) }

        ann.core.revokeInvite(room, invite)

        ann.settled(room) { r -> r.invites.all { it.revoked } }
    }

    @Test
    fun aLostMlsStateInASectionKeepsTheOriginalException() = edgeScenario {
        val failing = AtomicBoolean()
        val ann = harness.device("Ann", afterMlsWrite = { if (failing.get()) error("disk full") }).also { it.createAccount("Ann") }
        ann.createRoom("Dinner")
        (harness.pace as TestPace).held {
            failing.set(true)
            repeat(2) {
                val lost = assertFailsWith<MlsStateLost> { ann.core.rooms.create("Supper") }
                assertTrue(generateSequence<Throwable>(lost) { it.cause }.any { it.message == "disk full" })
            }
            assertFailsWith<ClientError.NotFound> { ann.core.rooms.leave(RoomId(ByteArray(32).toByteString())) }
            failing.set(false)
        }
    }

    @Test
    fun aCrashAtAnyWriteOfCreatingARoomLeavesNoRoomWithoutItsState() = edgeScenario {
        val writesLeft = AtomicInteger(Int.MAX_VALUE)
        val hook = { if (writesLeft.decrementAndGet() == 0) error("crash") }
        var write = 0
        do {
            write++
            val ann = harness.device("Cara $write", afterMlsWrite = hook).also { it.createAccount("Cara $write") }
            writesLeft.set(write)
            runCatching { ann.createRoom("Dinner") }
            val crashed = writesLeft.getAndSet(Int.MAX_VALUE) <= 0
            ann.kill()

            harness.setOffline(true)
            try {
                val back = harness.device("Cara again $write", home = ann.home)
                back.core.rooms.loaded.first { it }
                for (id in back.core.rooms.state.value.rooms.keys) {
                    assertNotNull(back.identity.crypto.cursor(id.bytes.toByteArray()), "write $write: a listed room has no state")
                }
                back.kill()
            } finally {
                harness.setOffline(false)
            }
        } while (crashed)
        assertTrue(write > 1, "creating a room writes to the store")
    }

    @Test
    fun aCrashAtAnEvenWriteAroundTheDsAcceptanceOfAJoinAnswerCountsOneUseAddsOneLeafAndRedoesTheIntent() = crashAroundAJoinAnswer(share = 0)

    @Test
    fun aCrashAtAnOddWriteAroundTheDsAcceptanceOfAJoinAnswerCountsOneUseAddsOneLeafAndRedoesTheIntent() = crashAroundAJoinAnswer(share = 1)

    private fun crashAroundAJoinAnswer(share: Int) = edgeScenario {
        sweepSampledCrashPoints(atOnce = 3, share = share, shares = 2) { index, point ->
            val ann = harness.device("Ann $index", afterMlsWrite = point.hook).also { it.createAccount("Ann $index") }
            val room = ann.createRoom("Dinner")
            val link = ann.invite(room, maxUses = 2, ttl = TTL)
            val bob = harness.person("Bob $index")
            val group = room.bytes.toByteArray()

            val answered = point.during {
                bob.join(link)
                ann.awaitPasses(
                    pass = {
                        runCatching { ann.core.rooms.refresh() }
                        runCatching { bob.core.rooms.refresh() }
                    },
                    probe = { point.crashed || bob.model.value.rooms.any { it.id == room && !it.joining } },
                    done = { it },
                )
            }
            check(answered) { "$point: the join answer never ran" }
            ann.kill()

            val back = harness.device("Ann again $index", home = ann.home)
            bob.settled(room) { !it.joining }
            back.settled(room) { it.members.size == 2 }
            val bobKeys = back.identity.crypto.members(group).count { it.account.toByteString() == bob.account().bytes }
            assertEquals(1, bobKeys, "$point: one Add of the joiner")
            assertEquals(2, bob.settled(room).members.size)

            val cy = harness.person("Cy $index")
            cy.join(link)
            cy.settled(room) { !it.joining }
            assertEquals(3, cy.settled(room).members.size, "$point: the invite use of Bob was counted once")
            val dee = harness.person("Dee $index")
            back.core.rooms.refresh()
            assertFailsWith<ClientError.NotFound> { dee.join(link) }
            repeat(3) { back.core.rooms.refresh() }
            assertEquals(3, back.settled(room).members.size, "$point: the link is spent after two uses")
            listOf(back, bob, cy, dee).forEach { it.stop() }
        }
    }

    @Test
    fun aSimultaneousLeaveRevocationKickAndDuplicateRemovalEndInOneStateOnEveryDevice() = edgeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val phone = harness.device("Bob phone")
        phone.joinAccountOf(bob)
        phone.settled(room) { !it.joining && it.broken == null }
        val cy = harness.joined(ann, "Cy", room)
        val dee = harness.joined(ann, "Dee", room)
        val eve = harness.joined(ann, "Eve", room)
        val phoneDevice = checkNotNull(phone.awaitModel { it.me != null }.me).device
        val cyAccount = cy.account()
        val deeAccount = dee.account()
        val group = room.bytes.toByteArray()

        listOf(
            async { cy.leave(room) },
            async { bob.revokeDevice(phoneDevice) },
            async { ann.kick(room, deeAccount) },
            async { runCatching { ann.kick(room, cyAccount) } },
        ).awaitAll()
        repeat(3) { listOf(ann, bob, eve).forEach { runCatching { it.core.rooms.refresh() } } }

        val settled = listOf(ann, bob, eve).map { it.settled(room) { v -> v.members.size == 3 } }
        settled.forEach { assertNull(it.broken) }
        cy.noRoom(room)
        dee.noRoom(room)
        val epoch = ann.identity.crypto.epoch(group)
        val leaves = ann.identity.crypto.members(group).map { it.key.toByteString() }
        assertEquals(3, leaves.size, "each leaf is removed once")
        for (d in listOf(bob, eve)) {
            assertEquals(epoch, d.identity.crypto.epoch(group))
            assertEquals(leaves.toSet(), d.identity.crypto.members(group).map { it.key.toByteString() }.toSet())
        }
    }

    @Test
    fun aLeaveKeepsWhatItsOwnCatchUpWroteToTheRoomRow() = edgeScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        bob.kill()
        harness.joined(ann, "Cy", room)
        ann.core.rooms.refresh()

        val back = harness.device("Bob again", start = false, home = bob.home)
        back.identity.start()
        back.rooms.leave(room)

        val left = back.rooms.state.value.rooms.getValue(room)
        assertTrue(left.leaving)
        assertEquals(ann.rooms.state.value.rooms.getValue(room).lastAddSeq, left.lastAddSeq)
    }

    @Test
    fun aCardWrittenAfterALeaveProposalIsSentOnlyOnceThePendingProposalIsCommitted() = edgeScenario {
        val trace = Trace()
        val ann = harness.person("Ann", trace::wrap)
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val cy = harness.joined(ann, "Cy", room)
        val annAccount = ann.account()
        val group = room.bytes.toByteArray()
        val before = ann.identity.crypto.epoch(group)

        cy.leave(room)
        ann.editAccount(null) { it.copy(main_card = (it.main_card ?: Card()).copy(name = "Renamed")) }

        bob.awaitModel(30.seconds) { m -> m.cards[room]?.get(annAccount)?.card?.name == "Renamed" }
        assertEquals(2, bob.settled(room) { it.members.size == 2 }.members.size)
        cy.noRoom(room)
        assertEquals(emptyList(), ann.log.fields("error:content_write_wedged"))
        assertTrue(ann.identity.crypto.epoch(group) > before)
        assertEquals(emptyList(), ann.log.fields("error:content_write_refused"))
    }

    @Test
    fun aKickWithNoAnswerIsNotDoneUntilTheSameBytesAreStoredAndALateCopyOfItChangesNothing() = edgeScenario {
        val trace = Trace()
        val ann = harness.person("Ann", trace::wrap)
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val bobAccount = bob.account()
        val annAccount = ann.account()
        val group = room.bytes.toByteArray()
        val before = ann.identity.crypto.epoch(group)

        trace.drop.set(true)
        assertTrue(runCatching { ann.kick(room, bobAccount) }.isFailure)
        assertEquals(before, ann.identity.crypto.epoch(group))
        assertEquals(2, bob.settled(room).members.size)
        assertTrue(trace.held.isNotEmpty())

        trace.drop.set(false)
        val kicked = trace.held.first()
        assertEquals(setOf(annAccount), ann.settled(room) { it.members.size == 1 }.members.map { it.account }.toSet())
        bob.noRoom(room)
        assertEquals(before + 1UL, ann.identity.crypto.epoch(group))

        assertEquals(before, kicked.epoch.toULong())
        trace.real.SendCommit().execute(kicked)
        ann.setRoomName(room, "After")
        assertEquals("After", ann.settled(room) { it.name.value == "After" }.name.value)
        assertEquals(setOf(annAccount), ann.settled(room).members.map { it.account }.toSet())
        assertEquals(emptyList(), ann.log.fields("error:room_broken"))
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
        val faults = FaultInjector(harness)
    }
}
