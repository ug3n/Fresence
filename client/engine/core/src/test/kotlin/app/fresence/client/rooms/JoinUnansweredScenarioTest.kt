package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.runtime.DEFAULT_JOIN_ANSWER_WAIT
import app.fresence.client.scenario
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.GoneReason
import app.fresence.model.JoinResult
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.AppendLinkRequest
import fresence.identity.v1.AppendLinkResponse
import fresence.rooms.v1.GetWelcomesRequest
import fresence.rooms.v1.GetWelcomesResponse
import fresence.rooms.v1.LeaveGroupRequest
import fresence.rooms.v1.LeaveGroupResponse
import fresence.rooms.v1.RequestJoinRequest
import fresence.rooms.v1.RequestJoinResponse
import fresence.rooms.v1.RevokeInviteRequest
import fresence.rooms.v1.RevokeInviteResponse
import fresence.rooms.v1.RoomServiceClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import okio.ByteString
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val TTL = 1.days
private val ANSWERED_WITHIN = 10.seconds
private val ADMITTED_WITHIN = 60.seconds
private val LET_GO_AFTER = 100.milliseconds
private val pace = TestPace()

// A request on a silent link: the call does not return until the link is back. It is lost on the way, or with `delivers`
// the server gets it and only the answer is withheld.
private class SilentLink(private val delivers: Boolean = false) {
    val reached = CompletableDeferred<Unit>()
    val back = CompletableDeferred<Unit>()
    val requestId = CompletableDeferred<ByteString>()

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun RequestJoin(): GrpcCall<RequestJoinRequest, RequestJoinResponse> {
            val call = client.RequestJoin()
            return object : GrpcCall<RequestJoinRequest, RequestJoinResponse> by call {
                override suspend fun execute(request: RequestJoinRequest): RequestJoinResponse {
                    requestId.complete(request.request_id)
                    val answer = if (delivers) call.execute(request) else null
                    reached.complete(Unit)
                    back.await()
                    return answer ?: call.execute(request)
                }
            }
        }
    }
}

// No Welcome is seen until `arrive` is set, by the test or with `onceRefused` by the refused resend. Held back as an empty
// answer: a call that waited would hold the rooms section, and the resend with it.
private class LateWelcome(private val onceRefused: Boolean = false) {
    val arrive = AtomicBoolean()
    val requestId = CompletableDeferred<ByteString>()

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun RequestJoin(): GrpcCall<RequestJoinRequest, RequestJoinResponse> {
            val call = client.RequestJoin()
            return object : GrpcCall<RequestJoinRequest, RequestJoinResponse> by call {
                override suspend fun execute(request: RequestJoinRequest): RequestJoinResponse {
                    requestId.complete(request.request_id)
                    try {
                        return call.execute(request)
                    } catch (e: IOException) {
                        if (onceRefused) arrive.set(true)
                        throw e
                    }
                }
            }
        }

        override fun GetWelcomes(): GrpcCall<GetWelcomesRequest, GetWelcomesResponse> {
            val call = client.GetWelcomes()
            return object : GrpcCall<GetWelcomesRequest, GetWelcomesResponse> by call {
                override suspend fun execute(request: GetWelcomesRequest): GetWelcomesResponse =
                    if (arrive.get()) call.execute(request) else GetWelcomesResponse()
            }
        }
    }
}

// While `silent` is set GetWelcomes does not answer, so the pass that asks holds the rooms section until the link is back.
private class HeldWelcomes {
    val silent = AtomicBoolean()
    val reached = CompletableDeferred<Unit>()
    val back = CompletableDeferred<Unit>()

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun GetWelcomes(): GrpcCall<GetWelcomesRequest, GetWelcomesResponse> {
            val call = client.GetWelcomes()
            return object : GrpcCall<GetWelcomesRequest, GetWelcomesResponse> by call {
                override suspend fun execute(request: GetWelcomesRequest): GetWelcomesResponse {
                    if (silent.get()) {
                        reached.complete(Unit)
                        back.await()
                    }
                    return call.execute(request)
                }
            }
        }
    }
}

// Bob's join is in doubt and his cancel waits for the rooms section. Both calls run on his own scope and die with him.
private class CancelWaiting(val bob: TestDevice, val room: RoomId, val den: RoomId, val link: String, val welcomes: HeldWelcomes, val cancel: Job)

private suspend fun CoroutineScope.cancelWaitingForTheRooms(): CancelWaiting {
    val harness = JoinUnansweredScenarioTest.harness
    val ann = harness.device("Ann").also { it.createAccount("Ann") }
    val room = ann.createRoom("Flat")
    val link = ann.invite(room, maxUses = 1, ttl = TTL)
    ann.kill()
    val lost = LostAnswer { IOException("link lost") }
    val welcomes = HeldWelcomes()
    val bob = harness.device("Bob", wrapRoomService = { welcomes.wrap(lost.wrap(it)) }, joinAnswerWait = LET_GO_AFTER)
        .also { it.createAccount("Bob") }
    val den = bob.createRoom("Den")
    assertEquals(JoinResult.Remembered, withTimeout(ANSWERED_WITHIN) { bob.join(link) })

    welcomes.silent.set(true)
    bob.scope.launch { bob.core.rooms.refresh() }
    welcomes.reached.await()
    val cancel = bob.scope.launch { bob.cancelJoin(link) }
    bob.awaitModel("the join cancelled") { it.queuedJoins() == 0 }
    return CancelWaiting(bob, room, den, link, welcomes, cancel)
}

private fun refusingLinks(client: AccountServiceClient): AccountServiceClient = object : AccountServiceClient by client {
    override fun AppendLink() = GrpcCall<AppendLinkRequest, AppendLinkResponse> { throw GrpcException(GrpcStatus.INVALID_ARGUMENT, "refused") }
}

private class Retirement {
    val done = CompletableDeferred<Unit>()

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun RevokeInvite(): GrpcCall<RevokeInviteRequest, RevokeInviteResponse> {
            val call = client.RevokeInvite()
            return object : GrpcCall<RevokeInviteRequest, RevokeInviteResponse> by call {
                override suspend fun execute(request: RevokeInviteRequest): RevokeInviteResponse = call.execute(request).also { done.complete(Unit) }
            }
        }
    }
}

// The server gets the first request and only its answer is lost; no later request gets through.
private class LostAnswer(private val failure: () -> IOException) {
    private val sent = AtomicBoolean()

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun RequestJoin(): GrpcCall<RequestJoinRequest, RequestJoinResponse> {
            val call = client.RequestJoin()
            return object : GrpcCall<RequestJoinRequest, RequestJoinResponse> by call {
                override suspend fun execute(request: RequestJoinRequest): RequestJoinResponse {
                    if (sent.compareAndSet(false, true)) call.execute(request)
                    throw failure()
                }
            }
        }
    }
}

// The server takes the first leave and its answer is lost. The joins fare as in LostAnswer.
private class LostLeaveAnswer {
    private val sent = AtomicBoolean()
    private val noJoins = LostAnswer { IOException("link lost") }

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by noJoins.wrap(client) {
        override fun LeaveGroup(): GrpcCall<LeaveGroupRequest, LeaveGroupResponse> {
            val call = client.LeaveGroup()
            return object : GrpcCall<LeaveGroupRequest, LeaveGroupResponse> by call {
                override suspend fun execute(request: LeaveGroupRequest): LeaveGroupResponse {
                    val answer = call.execute(request)
                    if (sent.compareAndSet(false, true)) throw IOException("answer lost")
                    return answer
                }
            }
        }
    }
}

private class AskedBack(val bob: TestDevice, val room: RoomId)

private suspend fun CoroutineScope.brokenRoomAskedForAgain(wrapRooms: (RoomServiceClient) -> RoomServiceClient): AskedBack {
    val harness = JoinUnansweredScenarioTest.harness
    val ann = harness.device("Ann").also { it.createAccount("Ann") }
    val room = ann.createRoom("Flat")
    val before = harness.device("Bob").also { it.createAccount("Bob") }
    before.join(ann.invite(room, maxUses = 1, ttl = TTL))
    before.inRoom(room)
    before.stop()
    repeat(3) { ann.core.rooms.setName(room, "Flat $it") }
    harness.expireLog(room.bytes.toByteArray(), keepLast = 1)
    val link = ann.invite(room, maxUses = 1, ttl = TTL)
    ann.kill()
    val bob = harness.device("Bob again", home = before.home, wrapRoomService = wrapRooms, wrapAccountService = ::refusingLinks, joinAnswerWait = LET_GO_AFTER)
    bob.awaitModel("the room broken") { m -> m.rooms.any { it.id == room && it.broken != null } }
    assertEquals(JoinResult.Remembered, withTimeout(ANSWERED_WITHIN) { bob.join(link) })
    bob.awaitModel("the join waits") { it.queuedJoins() == 1 }
    return AskedBack(bob, room)
}

// The first request gets no answer, with `delivers` after the server took it; every later one is refused.
private class RefusedAfterALostAnswer(private val refusal: ClientError, private val delivers: Boolean = true) {
    private val sent = AtomicBoolean()

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun RequestJoin(): GrpcCall<RequestJoinRequest, RequestJoinResponse> {
            val call = client.RequestJoin()
            return object : GrpcCall<RequestJoinRequest, RequestJoinResponse> by call {
                override suspend fun execute(request: RequestJoinRequest): RequestJoinResponse {
                    if (!sent.compareAndSet(false, true)) throw refusal
                    if (delivers) call.execute(request)
                    throw IOException("link lost")
                }
            }
        }
    }
}

private class Answering(private val error: ClientError) {
    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun RequestJoin(): GrpcCall<RequestJoinRequest, RequestJoinResponse> {
            val call = client.RequestJoin()
            return object : GrpcCall<RequestJoinRequest, RequestJoinResponse> by call {
                override suspend fun execute(request: RequestJoinRequest): RequestJoinResponse = throw error
            }
        }
    }
}

private class RefusalBeforeTheCallerReads(private val refusal: ClientError) : AutoCloseable {
    private val thread = Executors.newSingleThreadExecutor()
    private val sent = AtomicBoolean()
    private val resume = CountDownLatch(1)
    val caller = thread.asCoroutineDispatcher()
    val refused = CompletableDeferred<Unit>()
    val again = CompletableDeferred<Unit>()

    fun wrap(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun RequestJoin(): GrpcCall<RequestJoinRequest, RequestJoinResponse> {
            val call = client.RequestJoin()
            return object : GrpcCall<RequestJoinRequest, RequestJoinResponse> by call {
                override suspend fun execute(request: RequestJoinRequest): RequestJoinResponse {
                    if (!sent.compareAndSet(false, true)) {
                        again.complete(Unit)
                        awaitCancellation()
                    }
                    val taken = CompletableDeferred<Unit>()
                    thread.execute {
                        taken.complete(Unit)
                        resume.await()
                    }
                    taken.await()
                    refused.complete(Unit)
                    throw refusal
                }
            }
        }
    }

    fun letTheCallerRead() = resume.countDown()

    override fun close() {
        letTheCallerRead()
        caller.close()
    }
}

private suspend fun CoroutineScope.admittedAfterALostAnswer(failure: () -> IOException) {
    val harness = JoinUnansweredScenarioTest.harness
    val ann = harness.device("Ann").also { it.createAccount("Ann") }
    val room = ann.createRoom("Flat")
    val link = ann.invite(room, maxUses = 1, ttl = TTL)
    val lost = LostAnswer(failure)
    val bob = harness.device("Bob", wrapRoomService = lost::wrap).also { it.createAccount("Bob") }

    assertEquals(JoinResult.Remembered, withTimeout(ANSWERED_WITHIN) { bob.join(link) })

    bob.inRoom(room)
    bob.awaitModel("nothing left to send") { it.queuedJoins() == 0 }
}

private suspend fun CoroutineScope.answeredInTheSheet(error: ClientError) {
    val harness = JoinUnansweredScenarioTest.harness
    val ann = harness.device("Ann").also { it.createAccount("Ann") }
    val room = ann.createRoom("Flat")
    val link = ann.invite(room, maxUses = 1, ttl = TTL)
    val bob = harness.device("Bob", wrapRoomService = Answering(error)::wrap).also { it.createAccount("Bob") }

    assertEquals(error, assertFailsWith<ClientError> { withTimeout(ANSWERED_WITHIN) { bob.join(link) } })

    bob.awaitModel("nothing queued") { m -> m.queuedJoins() == 0 && m.rooms.none { it.id == room } }
}

private class SpentJoin(val ann: TestDevice, val bob: TestDevice, val room: RoomId, val link: String, val welcome: LateWelcome)

private suspend fun CoroutineScope.refusedAfterAdmission(): SpentJoin {
    val spent = restartedAfterAdmission(LateWelcome())
    spent.bob.awaitModel("the resend refused") { m -> m.joinFailed() && m.rooms.none { it.id == spent.room } }
    return spent
}

// Bob is killed before the answer to a join that arrived, Ann admits him, which spends the one-use invite, and Bob
// starts again.
private suspend fun CoroutineScope.restartedAfterAdmission(welcome: LateWelcome): SpentJoin {
    val harness = JoinUnansweredScenarioTest.harness
    val retirement = Retirement()
    val ann = harness.device("Ann", wrapRoomService = retirement::wrap).also { it.createAccount("Ann") }
    val room = ann.createRoom("Flat")
    val link = ann.invite(room, maxUses = 1, ttl = TTL)
    val silent = SilentLink(delivers = true)
    val bob = harness.device("Bob", wrapRoomService = silent::wrap).also { it.createAccount("Bob") }

    val tap = async { bob.join(link) }
    silent.reached.await()
    tap.cancelAndJoin()
    bob.kill()
    withTimeout(ADMITTED_WITHIN) { retirement.done.await() }

    val again = harness.device("Bob again", home = bob.home, wrapRoomService = welcome::wrap)
    assertEquals(silent.requestId.await(), welcome.requestId.await())
    return SpentJoin(ann, again, room, link, welcome)
}

private fun AppModel.joinFailed() = pending.any { it.kind == PendingKind.Join && it.state is PendingState.Failed }

private suspend fun TestDevice.members(room: RoomId, count: Int) =
    awaitModel("$count members", 60.seconds) { m -> m.rooms.any { it.id == room && it.members.size == count } }

private fun unanswered(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        coroutineScope { block() }
    } finally {
        JoinUnansweredScenarioTest.harness.stopDevices()
    }
}

private fun AppModel.queuedJoins() = pending.count { it.kind == PendingKind.Join }

private suspend fun TestDevice.inRoom(room: RoomId) = awaitModel("joined", 60.seconds) { m -> m.rooms.any { it.id == room && !it.joining } }

class JoinUnansweredScenarioTest {
    @Test
    fun aJoinKilledBeforeTheServerGotItIsDeliveredAfterTheRestart() = unanswered {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Flat")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val silent = SilentLink()
        val bob = harness.device("Bob", wrapRoomService = silent::wrap).also { it.createAccount("Bob") }

        val tap = async { bob.join(link) }
        silent.reached.await()
        bob.awaitModel("the join listed while unanswered") { it.queuedJoins() == 1 }
        tap.cancelAndJoin()
        bob.kill()
        val again = harness.device("Bob again", home = bob.home)

        again.inRoom(room)
        again.awaitModel("nothing left to send") { it.queuedJoins() == 0 }
        Unit
    }

    @Test
    fun aDeliveredJoinWhoseAnswerIsLostIsStillTakenWhenAdmitted() = unanswered {
        admittedAfterALostAnswer { IOException("link lost") }
    }

    @Test
    fun aDeliveredJoinAnsweredWithAnUnknownStatusIsStillTakenWhenAdmitted() = unanswered {
        admittedAfterALostAnswer { GrpcException(GrpcStatus.UNKNOWN, null) }
    }

    @Test
    fun aRoomLeftWhileItsJoinIsInDoubtIsNotAskedForAgain() = unanswered {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Flat")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        ann.kill()
        val lost = LostAnswer { IOException("link lost") }
        val bob = harness.device("Bob", wrapRoomService = lost::wrap, joinAnswerWait = LET_GO_AFTER).also { it.createAccount("Bob") }
        assertEquals(JoinResult.Remembered, withTimeout(ANSWERED_WITHIN) { bob.join(link) })
        bob.awaitModel("the join waits") { it.queuedJoins() == 1 }
        withTimeout(60.seconds) { bob.core.rooms.state.first { room in it.rooms } }

        bob.leave(room)

        bob.awaitModel("the join gone") { it.queuedJoins() == 0 }
        assertFalse(room in bob.core.rooms.state.value.rooms)
    }

    @Test
    fun anAccountDeletionThatFailsAsksBackIntoNoRoom() = unanswered {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Flat")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        ann.kill()
        val lost = LostAnswer { IOException("link lost") }
        val bob = harness.device("Bob", wrapRoomService = lost::wrap, wrapAccountService = ::refusingLinks, joinAnswerWait = LET_GO_AFTER)
            .also { it.createAccount("Bob") }
        assertEquals(JoinResult.Remembered, withTimeout(ANSWERED_WITHIN) { bob.join(link) })
        bob.awaitModel("the join waits") { it.queuedJoins() == 1 }
        withTimeout(60.seconds) { bob.core.rooms.state.first { room in it.rooms } }

        assertFailsWith<ClientError> { bob.deleteAccount() }

        bob.awaitModel("the join gone") { it.queuedJoins() == 0 }
        assertFalse(room in bob.core.rooms.state.value.rooms)
    }

    @Test
    fun anAccountDeletionDuringTheFirstSendOfAJoinAsksBackIntoNoRoom() = unanswered {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Flat")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        ann.kill()
        val silent = SilentLink(delivers = true)
        val lost = LostAnswer { IOException("link lost") }
        val bob = harness.device(
            "Bob",
            wrapRoomService = { lost.wrap(silent.wrap(it)) },
            wrapAccountService = ::refusingLinks,
            joinAnswerWait = LET_GO_AFTER,
        ).also { it.createAccount("Bob") }
        assertEquals(JoinResult.Remembered, withTimeout(ANSWERED_WITHIN) { bob.join(link) })
        silent.reached.await()

        val deletion = async(Dispatchers.Default) { runCatching { bob.deleteAccount() } }
        withTimeoutOrNull(LET_GO_AFTER) { deletion.join() }
        silent.back.complete(Unit)

        assertIs<ClientError>(deletion.await().exceptionOrNull())
        bob.awaitModel("the join gone") { it.queuedJoins() == 0 }
        assertFalse(room in bob.core.rooms.state.value.rooms)
    }

    @Test
    fun aWaitingAccountDeletionThatIsRefusedAsksBackIntoNoRoomItLeft() = unanswered {
        val asked = brokenRoomAskedForAgain(LostAnswer { IOException("link lost") }::wrap)

        assertFailsWith<ClientError> { asked.bob.core.deleteAccountOnceOnline(null) }

        asked.bob.awaitModel("the join gone") { it.queuedJoins() == 0 }
        assertFalse(asked.room in asked.bob.core.rooms.state.value.rooms)
    }

    @Test
    fun aRoomWhoseLeaveIsInDoubtIsNotAskedForWhileTheDeletionWaits() = unanswered {
        val asked = brokenRoomAskedForAgain(LostLeaveAnswer()::wrap)

        val deletion = pace.held {
            async(Dispatchers.Default) { runCatching { asked.bob.core.deleteAccountOnceOnline(null) } }.also {
                asked.bob.log.awaitCount(1, "info:account_deletion_waits")
                asked.bob.awaitModel("the join gone") { it.queuedJoins() == 0 }
            }
        }

        assertIs<ClientError>(deletion.await().exceptionOrNull())
        assertFalse(asked.room in asked.bob.core.rooms.state.value.rooms)
    }

    @Test
    fun aRefusedDeletionKeepsTheJoinOfARoomThePersonHadLeftBefore() = unanswered {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Flat")
        val before = harness.device("Bob").also { it.createAccount("Bob") }
        before.join(ann.invite(room, maxUses = 1, ttl = TTL))
        before.inRoom(room)
        before.stop()
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        ann.kill()
        val lost = LostAnswer { IOException("link lost") }
        val bob = harness.device(
            "Bob again",
            home = before.home,
            wrapRoomService = lost::wrap,
            wrapAccountService = ::refusingLinks,
            joinAnswerWait = LET_GO_AFTER,
        )
        bob.inRoom(room)
        bob.leave(room)
        assertEquals(JoinResult.Remembered, withTimeout(ANSWERED_WITHIN) { bob.join(link) })
        bob.awaitModel("the join waits") { it.queuedJoins() == 1 }

        assertFailsWith<ClientError> { bob.core.deleteAccountOnceOnline(null) }

        assertEquals(listOf(room.bytes), bob.core.stores.outbox.state.value.joins.map { it.room_id })
    }

    @Test
    fun aJoinWithNoAnswerLetsTheButtonGoAndOutlivesItsCaller() = unanswered {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Flat")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val silent = SilentLink()
        val bob = harness.device("Bob", wrapRoomService = silent::wrap, joinAnswerWait = LET_GO_AFTER).also { it.createAccount("Bob") }

        assertTrue(DEFAULT_JOIN_ANSWER_WAIT < ANSWERED_WITHIN)
        assertEquals(JoinResult.Remembered, withTimeout(ANSWERED_WITHIN) { bob.join(link) })
        assertEquals(1, bob.awaitModel { it.queuedJoins() == 1 }.queuedJoins())
        silent.reached.await()
        silent.back.complete(Unit)

        bob.inRoom(room)
        Unit
    }

    @Test
    fun anUpgradeRequiredAnswerStaysInTheSheetAndQueuesNothing() = unanswered {
        answeredInTheSheet(ClientError.UpgradeRequired("9.9"))
    }

    @Test
    fun aGoneAnswerStaysInTheSheetAndQueuesNothing() = unanswered {
        answeredInTheSheet(ClientError.Gone(GoneReason.entries.first()))
    }

    @Test
    fun aRefusalTheCallerHasNotReadYetIsNotSentAgainAndLeavesNoJoiningRoom() = unanswered {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Flat")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val refusal = ClientError.Gone(GoneReason.entries.first())
        RefusalBeforeTheCallerReads(refusal).use { held ->
            val bob = harness.device("Bob", wrapRoomService = held::wrap).also { it.createAccount("Bob") }
            bob.awaitModel { it.session == SessionState.Online }
            val tap = async(held.caller) { runCatching { bob.join(link) } }
            held.refused.await()
            val asked = bob.awaitModel { it.queuedJoins() == 1 }.pending.single { it.kind == PendingKind.Join }

            runCatching { bob.core.rooms.refresh() }
            bob.core.retryPending(asked)
            val replayed = async { bob.log.awaitCount(1, "info:rooms_remembered_join_waits") }
            select {
                held.again.onAwait {}
                replayed.onAwait {}
            }
            replayed.cancel()
            held.letTheCallerRead()

            assertEquals(refusal, tap.await().exceptionOrNull())
            assertFalse(held.again.isCompleted, "sent again before the caller read the refusal")
            bob.awaitModel("nothing queued") { m -> m.queuedJoins() == 0 && m.rooms.none { it.id == room } }
        }
        Unit
    }

    @Test
    fun aJoinRefusedAfterTheButtonLetGoShowsAsFailed() = unanswered {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Flat")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val silent = SilentLink()
        val bob = harness.device("Bob", wrapRoomService = silent::wrap, joinAnswerWait = LET_GO_AFTER).also { it.createAccount("Bob") }
        assertEquals(JoinResult.Remembered, withTimeout(ANSWERED_WITHIN) { bob.join(link) })
        silent.reached.await()

        val made = ann.awaitModel { m -> m.rooms.single { it.id == room }.invites.size == 1 }
        ann.core.revokeInvite(room, made.rooms.single { it.id == room }.invites.single().seq)
        silent.back.complete(Unit)

        bob.awaitModel("the refusal") { m ->
            m.pending.any { it.kind == PendingKind.Join && it.state is PendingState.Failed } && m.rooms.none { it.id == room }
        }
        Unit
    }

    @Test
    fun aSecondTapRefusedWhileTheFirstRequestIsInDoubtLeavesNoStuckJoiningRoom() = unanswered {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Flat")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        ann.kill()
        val refusal = ClientError.NotFound("invite_not_found")
        val lost = RefusedAfterALostAnswer(refusal)
        val bob = harness.device("Bob", wrapRoomService = lost::wrap).also { it.createAccount("Bob") }
        assertEquals(JoinResult.Remembered, withTimeout(ANSWERED_WITHIN) { bob.join(link) })
        bob.awaitModel("the resend refused") { m -> m.pending.any { it.kind == PendingKind.Join && it.state is PendingState.Failed } }

        assertEquals(refusal, assertFailsWith<ClientError> { withTimeout(ANSWERED_WITHIN) { bob.join(link) } })
        bob.cancelJoin(link)

        bob.awaitModel("no trace") { m -> m.queuedJoins() == 0 && m.rooms.none { it.id == room } }
        Unit
    }

    @Test
    fun aJoinCancelledWhileUnansweredLeavesNoJoiningRoom() = unanswered {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Flat")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val silent = SilentLink()
        val bob = harness.device("Bob", wrapRoomService = silent::wrap).also { it.createAccount("Bob") }

        val tap = async { bob.join(link) }
        silent.reached.await()
        bob.awaitModel("the join listed") { it.queuedJoins() == 1 }
        bob.cancelJoin(link)
        tap.await()
        bob.core.rooms.refresh()

        bob.awaitModel("no trace") { m -> m.queuedJoins() == 0 && m.rooms.none { it.id == room } }
        Unit
    }

    @Test
    fun aDeliveredJoinKilledBeforeItsAnswerIsTakenThoughTheInviteIsSpent() = unanswered {
        val spent = refusedAfterAdmission()

        spent.welcome.arrive.set(true)
        spent.bob.core.rooms.refresh()

        spent.bob.inRoom(spent.room)
        spent.bob.awaitModel("nothing left to send") { it.queuedJoins() == 0 }
        Unit
    }

    @Test
    fun aJoinAdmittedBeforeItsResendIsRefusedNeverShowsAsFailed() = unanswered {
        val spent = restartedAfterAdmission(LateWelcome(onceRefused = true))

        val settled = spent.bob.awaitModel("failed or joined", 60.seconds) { m ->
            m.joinFailed() || m.rooms.any { it.id == spent.room && !it.joining }
        }

        assertFalse(settled.joinFailed())
        spent.bob.awaitModel("nothing left to send") { it.queuedJoins() == 0 }
        Unit
    }

    @Test
    fun aRefusedResendOverAWithdrawnMembershipShowsAsFailed() = unanswered {
        val spent = refusedAfterAdmission()
        spent.ann.members(spent.room, 2)
        spent.ann.kill()
        spent.bob.cancelJoin(spent.link)
        spent.welcome.arrive.set(true)
        spent.bob.core.rooms.refresh()
        spent.bob.kill()
        val lost = RefusedAfterALostAnswer(ClientError.NotFound("invite_not_found"), delivers = false)
        val again = harness.device("Bob once more", home = spent.bob.home, wrapRoomService = lost::wrap)

        assertEquals(JoinResult.Remembered, withTimeout(ANSWERED_WITHIN) { again.join(spent.link) })

        val settled = again.awaitModel("failed or taken as joined", 60.seconds) { m -> m.joinFailed() || m.queuedJoins() == 0 }
        assertTrue(settled.joinFailed())
    }

    @Test
    fun aDeliveredJoinCancelledAfterTheRestartLeavesNoRoomAndNoMember() = unanswered {
        val spent = refusedAfterAdmission()
        spent.ann.members(spent.room, 2)

        spent.bob.cancelJoin(spent.link)
        spent.welcome.arrive.set(true)
        spent.bob.core.rooms.refresh()

        spent.ann.members(spent.room, 1)
        spent.bob.awaitModel("no trace") { m -> m.queuedJoins() == 0 && m.rooms.none { it.id == spent.room } }
        Unit
    }

    @Test
    fun aJoinCancelledWhileTheRoomsAreBusyIsNotJoiningAfterARestart() = unanswered {
        val waiting = cancelWaitingForTheRooms()

        waiting.bob.kill()
        val again = harness.device("Bob again", home = waiting.bob.home)

        again.awaitModel("no joining room") { m -> m.rooms.any { it.id == waiting.den } && m.rooms.none { it.id == waiting.room } }
        Unit
    }

    @Test
    fun aJoinAskedAgainWhileItsCancelStillWaitsStaysQueued() = unanswered {
        val waiting = cancelWaitingForTheRooms()

        assertEquals(JoinResult.Remembered, withTimeout(ANSWERED_WITHIN) { waiting.bob.join(waiting.link) })
        waiting.welcomes.back.complete(Unit)
        waiting.cancel.join()
        waiting.bob.core.rooms.refresh()

        waiting.bob.awaitModel("the join still listed") { it.queuedJoins() == 1 }
        Unit
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = pace, quick = true)
    }
}
