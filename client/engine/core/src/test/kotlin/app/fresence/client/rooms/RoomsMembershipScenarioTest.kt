package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.WallJumpClock
import app.fresence.client.awaitModel
import app.fresence.client.awaitWelcomeCommits
import app.fresence.client.rpc.buildGrpc
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.RoomId
import app.fresence.model.RoomName
import app.fresence.model.RoomView
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.AnyMessage
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import com.squareup.wire.GrpcStreamingCall
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.SubscribeRequest
import fresence.delivery.v1.SubscribeResponse
import fresence.rooms.v1.GetLogRequest
import fresence.rooms.v1.GetLogResponse
import fresence.rooms.v1.GetWelcomesRequest
import fresence.rooms.v1.GetWelcomesResponse
import fresence.rooms.v1.ListJoinRequestsRequest
import fresence.rooms.v1.ListJoinRequestsResponse
import fresence.rooms.v1.RefuseJoinRequest
import fresence.rooms.v1.RefuseJoinResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okio.ByteString
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private val TTL = 1.days
private val PATIENCE = 20.seconds

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.settled(id: RoomId, predicate: (RoomView) -> Boolean = { true }): RoomView {
    core.rooms.refresh()
    return awaitModel { m -> m.rooms.any { it.id == id && predicate(it) } }.rooms.single { it.id == id }
}

private suspend fun TestDevice.noRoom(id: RoomId) {
    core.rooms.refresh()
    awaitModel { m -> m.rooms.none { it.id == id } }
}

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private suspend fun NextHarness.joined(host: TestDevice, name: String, room: RoomId): TestDevice {
    val guest = person(name)
    val before = host.identity.crypto.epoch(room.bytes.toByteArray())
    guest.join(host.invite(room, maxUses = 1, ttl = TTL))
    guest.settled(room) { !it.joining }
    host.awaitWelcomeCommits(guest, room.bytes.toByteArray(), before)
    return guest
}

private fun membershipScenario(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        block()
    } finally {
        RoomsMembershipScenarioTest.harness.stopDevices()
    }
}

// RefuseJoin goes to a path the server does not have: the answer of a server older than the client.
private class ServerWithoutRefusal(url: String, path: String) {
    val refusals = MutableStateFlow(0)
    private val missing = buildGrpc(
        OkHttpClient.Builder().protocols(listOf(Protocol.H2_PRIOR_KNOWLEDGE)).addInterceptor { chain ->
            val asked = chain.request()
            chain.proceed(asked.newBuilder().url(asked.url.newBuilder().encodedPath(path).build()).build())
        }.build(),
        url,
    ).create(RoomServiceClient::class)

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun RefuseJoin(): GrpcCall<RefuseJoinRequest, RefuseJoinResponse> {
            refusals.update { it + 1 }
            return missing.RefuseJoin()
        }
    }
}

// An inviter whose request waits while they lose the right to add, and who comes back after.
private suspend fun NextHarness.joinsAfterTheInviter(changes: suspend (host: TestDevice, inviter: AccountId, room: RoomId) -> Unit): Pair<TestDevice, RoomId> {
    val ann = person("Ann")
    val room = ann.createRoom("Dinner")
    val bob = joined(ann, "Bob", room)
    val inviter = bob.account()
    ann.core.rooms.setRole(room, inviter, Role.ADMIN)
    val link = bob.invite(room, maxUses = 1, ttl = TTL)
    bob.stop()
    val cleo = person("Cleo").also { it.join(link) }
    changes(ann, inviter, room)

    device("Bob again", home = bob.home)
    return cleo to room
}

// Ann cannot refuse the kicked Bob: the pass goes on, asks once and admits Cleo.
private suspend fun NextHarness.answersPastRefusal(path: String) {
    val old = ServerWithoutRefusal(url, path)
    val ann = device("Ann", wrapRoomService = old::wrap).also { it.createAccount("Ann") }
    val room = ann.createRoom("Dinner")
    val link = ann.invite(room, maxUses = 3, ttl = TTL)
    val bob = person("Bob").also { it.join(link) }
    ann.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && it.members.size == 2 } }
    bob.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && !it.joining } }
    ann.core.rooms.kick(room, bob.account())
    bob.noRoom(room)

    bob.join(link)
    withTimeout(PATIENCE) { old.refusals.first { it > 0 } }

    assertNull(ann.core.rooms.refresh())
    assertTrue("info:rooms_join_refuse_unsupported" in ann.log.events, "${ann.log.events}")
    assertTrue("info:rooms_join_answer_failed" !in ann.log.events, "${ann.log.events}")
    val cleo = person("Cleo").also { it.join(link) }
    cleo.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && !it.joining } }
    assertTrue(bob.awaitModel { m -> m.rooms.any { it.id == room } }.rooms.single { it.id == room }.let { it.joining && !it.refused })
    // One ask per answering pass, not a retry loop.
    assertTrue(old.refusals.value < 10, "${old.refusals.value}")
}

private class ServedWelcomes {
    val seen = CopyOnWriteArrayList<fresence.rooms.v1.PendingWelcome>()
    val replay = AtomicReference<List<fresence.rooms.v1.PendingWelcome>>(emptyList())
    val relabel = AtomicReference<ByteString?>(null)

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun GetWelcomes(): GrpcCall<GetWelcomesRequest, GetWelcomesResponse> {
            val call = real.GetWelcomes()
            return object : GrpcCall<GetWelcomesRequest, GetWelcomesResponse> by call {
                override suspend fun execute(request: GetWelcomesRequest): GetWelcomesResponse {
                    val answer = call.execute(request)
                    seen.addAll(answer.welcomes)
                    val label = relabel.get()
                    val served = if (label == null) answer.welcomes else answer.welcomes.map { it.copy(group_id = label) }
                    return answer.copy(welcomes = served + replay.get())
                }
            }
        }
    }
}

private class HeldNotices {
    val held = MutableStateFlow(false)
    val opens = MutableStateFlow(0)

    fun wrap(real: DeliveryServiceClient): DeliveryServiceClient = object : DeliveryServiceClient by real {
        override fun Subscribe(): GrpcStreamingCall<SubscribeRequest, SubscribeResponse> {
            val call = real.Subscribe()
            return object : GrpcStreamingCall<SubscribeRequest, SubscribeResponse> by call {
                override fun executeIn(scope: CoroutineScope): Pair<SendChannel<SubscribeRequest>, ReceiveChannel<SubscribeResponse>> {
                    opens.update { it + 1 }
                    val (requests, responses) = call.executeIn(scope)
                    val passed = Channel<SubscribeResponse>(Channel.UNLIMITED)
                    scope.launch {
                        for (message in responses) {
                            if (message.group_log != null) held.first { !it }
                            passed.send(message)
                        }
                        passed.close()
                    }
                    return requests to passed
                }
            }
        }
    }
}

private class FailingJoinList {
    val failing = AtomicReference<Exception?>(null)
    val calls = AtomicInteger()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun ListJoinRequests(): GrpcCall<ListJoinRequestsRequest, ListJoinRequestsResponse> {
            val call = real.ListJoinRequests()
            return object : GrpcCall<ListJoinRequestsRequest, ListJoinRequestsResponse> by call {
                override suspend fun execute(request: ListJoinRequestsRequest): ListJoinRequestsResponse {
                    failing.get()?.let {
                        calls.incrementAndGet()
                        throw it
                    }
                    return call.execute(request)
                }
            }
        }
    }
}

private class FailingLog {
    val failNext = AtomicReference<Exception?>(null)
    val always = AtomicReference<Exception?>(null)
    val failed = AtomicInteger()
    val onlyRoom = AtomicReference<ByteString?>(null)
    val onceRequestsAreListed = AtomicReference<Exception?>(null)

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun ListJoinRequests(): GrpcCall<ListJoinRequestsRequest, ListJoinRequestsResponse> {
            val call = real.ListJoinRequests()
            return object : GrpcCall<ListJoinRequestsRequest, ListJoinRequestsResponse> by call {
                override suspend fun execute(request: ListJoinRequestsRequest): ListJoinRequestsResponse = call.execute(request).also { listed ->
                    if (listed.requests.isNotEmpty()) onceRequestsAreListed.getAndSet(null)?.let(failNext::set)
                }
            }
        }

        override fun GetLog(): GrpcCall<GetLogRequest, GetLogResponse> {
            val call = real.GetLog()
            return object : GrpcCall<GetLogRequest, GetLogResponse> by call {
                override suspend fun execute(request: GetLogRequest): GetLogResponse {
                    val refusal = always.get()?.takeIf { onlyRoom.get().let { it == null || it == request.group_id } }
                    (failNext.getAndSet(null) ?: refusal)?.let {
                        failed.incrementAndGet()
                        throw it
                    }
                    return call.execute(request)
                }
            }
        }
    }
}

private fun logsRead(real: RoomServiceClient, into: MutableList<ByteString>): RoomServiceClient = object : RoomServiceClient by real {
    override fun GetLog(): GrpcCall<GetLogRequest, GetLogResponse> {
        val call = real.GetLog()
        return object : GrpcCall<GetLogRequest, GetLogResponse> by call {
            override suspend fun execute(request: GetLogRequest): GetLogResponse {
                into += request.group_id
                return call.execute(request)
            }
        }
    }
}

private fun serverAnswer(status: GrpcStatus, reason: String, wait: Duration? = null): GrpcException {
    val metadata = wait?.let { mapOf("retry_after_ms" to it.inWholeMilliseconds.toString()) }.orEmpty()
    val info = AnyMessage.pack(ErrorInfo(reason = reason, domain = "fresence", metadata = metadata))
    return GrpcException(status, "message", Status(code = status.code, details = listOf(info)).encode(), null)
}

private class RefusedCommits {
    val refuse = AtomicReference<GrpcException?>(null)
    val welcomesOnly = AtomicBoolean(false)
    val refused = AtomicInteger()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendCommit(): GrpcCall<SendCommitRequest, SendCommitResponse> {
            val call = real.SendCommit()
            return object : GrpcCall<SendCommitRequest, SendCommitResponse> by call {
                override suspend fun execute(request: SendCommitRequest): SendCommitResponse {
                    refuse.get()?.takeIf { !welcomesOnly.get() || request.welcomes.isNotEmpty() }?.let {
                        refused.incrementAndGet()
                        throw it
                    }
                    return call.execute(request)
                }
            }
        }
    }
}

class RoomsMembershipScenarioTest {
    @Test
    fun aCommitTheServerRefusesForGoodDoesNotFreezeTheLogOfItsRoom() = membershipScenario {
        val refused = RefusedCommits()
        val ann = harness.device("Ann", wrapRoomService = refused::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        ann.settled(room) { v -> v.members.size == 2 }

        refused.refuse.set(serverAnswer(GrpcStatus.RESOURCE_EXHAUSTED, "room_log_quota"))
        assertFailsWith<ClientError.Limit> { ann.core.rooms.setName(room, "Supper") }
        assertEquals(1, refused.refused.get(), "a limit is not a lost race")
        bob.leave(room)
        runCatching { ann.core.rooms.refresh() }

        val head = checkNotNull(bob.identity.crypto.cursor(room.bytes.toByteArray()))
        assertEquals(head, ann.identity.crypto.cursor(room.bytes.toByteArray()))
    }

    @Test
    fun aWelcomeQuotaRefusalDoesNotStopTheNextKick() = membershipScenario {
        val refused = RefusedCommits()
        val ann = harness.device("Ann", wrapRoomService = refused::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        ann.settled(room) { v -> v.members.size == 2 }

        refused.welcomesOnly.set(true)
        refused.refuse.set(serverAnswer(GrpcStatus.RESOURCE_EXHAUSTED, "welcome_quota"))
        harness.person("Cleo").join(ann.invite(room, maxUses = 1, ttl = TTL))
        ann.log.awaitCount(1, "info:rooms_join_answer_failed")
        ann.core.rooms.kick(room, bob.account())

        ann.settled(room) { v -> v.members.size == 1 }
    }

    @Test
    fun aWelcomeRefusedAsMalformedIsNotSentOverAndOver() = membershipScenario {
        val refused = RefusedCommits()
        val ann = harness.device("Ann", wrapRoomService = refused::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")

        refused.welcomesOnly.set(true)
        refused.refuse.set(serverAnswer(GrpcStatus.INVALID_ARGUMENT, "malformed"))
        harness.person("Cleo").join(ann.invite(room, maxUses = 1, ttl = TTL))
        ann.log.awaitCount(1, "info:rooms_join_answer_failed")

        assertTrue(refused.refused.get() < 4, "sent ${refused.refused.get()} times")
    }

    @Test
    fun aCommitAnsweredWithAnInternalErrorStaysStagedAndIsSentAgain() = membershipScenario {
        val refused = RefusedCommits()
        val ann = harness.device("Ann", wrapRoomService = refused::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        ann.settled(room) { v -> v.members.size == 2 }

        refused.refuse.set(serverAnswer(GrpcStatus.INTERNAL, "store_failed"))
        assertFailsWith<ClientError.Failed> { ann.core.rooms.setName(room, "Supper") }
        refused.refuse.set(null)
        runCatching { ann.core.rooms.refresh() }
        runCatching { bob.core.rooms.refresh() }

        val head = checkNotNull(ann.identity.crypto.cursor(room.bytes.toByteArray()))
        assertEquals(head, bob.identity.crypto.cursor(room.bytes.toByteArray()))
    }

    @Test
    fun aLogFetchThatFailsOnANoticeIsRetriedWithoutAnotherNotice() = membershipScenario {
        val failing = FailingLog()
        val notices = HeldNotices()
        val ann = harness.device("Ann", wrapRoomService = failing::wrap, wrapStream = notices::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        ann.settled(room) { v -> v.members.size == 2 }
        val opens = notices.opens.value

        failing.always.set(java.io.IOException("log fetch dropped"))
        bob.leave(room)
        withContext(Dispatchers.Default) { withTimeout(PATIENCE) { notices.opens.first { it > opens } } }
        failing.always.set(null)

        ann.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && it.members.size == 1 } }
    }

    @Test
    fun aGroupTheServerKeepsTimingOutDoesNotEndTheStreamOfEveryRoom() = membershipScenario {
        val failing = FailingLog()
        val notices = HeldNotices()
        val ann = harness.device("Ann", wrapRoomService = failing::wrap, wrapStream = notices::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        ann.settled(room) { v -> v.members.size == 2 }
        val opens = notices.opens.value

        failing.always.set(serverAnswer(GrpcStatus.DEADLINE_EXCEEDED, "slow"))
        bob.leave(room)

        ann.log.awaitCount(1, "warn:delivery_retry_gave_up")
        assertEquals(opens, notices.opens.value)
    }

    @Test
    fun aJoinAnswerTheServerIsUnavailableForIsRetriedWithoutEndingTheStream() = membershipScenario {
        val refused = RefusedCommits()
        val notices = HeldNotices()
        val ann = harness.device("Ann", wrapRoomService = refused::wrap, wrapStream = notices::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val opens = notices.opens.value

        refused.refuse.set(serverAnswer(GrpcStatus.UNAVAILABLE, "overloaded"))
        val cleo = harness.person("Cleo")
        cleo.join(link)
        ann.log.awaitCount(1, "info:rooms_join_answer_failed")
        refused.refuse.set(null)

        cleo.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && !it.joining } }
        assertEquals(opens, notices.opens.value)
    }

    @Test
    fun aLogFetchTheServerFailsIsRetriedWithoutAnotherNotice() = membershipScenario {
        val failing = FailingLog()
        val ann = harness.device("Ann", wrapRoomService = failing::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        ann.settled(room) { v -> v.members.size == 2 }

        failing.failNext.set(serverAnswer(GrpcStatus.INTERNAL, "store_failed"))
        bob.leave(room)

        ann.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && it.members.size == 1 } }
    }

    @Test
    fun aRoomRefusedWithAWaitIsNotAskedAgainByTheNoticesThatFollow() = membershipScenario {
        val failing = FailingLog()
        val notices = HeldNotices()
        val ann = harness.device("Ann", wrapRoomService = failing::wrap, wrapStream = notices::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val cleo = harness.joined(ann, "Cleo", room)
        ann.settled(room) { v -> v.members.size == 3 }
        val other = ann.createRoom("Lunch")
        val dan = harness.joined(ann, "Dan", other)
        ann.settled(other) { v -> v.members.size == 2 }

        failing.onlyRoom.set(room.bytes)
        failing.always.set(serverAnswer(GrpcStatus.RESOURCE_EXHAUSTED, "rate_limited", 5.seconds))
        bob.leave(room)
        ann.log.awaitCount(1, "warn:rooms_group_failed")
        cleo.leave(room)
        // Notices are applied in order: the other room read means the second notice of the refused one was applied.
        dan.leave(other)
        ann.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == other && it.members.size == 1 } }
        assertEquals(1, failing.failed.get(), "asked again inside the wait")
        failing.always.set(null)

        ann.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && it.members.size == 1 } }
    }

    @Test
    fun aJoinAnswerRefusedWithAWaitIsSentWithoutAnotherNotice() = membershipScenario {
        val failing = FailingLog()
        val ann = harness.device("Ann", wrapRoomService = failing::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)

        failing.onceRequestsAreListed.set(serverAnswer(GrpcStatus.RESOURCE_EXHAUSTED, "rate_limited", 1.seconds))
        val cleo = harness.person("Cleo").also { it.join(link) }

        cleo.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && !it.joining } }
        assertEquals(1, failing.failed.get())
    }

    @Test
    fun aNoticeThatKeepsFailingIsGivenUpWithoutEndingTheStream() = membershipScenario {
        val joins = FailingJoinList()
        val notices = HeldNotices()
        val ann = harness.device("Ann", wrapRoomService = joins::wrap, wrapStream = notices::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        harness.joined(ann, "Bob", room)
        ann.settled(room) { v -> v.members.size == 2 }
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val opens = notices.opens.value

        joins.failing.set(serverAnswer(GrpcStatus.INTERNAL, "store_failed"))
        harness.person("Cleo").join(link)

        ann.log.awaitCount(1, "warn:delivery_retry_gave_up")
        assertEquals(opens, notices.opens.value)
    }

    @Test
    fun aLeaveReadFromTheLogBeforeItsNoticeIsStillCommitted() = membershipScenario {
        val notices = HeldNotices()
        val ann = harness.device("Ann", wrapStream = notices::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        ann.settled(room) { v -> v.members.size == 2 }

        notices.held.value = true
        bob.leave(room)
        ann.core.rooms.onJoinRequest()
        notices.held.value = false

        ann.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && it.members.size == 1 } }
    }

    @Test
    fun theLastAdminLeavingMakesTheOldestMemberAdmin() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val cleo = harness.joined(ann, "Cleo", room)
        val bobAccount = bob.account()
        val cleoAccount = cleo.account()

        ann.leave(room)

        val seen = cleo.settled(room) { v -> v.members.size == 2 && v.members.any { it.admin } }
        assertTrue(seen.members.single { it.account == bobAccount }.admin)
        assertTrue(seen.members.none { it.account == cleoAccount && it.admin })
        val onBob = bob.settled(room) { v -> v.members.size == 2 && v.members.any { it.admin } }
        assertTrue(onBob.members.single { it.account == bobAccount }.admin)
    }

    @Test
    fun fiveAccountsLeavingAtOnceEndWithNoRoomOnAnyDevice() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val others = listOf("Bob", "Cleo", "Dan", "Eve").map { harness.joined(ann, it, room) }
        val everyone = listOf(ann) + others

        everyone.map { async { it.leave(room) } }.awaitAll()
        repeat(3) { everyone.forEach { it.core.rooms.refresh() } }

        everyone.forEach { it.noRoom(room) }
    }

    @Test
    fun aWelcomeServedAgainAfterTheUserLeftCreatesNoRoom() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val served = ServedWelcomes()
        val bob = harness.device("Bob", wrapRoomService = served::wrap).also { it.createAccount("Bob") }
        bob.join(ann.invite(room, maxUses = 3, ttl = TTL))
        bob.settled(room) { !it.joining }
        val delivered = served.seen.filter { it.group_id == room.bytes }
        assertTrue(delivered.isNotEmpty())

        bob.leave(room)
        bob.noRoom(room)
        served.replay.set(delivered)
        repeat(3) { bob.core.rooms.refresh() }

        bob.noRoom(room)
        assertNull(bob.core.rooms.state.value.rooms[room]?.policy)
    }

    @Test
    fun aWelcomeOfAnotherAccountForARequestedRoomIsRefusedAndTheRoomStaysUnjoined() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val eve = harness.person("Eve")
        val eveRoom = eve.createRoom("Elsewhere")
        val served = ServedWelcomes()
        val bob = harness.device("Bob", wrapRoomService = served::wrap).also { it.createAccount("Bob") }
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        ann.stop()
        bob.join(link)
        served.relabel.set(room.bytes)

        bob.join(eve.invite(eveRoom, maxUses = 1, ttl = TTL))
        eve.settled(eveRoom) { it.members.size == 2 }
        repeat(3) { bob.core.rooms.refresh() }

        assertNull(bob.core.rooms.state.value.rooms[room]?.policy)
        assertTrue(bob.awaitModel { m -> m.rooms.any { it.id == room } }.rooms.single { it.id == room }.joining)
    }

    @Test
    fun aPersonOnAUsedUpInviteIsToldInsteadOfWaitingForever() = membershipScenario {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        harness.person("Bob").join(link)
        ann.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && it.members.size == 2 } }
        ann.core.rooms.refresh()

        val cleo = harness.person("Cleo")
        assertFailsWith<ClientError.NotFound> { cleo.join(link) }
    }

    @Test
    fun ofTwoPeopleWaitingForTheLastUseOfAnInviteOneIsToldItIsGone() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        ann.stop()
        val waiting = listOf("Bob", "Cleo").map { name -> harness.person(name).also { it.join(link) } }

        harness.device("Ann again", home = ann.home)

        val ends = waiting.map { guest ->
            guest.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && (it.refused || !it.joining) } }.rooms.single { it.id == room }
        }
        assertEquals(1, ends.count { it.refused }, "$ends")
    }

    @Test
    fun aPersonWaitingOnAnInviteRevokedByHandIsToldItIsGone() = membershipScenario {
        val unanswered = FailingJoinList()
        val ann = harness.device("Ann", wrapRoomService = unanswered::wrap).also { it.createAccount("Ann") }
        val room = ann.createRoom("Dinner")
        unanswered.failing.set(IOException("request held"))
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val bob = harness.person("Bob").also { it.join(link) }

        val invite = ann.awaitModel { m -> m.rooms.any { it.id == room && it.invites.size == 1 } }.rooms.single { it.id == room }.invites.single()
        ann.core.revokeInvite(room, invite.seq)

        bob.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && it.refused } }
    }

    @Test
    fun aKickedPersonOnAnInviteMadeBeforeTheKickIsToldTheyCannotJoin() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 3, ttl = TTL)
        val bob = harness.person("Bob").also { it.join(link) }
        ann.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && it.members.size == 2 } }
        bob.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && !it.joining } }
        ann.core.rooms.kick(room, bob.account())
        bob.noRoom(room)

        bob.join(link)

        bob.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && it.refused } }
    }

    @Test
    fun aPersonOnTheInviteOfADemotedAdminIsLetInWhereMembersInvite() = membershipScenario {
        val (cleo, room) = harness.joinsAfterTheInviter { ann, bob, room -> ann.core.rooms.setRole(room, bob, Role.MEMBER) }
        assertEquals(3, cleo.settled(room) { !it.joining }.members.size)
    }

    @Test
    fun aPersonOnTheInviteOfSomeoneKickedSinceIsTold() = membershipScenario {
        val (cleo, room) = harness.joinsAfterTheInviter { ann, bob, room -> ann.core.rooms.kick(room, bob) }
        cleo.awaitModel(PATIENCE) { m -> m.rooms.any { it.id == room && it.refused } }
    }

    @Test
    fun aCommitTheOthersWouldRefuseIsNotSentAndTheRoomStaysUsable() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)

        assertFailsWith<ClientError.Failed> { ann.core.rooms.setRole(room, ann.account(), Role.MEMBER) }

        ann.core.rooms.setName(room, "Supper")
        assertNull(bob.settled(room) { it.name == RoomName("Supper") }.broken)
        assertNull(ann.settled(room).broken)
    }

    @Test
    fun aPersonWhoseRequestOutlivedEveryInviteIsToldWithoutARefusalFromTheServer() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        ann.stop()
        val clock = WallJumpClock()
        val bob = harness.device("Bob", clock = clock).also { it.createAccount("Bob") }
        bob.join(link)

        clock.by = 30.days
        assertTrue(bob.settled(room).let { it.joining && !it.refused })

        clock.by = 32.days
        bob.settled(room) { it.refused }
    }

    @Test
    fun aServerWithoutTheRefusalMethodKeepsTheRequestAndAnswersTheOthers() = membershipScenario {
        harness.answersPastRefusal("/fresence.rooms.v1.RoomService/NoSuchMethod")
    }

    @Test
    fun aServerThatAnswers404ToTheRefusalKeepsTheRequestAndAnswersTheOthers() = membershipScenario {
        harness.answersPastRefusal("/fresence.rooms.v1.NoSuchService/RefuseJoin")
    }

    @Test
    fun aJoinerWithTwoDevicesIsAddedThroughTheOnlineOneAndTheOfflineOneJoinsWhenBack() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val desktop = harness.person("Bob")
        val phone = harness.device("Bob phone")
        phone.joinAccountOf(desktop)
        desktop.stop()

        phone.join(ann.invite(room, maxUses = 1, ttl = TTL))
        phone.settled(room) { !it.joining }

        val back = harness.device("Bob desktop again", home = desktop.home)
        assertEquals(2, back.settled(room) { !it.joining }.members.size)
    }

    @Test
    fun aStickerPutInOneRoomDoesNotReadTheLogOfAnyOtherRoom() = scenario {
        val read = CopyOnWriteArrayList<ByteString>()
        val ann = harness.device("Ann", wrapRoomService = { logsRead(it, read) }).also { it.createAccount("Ann") }
        val here = ann.createRoom("Here")
        val there = ann.createRoom("There")
        val bob = harness.joined(ann, "Bob", here).account()
        ann.awaitModel { model -> model.cards[here]?.get(bob) != null && model.cards[there] != null }
        read.clear()

        val note = StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 100, 400, 150))
        ann.core.stick(here, bob, Sticker(paper = Paper.PAPER_YELLOW, items = listOf(note)))

        assertTrue(here.bytes in read, "the written room is read back")
        assertTrue(there.bytes !in read, "the other room has nothing new")
    }

    @Test
    fun aKickedPersonIsLeftARemovalNamingTheRoom() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)

        ann.core.rooms.kick(room, bob.account())
        bob.noRoom(room)

        assertEquals(mapOf(room to "Dinner"), bob.core.rooms.state.value.removed)
    }

    @Test
    fun theModelNamesTheRoomAKickedPersonWasRemovedFromUntilDismissed() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)

        ann.core.rooms.kick(room, bob.account())
        bob.awaitModel { it.removedFrom == mapOf(room to RoomName("Dinner")) }
        bob.core.dismissRemoval(room)

        bob.awaitModel { it.removedFrom.isEmpty() }
    }

    @Test
    fun aKickWhileTheAppWasClosedLeavesARemovalAtTheNextStart() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)
        val account = bob.account()
        bob.stop()
        ann.core.rooms.kick(room, account)

        val back = harness.device("Bob again", home = bob.home)
        back.noRoom(room)

        assertEquals(mapOf(room to "Dinner"), back.core.rooms.state.value.removed)
    }

    @Test
    fun leavingLeavesNoRemoval() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val bob = harness.joined(ann, "Bob", room)

        bob.leave(room)
        ann.settled(room) { it.members.size == 1 }
        bob.noRoom(room)

        assertEquals(emptyMap(), bob.core.rooms.state.value.removed)
    }

    @Test
    fun leavingEveryRoomTakesBackAJoinThatStillWaits() = membershipScenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Dinner")
        val link = ann.invite(room, maxUses = 1, ttl = TTL)
        val before = ann.identity.crypto.epoch(room.bytes.toByteArray())
        ann.kill()
        val bob = harness.person("Bob")
        bob.join(link)

        bob.rooms.leaveAll(guard = null)
        val back = harness.device("Ann again", home = ann.home)
        repeat(2) {
            back.core.rooms.refresh()
            bob.core.rooms.refresh()
        }

        back.settled(room) { it.members.size == 1 }
        assertTrue(back.identity.crypto.epoch(room.bytes.toByteArray()) > before, "Ann never answered the request")
        bob.noRoom(room)
    }

    @Test
    fun leavingOnALinkedDeviceLeavesNoRemoval() = membershipScenario {
        val phone = harness.person("Ann")
        val tablet = harness.device("tablet")
        tablet.joinAccountOf(phone)
        val host = harness.person("Bob")
        val room = host.createRoom("Dinner")
        phone.join(host.invite(room, maxUses = 1, ttl = TTL))
        phone.settled(room) { !it.joining }
        tablet.settled(room) { !it.joining }

        tablet.leave(room)
        host.settled(room) { it.members.size == 1 }
        phone.noRoom(room)

        assertEquals(emptyMap(), phone.core.rooms.state.value.removed)
    }

    @Test
    fun leavingARoomAloneRightAfterLinkingADeviceRemovesItThereToo() = membershipScenario {
        val phone = harness.person("Ann")
        val room = phone.createRoom("Friends")
        val tablet = harness.device("tablet")
        tablet.joinAccountOf(phone)
        tablet.settled(room) { !it.joining }

        phone.leave(room)

        phone.noRoom(room)
        tablet.noRoom(room)
        assertNull(tablet.identity.crypto.cursor(room.bytes.toByteArray()))
        assertEquals(emptyMap(), tablet.core.rooms.state.value.removed)
    }

    @Test
    fun leavingARoomAloneBeforeTheLinkedDeviceTookItsWelcomeLeavesItWithoutTheRoom() = membershipScenario {
        val phone = harness.person("Ann")
        val tablet = harness.device("tablet")
        tablet.joinAccountOf(phone)
        tablet.stop()
        val room = phone.createRoom("Friends")
        phone.core.rooms.refresh()
        assertEquals(2, phone.identity.crypto.members(room.bytes.toByteArray()).size)

        phone.leave(room)

        val back = harness.device("tablet again", home = tablet.home)
        back.noRoom(room)
        assertNull(back.identity.crypto.cursor(room.bytes.toByteArray()))
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
