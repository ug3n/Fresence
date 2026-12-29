package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.rpc.REASON_DEVICE_REMOVED
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.JoinResult
import app.fresence.model.PendingKind
import app.fresence.model.RoomId
import app.fresence.model.parseInviteLink
import com.squareup.wire.GrpcCall
import fresence.local.v1.AskedRow
import fresence.local.v1.InviteRow
import fresence.rooms.v1.AckWelcomesRequest
import fresence.rooms.v1.AckWelcomesResponse
import fresence.rooms.v1.GetLogRequest
import fresence.rooms.v1.GetLogResponse
import fresence.rooms.v1.GetWelcomesRequest
import fresence.rooms.v1.GetWelcomesResponse
import fresence.rooms.v1.ListJoinRequestsRequest
import fresence.rooms.v1.ListJoinRequestsResponse
import fresence.rooms.v1.RequestJoinRequest
import fresence.rooms.v1.RequestJoinResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CoroutineName
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okio.ByteString
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.test.fail
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private val TTL = 1.days
private val WITHIN = 60.seconds
private val LEAVE = CoroutineName("leave")

private enum class LinkFate { ANSWERED, ANSWER_LOST, LOST, LATE, STORED_BUT_REFUSED }

private class Links {
    private val fates = ConcurrentHashMap<ByteString, LinkFate>()
    private val late = ConcurrentHashMap<ByteString, Pair<RoomServiceClient, RequestJoinRequest>>()

    suspend fun deliver(link: String) {
        val (client, request) = checkNotNull(late[parseInviteLink(link).invite_id])
        client.RequestJoin().execute(request)
    }

    fun set(link: String, fate: LinkFate) {
        fates[parseInviteLink(link).invite_id] = fate
    }

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun RequestJoin(): GrpcCall<RequestJoinRequest, RequestJoinResponse> {
            val call = client.RequestJoin()
            return object : GrpcCall<RequestJoinRequest, RequestJoinResponse> by call {
                override suspend fun execute(request: RequestJoinRequest): RequestJoinResponse = when (fates[request.invite_id]) {
                    null, LinkFate.ANSWERED -> call.execute(request)
                    LinkFate.LOST -> throw IOException("link lost")
                    LinkFate.LATE -> {
                        late[request.invite_id] = client to request
                        throw IOException("link lost")
                    }
                    LinkFate.ANSWER_LOST -> {
                        fates[request.invite_id] = LinkFate.LOST
                        call.execute(request)
                        throw IOException("link lost")
                    }
                    LinkFate.STORED_BUT_REFUSED -> {
                        call.execute(request)
                        throw ClientError.NotFound("invite_not_found")
                    }
                }
            }
        }
    }
}

private class Door {
    val shut = AtomicBoolean()

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun ListJoinRequests(): GrpcCall<ListJoinRequestsRequest, ListJoinRequestsResponse> {
            val call = client.ListJoinRequests()
            return object : GrpcCall<ListJoinRequestsRequest, ListJoinRequestsResponse> by call {
                override suspend fun execute(request: ListJoinRequestsRequest): ListJoinRequestsResponse =
                    if (shut.get()) ListJoinRequestsResponse() else call.execute(request)
            }
        }
    }
}

private enum class LogFate { UNREAD, READ_BY_LEAVE, READ_BY_LEAVE_LATE, EXPIRED, REMOVED }

private class Mail {
    val shut = AtomicBoolean()
    val ackLost = AtomicBoolean()
    val logs = ConcurrentHashMap<ByteString, LogFate>()
    val sendDown = AtomicBoolean()
    private lateinit var server: RoomServiceClient

    fun wrap(client: RoomServiceClient): RoomServiceClient {
        server = client
        return object : RoomServiceClient by client {
            override fun GetLog(): GrpcCall<GetLogRequest, GetLogResponse> {
                val call = client.GetLog()
                return object : GrpcCall<GetLogRequest, GetLogResponse> by call {
                    override suspend fun execute(request: GetLogRequest): GetLogResponse = when (logs[request.group_id]) {
                        null -> call.execute(request)
                        LogFate.UNREAD -> throw IOException("log unread")
                        LogFate.READ_BY_LEAVE -> if (leaving()) call.execute(request) else throw IOException("log unread")
                        LogFate.READ_BY_LEAVE_LATE -> {
                            if (!leaving()) throw IOException("log unread")
                            logs[request.group_id] = LogFate.READ_BY_LEAVE
                            GetLogResponse(head_seq = request.after_seq)
                        }
                        LogFate.EXPIRED -> call.execute(request).copy(entries = emptyList(), expired_seq = Long.MAX_VALUE)
                        LogFate.REMOVED -> throw ClientError.NotAllowed(REASON_DEVICE_REMOVED)
                    }
                }
            }

            override fun AckWelcomes(): GrpcCall<AckWelcomesRequest, AckWelcomesResponse> {
                val call = client.AckWelcomes()
                return object : GrpcCall<AckWelcomesRequest, AckWelcomesResponse> by call {
                    override suspend fun execute(request: AckWelcomesRequest): AckWelcomesResponse =
                        if (ackLost.get()) throw IOException("ack lost") else call.execute(request)
                }
            }

            override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
                val call = client.SendMessage()
                return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                    override suspend fun execute(request: SendMessageRequest): SendMessageResponse =
                        if (sendDown.get() && request.carriesProposal()) throw IOException("proposal unsent") else call.execute(request)
                }
            }

            override fun GetWelcomes(): GrpcCall<GetWelcomesRequest, GetWelcomesResponse> {
                val call = client.GetWelcomes()
                return object : GrpcCall<GetWelcomesRequest, GetWelcomesResponse> by call {
                    override suspend fun execute(request: GetWelcomesRequest): GetWelcomesResponse =
                        if (shut.get()) GetWelcomesResponse() else call.execute(request)
                }
            }
        }
    }

    private suspend fun leaving() = currentCoroutineContext()[CoroutineName] == LEAVE

    suspend fun waiting() = server.GetWelcomes().execute(GetWelcomesRequest()).welcomes.size
}

private class TwoLinks(
    val ann: TestDevice,
    val cat: TestDevice,
    val bob: TestDevice,
    val room: RoomId,
    val first: String,
    val second: String,
    val links: Links,
    val mail: Mail,
    private val door: Door,
) {
    suspend fun linkBobsSecondDevice(): TestDevice = JoinSecondLinkScenarioTest.harness.device("Bob's laptop").also {
        it.joinAccountOf(bob)
        it.inRoom(room)
    }

    suspend fun welcomeLateWhileOutside() {
        mail.shut.set(true)
        admitLate(cat)
        awaitMail(1)
        annSeesMembers(3)
    }

    suspend fun replaceTheLeafOfBobUnread() {
        askSecondLate()
        admit()
        bobIsIn(ann)
        mail.logs[room.bytes] = LogFate.UNREAD
        mail.shut.set(true)
        admitLate(cat)
        awaitMail(1)
    }

    // No other pass reads the log first, which would take the room off the list before the leave starts.
    suspend fun leaveReadingTheLogItself(lateRead: Boolean = false) {
        mail.logs[room.bytes] = if (lateRead) LogFate.READ_BY_LEAVE_LATE else LogFate.READ_BY_LEAVE
        try {
            withContext(LEAVE) { bob.rooms.leave(room) }
        } finally {
            mail.logs.remove(room.bytes)
        }
    }

    suspend fun bobIsOutWithNoWelcomeLeft() {
        bobSeesTheRoomGone()
        annSeesMembers(2)
        assertEquals(0, mail.waiting())
    }

    suspend fun bobStaysOut() {
        annSeesMembers(2)
        assertFalse(room in bob.rooms.state.value.rooms)
        assertEquals(emptyList(), bob.log.causes("warn:rooms_welcome_refused"))
    }

    suspend fun breakTheRoomOfBob() {
        mail.logs[room.bytes] = LogFate.EXPIRED
        bob.core.rooms.refresh()
        bob.awaitModel("Bob sees the room broken", WITHIN) { m -> m.rooms.any { it.id == room && it.broken != null } }
        mail.logs.remove(room.bytes)
    }

    suspend fun theLateWelcomeIsRefused() {
        welcomeLateWhileOutside()
        takeWelcomes()
        bob.log.awaitCount(1, "warn:rooms_welcome_refused", timeout = WITHIN)
        assertTrue(entry().broken != null)
    }

    suspend fun bobSeesTheRoomGone() {
        bob.core.rooms.refresh()
        bob.awaitModel("Bob sees the room gone", WITHIN) { m -> m.rooms.none { it.id == room } }
    }

    suspend fun askSecondLate() {
        links.set(second, LinkFate.LATE)
        bob.join(first)
        bob.join(second)
    }

    suspend fun admitLate(inviter: TestDevice) {
        links.deliver(second)
        inviter.core.rooms.refresh()
    }

    suspend fun awaitMail(count: Int) {
        val waiting = bob.awaitPasses(WITHIN, pass = {}, probe = { mail.waiting() }, done = { it >= count })
        assertTrue(waiting >= count, "$waiting Welcomes wait for Bob, expected $count")
    }

    suspend fun takeWelcomes() {
        mail.shut.set(false)
        bob.core.rooms.refresh()
    }

    suspend fun bobIsIn(inviter: TestDevice) {
        assertBobJoinsThrough(inviter)
        bob.awaitModel("no join queued", WITHIN) { m -> m.pending.none { it.kind == PendingKind.Join } }
    }

    suspend fun annSeesMembers(count: Int) {
        ann.core.rooms.refresh()
        ann.awaitModel("Ann sees $count members", WITHIN) { m -> m.rooms.single { it.id == room }.members.size == count }
    }

    suspend fun admit() {
        door.shut.set(false)
        ann.core.rooms.refresh()
        bob.core.rooms.refresh()
    }

    suspend fun revokeFirst() {
        val made = ann.awaitModel { m -> m.rooms.single { it.id == room }.invites.isNotEmpty() }
        ann.core.revokeInvite(room, made.rooms.single { it.id == room }.invites.maxBy { it.seq.value }.seq)
        bob.core.rooms.refresh()
    }

    fun entry(): RoomEntry = checkNotNull(bob.rooms.state.value.rooms[room]) { "Bob has no row of the room" }

    suspend fun assertBobJoinsThrough(inviter: TestDevice) = coroutineScope {
        val expected = inviter.account()
        val refusal = launch {
            bob.log.awaitCount(1, "warn:rooms_welcome_refused", timeout = WITHIN)
            fail(refusedWhy())
        }
        withTimeout(WITHIN) {
            bob.rooms.state.first { state -> state.rooms[room]?.let { it.refused || !it.joining && it.inviter?.account == expected } == true }
        }
        refusal.cancel()
        assertFalse(entry().refused, refusedWhy())
    }

    private fun refusedWhy() = "Bob refused a Welcome: ${bob.log.causes("warn:rooms_welcome_refused")}"
}

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.inRoom(room: RoomId) = awaitModel("joined", WITHIN) { m -> m.rooms.any { it.id == room && !it.joining } }

// A modified inviter: an honest one refuses to admit by a link made before the kick.
private fun TestDevice.forgetInviteAge() {
    val store = core.stores.mls
    for ((id, row) in store.rows(INVITE)) {
        store.putRow(INVITE, id, InviteRow.ADAPTER.encodeByteString(InviteRow.ADAPTER.decode(row).copy(epoch = Long.MAX_VALUE)))
    }
}

private fun TestDevice.asksEnded(room: RoomId): List<Boolean> =
    AskedRow.ADAPTER.decode(checkNotNull(core.stores.mls.row("asked", room.bytes))).inviters.map { it.ended }

private suspend fun person(name: String, wrap: (RoomServiceClient) -> RoomServiceClient = { it }): TestDevice =
    JoinSecondLinkScenarioTest.harness.device(name, wrapRoomService = wrap).also { it.createAccount(name) }

private suspend fun twoLinks(catRole: Role = Role.ADMIN): TwoLinks {
    val door = Door()
    val links = Links()
    val mail = Mail()
    val ann = person("Ann", door::wrap)
    val room = ann.createRoom("Flat")
    val cat = person("Cat")
    cat.join(ann.invite(room, maxUses = 1, ttl = TTL))
    cat.inRoom(room)
    ann.core.rooms.refresh()
    if (catRole != Role.MEMBER) ann.rooms.setRole(room, cat.account(), catRole)
    cat.awaitModel("Cat may invite", WITHIN) { m -> m.rooms.any { it.id == room && it.mayInvite } }
    val first = ann.invite(room, maxUses = 1, ttl = TTL)
    val second = cat.invite(room, maxUses = 1, ttl = TTL)
    door.shut.set(true)
    val bob = person("Bob") { mail.wrap(links.wrap(it)) }
    return TwoLinks(ann, cat, bob, room, first, second, links, mail, door)
}

private fun secondLink(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        coroutineScope { block() }
    } finally {
        JoinSecondLinkScenarioTest.harness.stopDevices()
    }
}

// The rules of the record of asks are in AskedInvitersTest; here only what the order of requests, Welcomes and log reads decides.
class JoinSecondLinkScenarioTest {
    @Test
    fun aRevokedFirstLinkStillResentDoesNotLeaveTheSecondWaiting() = secondLink {
        val two = twoLinks()
        two.links.set(two.first, LinkFate.ANSWER_LOST)
        two.links.set(two.second, LinkFate.LOST)
        two.bob.join(two.first)
        two.bob.join(two.second)
        two.revokeFirst()

        two.links.set(two.first, LinkFate.ANSWERED)
        two.links.set(two.second, LinkFate.ANSWERED)

        two.bob.inRoom(two.room)
        two.assertBobJoinsThrough(two.cat)
    }

    @Test
    fun theFirstInviterAdmitsAfterAnAnsweredLinkAndASecondOneLost() = secondLink {
        val two = twoLinks()
        two.bob.join(two.first)
        two.links.set(two.second, LinkFate.LOST)
        two.bob.join(two.second)

        two.admit()

        two.assertBobJoinsThrough(two.ann)
    }

    @Test
    fun aCancelledFirstInvitersWelcomeDoesNotEndTheJoinOfTheSecondLink() = secondLink {
        val two = twoLinks()
        two.mail.shut.set(true)
        two.links.set(two.first, LinkFate.ANSWER_LOST)
        two.links.set(two.second, LinkFate.LOST)
        two.bob.join(two.first)
        two.bob.cancelJoin(two.first)
        two.bob.join(two.second)
        two.admit()
        two.awaitMail(1)
        two.annSeesMembers(3)

        two.takeWelcomes()

        two.annSeesMembers(2)
        assertTrue(two.entry().joining)
        two.links.set(two.second, LinkFate.ANSWERED)
        two.bob.join(two.second)
        two.cat.core.rooms.refresh()
        two.bobIsIn(two.cat)
    }

    // Cat is no admin and sees the leaf of the cancelled join, which leaves only once Bob reads its Welcome.
    @Test
    fun aCancelledJoinsUnreadWelcomeDoesNotGetTheSecondLinkRefused() = secondLink {
        val two = twoLinks(catRole = Role.MEMBER)
        two.mail.shut.set(true)
        two.links.set(two.first, LinkFate.ANSWER_LOST)
        two.bob.join(two.first)
        two.bob.cancelJoin(two.first)
        two.admit()
        two.awaitMail(1)
        two.annSeesMembers(3)

        two.bob.join(two.second)
        two.cat.core.rooms.refresh()
        two.takeWelcomes()
        two.annSeesMembers(2)
        two.cat.core.rooms.refresh()

        two.bobIsIn(two.cat)
        two.annSeesMembers(3)
    }

    @Test
    fun aBrokenRoomAskedForAgainAfterACancelledJoinIsNotRefusedForTheLeafOfThatJoin() = secondLink {
        val two = twoLinks(catRole = Role.MEMBER)
        two.bob.join(two.first)
        two.admit()
        two.bobIsIn(two.ann)
        two.annSeesMembers(3)
        two.breakTheRoomOfBob()
        val third = two.ann.invite(two.room, maxUses = 1, ttl = TTL)
        two.links.set(third, LinkFate.ANSWER_LOST)
        two.mail.shut.set(true)
        two.bob.join(third)
        two.bob.cancelJoin(third)
        two.ann.core.rooms.refresh()
        two.awaitMail(1)
        two.mail.shut.set(false)

        two.bob.join(two.second)
        two.cat.core.rooms.refresh()
        two.bob.core.rooms.refresh()
        two.cat.core.rooms.refresh()

        two.bobIsIn(two.cat)
        two.annSeesMembers(3)
    }

    @Test
    fun aRefusalOfTheFirstRequestDoesNotEndTheJoinOfTheSecond() = secondLink {
        val two = twoLinks()
        two.bob.join(two.first)
        two.links.set(two.second, LinkFate.LOST)
        two.bob.join(two.second)

        two.revokeFirst()

        assertTrue(two.entry().joining)
        assertFalse(two.entry().refused)
        two.links.set(two.second, LinkFate.ANSWERED)
        two.bob.join(two.second)
        two.assertBobJoinsThrough(two.cat)
    }

    // Cat is no admin, so Cat cannot replace a leaf that Bob left behind.
    @Test
    fun aNewLinkAfterAnUnsentLeaveStillBringsThePersonIn() = secondLink {
        val two = twoLinks(catRole = Role.MEMBER)
        two.mail.shut.set(true)
        two.bob.join(two.first)
        two.admit()
        two.awaitMail(1)
        two.bob.rooms.leave(two.room)
        two.mail.sendDown.set(true)
        assertFailsWith<ClientError.Offline> { two.takeWelcomes() }

        assertIs<JoinResult.Joined>(two.bob.join(two.second))
        two.mail.sendDown.set(false)
        two.cat.core.rooms.refresh()
        two.bob.core.rooms.refresh()
        two.cat.core.rooms.refresh()

        two.bobIsIn(two.cat)
        two.annSeesMembers(3)
    }

    @Test
    fun aNewLinkWhileTheLeaveIsStillUnsentIsNotSwallowed() = secondLink {
        val two = twoLinks(catRole = Role.MEMBER)
        two.bob.join(two.first)
        two.admit()
        two.bobIsIn(two.ann)
        two.mail.sendDown.set(true)
        assertFailsWith<ClientError.Offline> { two.bob.rooms.leave(two.room) }
        two.mail.sendDown.set(false)

        assertIs<JoinResult.Joined>(two.bob.join(two.second))
        two.cat.core.rooms.refresh()
        two.bob.core.rooms.refresh()
        two.cat.core.rooms.refresh()

        two.bobIsIn(two.cat)
        two.annSeesMembers(3)
    }

    @Test
    fun aNewLinkBeforeAnyoneCommitsTheLeaveIsNotSwallowed() = newLinkBeforeTheLeaveIsCommitted(catRole = Role.ADMIN)

    @Test
    fun aMembersLinkBeforeAnyoneCommitsTheLeaveIsNotRefused() = newLinkBeforeTheLeaveIsCommitted(catRole = Role.MEMBER)

    private fun newLinkBeforeTheLeaveIsCommitted(catRole: Role) = secondLink {
        val two = twoLinks(catRole = catRole)
        two.bob.join(two.first)
        two.admit()
        two.bobIsIn(two.ann)
        two.annSeesMembers(3)
        two.ann.kill()
        two.cat.kill()
        two.bob.rooms.leave(two.room)

        assertIs<JoinResult.Joined>(two.bob.join(two.second))
        val cat = harness.device("Cat again", home = two.cat.home)
        cat.core.rooms.refresh()
        two.bob.core.rooms.refresh()
        cat.core.rooms.refresh()

        two.bobIsIn(two.cat)
        cat.awaitModel("Cat sees 3 members", WITHIN) { m -> m.rooms.single { it.id == two.room }.members.size == 3 }
    }

    @Test
    fun aSecondJoinBeforeTheFirstWelcomeIsReadEndsAsAMember() = secondLink {
        val two = twoLinks()
        two.mail.shut.set(true)
        two.bob.join(two.first)
        two.admit()
        two.awaitMail(1)

        two.bob.join(two.second)
        two.cat.core.rooms.refresh()
        two.awaitMail(2)
        two.takeWelcomes()

        two.bobIsIn(two.cat)
        two.annSeesMembers(3)
    }

    @Test
    fun aWelcomeFromAnInviterNeverAskedIsRefused() = secondLink {
        val two = twoLinks()
        two.bob.join(two.first)
        two.links.set(two.second, LinkFate.STORED_BUT_REFUSED)

        assertFailsWith<ClientError.NotFound> { two.bob.join(two.second) }

        two.bob.log.awaitCount(1, "warn:rooms_welcome_refused")
        assertTrue(two.entry().joining)
    }

    @Test
    fun aCancelledJoinLeavesAgainOnTheLateRequestsWelcome() = secondLink {
        val two = twoLinks()
        two.mail.shut.set(true)
        two.askSecondLate()
        two.bob.cancelJoin(two.second)
        two.admit()
        two.awaitMail(1)
        two.annSeesMembers(3)
        two.takeWelcomes()
        two.annSeesMembers(2)

        two.mail.shut.set(true)
        two.admitLate(two.cat)
        two.awaitMail(1)
        two.annSeesMembers(3)
        two.takeWelcomes()

        two.annSeesMembers(2)
        assertFalse(two.room in two.bob.rooms.state.value.rooms)
    }

    @Test
    fun aLateRequestsWelcomeLeavesNoMemberBehindAfterThePersonLeftTheRoom() = secondLink {
        val two = twoLinks()
        two.askSecondLate()
        two.admit()
        two.bobIsIn(two.ann)
        two.bob.rooms.leave(two.room)
        two.annSeesMembers(2)
        two.mail.shut.set(true)
        two.admitLate(two.cat)
        two.awaitMail(1)
        two.annSeesMembers(3)

        two.takeWelcomes()

        two.bobStaysOut()
    }

    @Test
    fun aLateWelcomeLeavesNoMemberBehindWhenTheLeaveOfAnotherDeviceIsStillUnread() = secondLink {
        val two = twoLinks()
        two.askSecondLate()
        two.admit()
        two.bobIsIn(two.ann)
        val laptop = two.linkBobsSecondDevice()
        two.mail.logs[two.room.bytes] = LogFate.UNREAD
        laptop.rooms.leave(two.room)
        two.annSeesMembers(2)
        assertTrue(two.room in two.bob.rooms.state.value.rooms)
        two.welcomeLateWhileOutside()

        two.mail.logs.remove(two.room.bytes)
        two.takeWelcomes()

        two.bobStaysOut()
    }

    @Test
    fun aLateWelcomeLeavesNoMemberBehindWhenOnlyTheServerToldOfTheRemoval() = secondLink {
        val two = twoLinks()
        two.askSecondLate()
        two.admit()
        two.bobIsIn(two.ann)
        val laptop = two.linkBobsSecondDevice()
        two.mail.logs[two.room.bytes] = LogFate.REMOVED
        laptop.rooms.leave(two.room)
        two.annSeesMembers(2)
        two.bobSeesTheRoomGone()
        two.mail.logs.remove(two.room.bytes)
        two.welcomeLateWhileOutside()

        two.takeWelcomes()

        two.bobStaysOut()
    }

    @Test
    fun aLateWelcomeDoesNotBringBackABrokenRoomLeftOnAnotherDevice() = secondLink {
        val two = twoLinks()
        two.askSecondLate()
        two.admit()
        two.bobIsIn(two.ann)
        val laptop = two.linkBobsSecondDevice()
        two.breakTheRoomOfBob()
        laptop.rooms.leave(two.room)
        two.annSeesMembers(2)

        two.theLateWelcomeIsRefused()
    }

    @Test
    fun aNewLinkEndsTheEarlierAsksOfABrokenRoomThePersonWasKickedFrom() = secondLink {
        val two = twoLinks()
        two.askSecondLate()
        two.admit()
        two.bobIsIn(two.ann)
        two.cat.core.rooms.refresh()
        two.cat.forgetInviteAge()
        two.breakTheRoomOfBob()
        two.ann.kick(two.room, two.bob.account())
        two.annSeesMembers(2)
        val third = two.ann.invite(two.room, maxUses = 1, ttl = TTL)
        two.links.set(third, LinkFate.LOST)

        two.bob.join(third)
        assertEquals(listOf(true, false), two.bob.asksEnded(two.room))
        two.bob.cancelJoin(third)

        two.theLateWelcomeIsRefused()
    }

    @Test
    fun aRoomRejoinedOnAnotherDeviceStaysAfterItsOwnLinkWasOpenedHere() = secondLink {
        val two = twoLinks()
        val laptop = harness.device("Bob's laptop").also { it.joinAccountOf(two.bob) }
        two.mail.shut.set(true)
        laptop.join(two.first)
        two.admit()
        laptop.inRoom(two.room)
        two.ann.core.rooms.refresh()
        two.ann.rooms.setRole(two.room, laptop.account(), Role.ADMIN)
        laptop.awaitModel("the laptop may invite", WITHIN) { m -> m.rooms.any { it.id == two.room && it.mayInvite } }
        two.bob.join(laptop.invite(two.room, maxUses = 1, ttl = TTL))
        two.takeWelcomes()
        two.bob.inRoom(two.room)
        two.bob.rooms.leave(two.room)
        two.annSeesMembers(2)
        two.bobSeesTheRoomGone()
        assertEquals(listOf(true), two.bob.asksEnded(two.room))

        laptop.join(two.ann.invite(two.room, maxUses = 1, ttl = TTL))
        two.ann.core.rooms.refresh()
        laptop.inRoom(two.room)

        two.bob.inRoom(two.room)
    }

    @Test
    fun aKickedMemberWelcomedByAnEarlierInviterLeavesAndKeepsTheKickNotice() = secondLink {
        val two = twoLinks()
        two.askSecondLate()
        two.admit()
        two.bobIsIn(two.ann)
        two.cat.core.rooms.refresh()
        two.cat.forgetInviteAge()
        two.ann.kick(two.room, two.bob.account())
        two.bobSeesTheRoomGone()
        two.welcomeLateWhileOutside()

        two.takeWelcomes()

        two.bobStaysOut()
        assertEquals("Flat", two.bob.rooms.state.value.removed[two.room])
    }

    @Test
    fun anEarlierInvitersWelcomeKeepsARoomThePersonIsInAgain() = secondLink {
        val two = twoLinks()
        two.askSecondLate()
        two.admit()
        two.bobIsIn(two.ann)
        two.bob.rooms.leave(two.room)
        two.annSeesMembers(2)
        two.bob.join(two.ann.invite(two.room, maxUses = 1, ttl = TTL))
        two.admit()
        two.bobIsIn(two.ann)

        two.admitLate(two.cat)
        two.takeWelcomes()

        two.assertBobJoinsThrough(two.cat)
        two.ann.core.rooms.refresh()
        two.ann.rooms.setRole(two.room, two.bob.account(), Role.ADMIN)
        two.bob.awaitModel("Bob follows the room", WITHIN) { m -> m.rooms.any { it.id == two.room && it.mayInvite } }
    }

    @Test
    fun aLeaveSucceedsWhenTheLeaveOfAnotherDeviceLandsDuringIt() = secondLink {
        val two = twoLinks()
        two.bob.join(two.first)
        two.admit()
        two.bobIsIn(two.ann)
        val laptop = two.linkBobsSecondDevice()
        two.mail.logs[two.room.bytes] = LogFate.UNREAD
        laptop.rooms.leave(two.room)

        two.leaveReadingTheLogItself(lateRead = true)

        two.bobIsOutWithNoWelcomeLeft()
    }

    @Test
    fun aLeaveThatReadsALateAdmissionTakesThePersonOut() = secondLink {
        val two = twoLinks()
        two.replaceTheLeafOfBobUnread()
        two.mail.shut.set(false)

        two.leaveReadingTheLogItself()

        two.bobIsOutWithNoWelcomeLeft()
    }

    @Test
    fun aLeaveThatRejoinsButCannotConfirmItKeepsTheAsksLive() = secondLink {
        val two = twoLinks()
        two.replaceTheLeafOfBobUnread()
        two.mail.shut.set(false)
        two.mail.ackLost.set(true)

        assertFailsWith<ClientError> { two.leaveReadingTheLogItself() }

        assertEquals(listOf(false, false), two.bob.asksEnded(two.room))
        assertFalse(two.entry().joining)
    }

    @Test
    fun aLeaveOnAReplacedLeafWithoutItsWelcomeFailsAndTheWelcomeIsTakenToLeave() = secondLink {
        val two = twoLinks()
        two.replaceTheLeafOfBobUnread()

        assertFailsWith<ClientError> { two.leaveReadingTheLogItself() }

        assertEquals(listOf(true, true), two.bob.asksEnded(two.room))
        two.annSeesMembers(3)
        two.takeWelcomes()
        two.bobIsOutWithNoWelcomeLeft()
    }

    @Test
    fun aLeaveThatFailsOfflineKeepsTheAsksLive() = secondLink {
        val two = twoLinks()
        two.askSecondLate()
        two.admit()
        two.bobIsIn(two.ann)
        JoinSecondLinkScenarioTest.harness.setOffline(true)
        try {
            assertFailsWith<ClientError> { two.bob.rooms.leave(two.room) }
        } finally {
            JoinSecondLinkScenarioTest.harness.setOffline(false)
        }

        assertEquals(listOf(false, false), two.bob.asksEnded(two.room))
        assertFalse(two.entry().joining)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
