package app.fresence.client.identity

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestHome
import app.fresence.client.TestPace
import app.fresence.client.WallJumpClock
import app.fresence.client.awaitModel
import app.fresence.client.delivery.refusedWith
import app.fresence.client.joinAndWait
import app.fresence.client.rpc.REASON_EPOCH_MOVED
import app.fresence.client.rpc.REASON_GROUP_NOT_FOUND
import app.fresence.client.rpc.RequestNotSent
import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.pause
import app.fresence.client.scenario
import app.fresence.model.AccountLeaving
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.GoneReason
import app.fresence.model.REASON_DELETION_CANCELLED
import app.fresence.model.REASON_PROVISION_EXPIRED
import app.fresence.model.RoomId
import app.fresence.model.SessionState
import app.fresence.model.wire
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcStatus
import fresence.content.v1.Card
import fresence.errors.v1.ErrorReason
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.ReceiveProvisionRequest
import fresence.identity.v1.ReceiveProvisionResponse
import fresence.local.v1.RemovalReason
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendMessageRequest
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import okio.ByteString
import org.junit.ClassRule
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration
import com.squareup.wire.Instant as WireInstant

private val pace = TestPace()

private enum class Request { Chain, Close, RoomLog, RoomCommit, RoomPost, RoomLeave }

private val ACCOUNT_SERVICE = setOf(Request.Chain, Request.Close)
private val ROOM_SERVICE = setOf(Request.RoomLog, Request.RoomCommit, Request.RoomPost, Request.RoomLeave)

private fun SendMessageRequest.name() = if (slot.size == 0 && read_seq == null) Request.RoomLeave else Request.RoomPost

private class Line {
    @Volatile
    var down = emptySet<Request>()

    @Volatile
    var cutOnceARoomIsLeft = false

    @Volatile
    var loseTheAnswerOfTheClose = false

    @Volatile
    var refuseLeave: () -> Unit = {}

    @Volatile
    var onLeaveStored: () -> Unit = {}

    @Volatile
    var failTheCodeCheck = false

    @Volatile
    var failLeaveOf: (ByteString) -> Boolean = { false }

    @Volatile
    var timeOfTheRelay: (WireInstant?) -> WireInstant? = { it }
    val sent = CopyOnWriteArrayList<Request>()
    val takenOut = CopyOnWriteArrayList<ByteString>()
    val closeStored = CompletableDeferred<Unit>()

    fun accounts(real: AccountServiceClient) = object : AccountServiceClient by real {
        override fun AppendLink() = overLine(real.AppendLink()) { Request.Close }

        override fun GetChain() = overLine(real.GetChain()) { Request.Chain }

        override fun ReceiveProvision(): GrpcCall<ReceiveProvisionRequest, ReceiveProvisionResponse> {
            val call = real.ReceiveProvision()
            return object : GrpcCall<ReceiveProvisionRequest, ReceiveProvisionResponse> by call {
                override suspend fun execute(request: ReceiveProvisionRequest): ReceiveProvisionResponse {
                    if (failTheCodeCheck) throw refusedWith(GrpcStatus.UNAVAILABLE, "")
                    return call.execute(request).let { it.copy(server_time = timeOfTheRelay(it.server_time)) }
                }
            }
        }
    }

    fun letTheRelayRunAheadBy(duration: Duration) {
        timeOfTheRelay = { it?.plus(duration.toJavaDuration()) }
    }

    fun rooms(real: RoomServiceClient) = object : RoomServiceClient by real {
        override fun GetLog() = overLine(real.GetLog()) { Request.RoomLog }

        override fun SendCommit() = overLine(real.SendCommit()) { Request.RoomCommit }

        override fun SendMessage() = overLine(real.SendMessage()) { it.name() }

        override fun LeaveGroup() = overLine(real.LeaveGroup()) { Request.RoomLeave }
    }

    fun leavingSent() = sent.filter { it == Request.Close || it == Request.RoomLeave }

    private fun <Q : Any, R : Any> overLine(call: GrpcCall<Q, R>, nameOf: (Q) -> Request) = object : GrpcCall<Q, R> by call {
        override suspend fun execute(request: Q): R {
            val name = nameOf(request)
            if (name in down) throw IOException("unreachable").apply { addSuppressed(RequestNotSent()) }
            if (name == Request.RoomLeave) refuseLeave()
            if (name == Request.RoomLeave && request is SendMessageRequest && failLeaveOf(request.group_id)) {
                throw refusedWith(GrpcStatus.UNAVAILABLE, "")
            }
            sent += name
            if (request is SendCommitRequest) takenOut += request.meta?.removed.orEmpty().map { it.device_id }
            return call.execute(request).also {
                if (cutOnceARoomIsLeft && name == Request.RoomLeave) down = Request.entries.toSet()
                if (name == Request.RoomLeave) onLeaveStored()
                if (loseTheAnswerOfTheClose && name == Request.Close) {
                    down = Request.entries.toSet()
                    closeStored.complete(Unit)
                    throw IOException("answer lost")
                }
            }
        }
    }
}

private class LateClock(private val real: CoreClock = WallJumpClock()) : CoreClock {
    @Volatile
    var by = Duration.ZERO

    override fun now() = real.now() + by

    override fun monotonic() = real.monotonic() + by
}

private fun NextHarness.ann(line: Line, home: TestHome = TestHome(), clock: CoreClock = WallJumpClock()) =
    device("ann", home = home, clock = clock, wrapAccountService = line::accounts, wrapRoomService = line::rooms)

private suspend fun NextHarness.startedOver(gone: TestDevice, line: Line, clock: CoreClock): TestDevice {
    gone.stop()
    val erased = ann(line, gone.home, clock)
    erased.editConfig { it.copy(removed = RemovalReason.REMOVAL_REASON_UNSPECIFIED) }
    erased.stop()
    return ann(line, gone.home, clock)
}

private class InARoom(val ann: TestDevice, val room: RoomId, val bob: TestDevice) {
    fun membersAt(device: TestDevice) = device.model.value.rooms.single { it.id == room }.members.size

    suspend fun awaitMembersAtBob(count: Int) = bob.awaitModel { m -> m.rooms.single { it.id == room }.members.size == count }
}

private suspend fun NextHarness.annInBobsRoom(line: Line, down: Set<Request> = emptySet()): InARoom {
    val ann = ann(line).also { it.createAccount("Ann") }
    val bob = device("bob").also { it.createAccount("Bob") }
    val room = bob.createRoom("Home")
    ann.joinAndWait(bob.invite(room, 1, 1.days))
    return InARoom(ann, room, bob).also {
        it.awaitMembersAtBob(2)
        line.sent.clear()
        line.down = down
    }
}

private suspend fun TestDevice.awaitLeaving(step: AccountLeaving?) = awaitModel { it.accountLeaving == step }

private suspend fun TestDevice.awaitDeletionPutOff() = log.awaitCount(1, "info:account_deletion_waits")

private suspend fun TestDevice.awaitDeleted() =
    assertEquals(SessionState.Gone(GoneReason.AccountDeletedHere), awaitModel { it.session is SessionState.Gone }.session)

private suspend fun TestDevice.awaitServerTime() = core.serverClock.sampled.first { it }

private val CANCELLED = ClientError.NotAllowed(REASON_DELETION_CANCELLED)

class WaitingDeletionScenarioTest {
    @Test
    fun aDeletionConfirmedWithNoNetworkFinishesByItselfWhenTheNetworkIsBack() = scenario {
        val line = Line()
        val at = harness.annInBobsRoom(line, down = ACCOUNT_SERVICE)

        val deleting = async { at.ann.deleteAccountOnceOnline() }
        at.ann.awaitLeaving(AccountLeaving.WAITING)
        pace.advance(1.hours)
        line.down = emptySet()
        deleting.await()

        at.ann.awaitDeleted()
        at.awaitMembersAtBob(1)
    }

    @Test
    fun aDeletionWhoseFirstRoomCouldNotBeReadIsCancelledWithTheAccountAndTheRoomKept() = scenario {
        val line = Line()
        val at = harness.annInBobsRoom(line, down = ROOM_SERVICE)

        pace.held {
            val deleting = async { runCatching { at.ann.deleteAccountOnceOnline() } }
            at.ann.awaitDeletionPutOff()
            at.ann.awaitLeaving(AccountLeaving.WAITING)
            at.ann.cancelAccountDeletion()
            assertEquals(CANCELLED, deleting.await().exceptionOrNull())
        }

        at.ann.awaitLeaving(null)
        line.down = emptySet()
        pace.advance(1.hours)
        assertTrue(at.ann.identity.serverAnswers())
        at.ann.core.rooms.refresh()
        assertEquals(emptyList(), line.leavingSent())
        assertEquals(2, at.membersAt(at.ann))
        assertEquals(2, at.membersAt(at.bob))
    }

    @Test
    fun aRoomWhoseLeaveNeverLeftIsKeptByTheNextPassTheCancelAndARestart() = scenario {
        val line = Line()
        val at = harness.annInBobsRoom(line, down = setOf(Request.RoomLeave))

        pace.held {
            val deleting = async { runCatching { at.ann.deleteAccountOnceOnline() } }
            at.ann.awaitDeletionPutOff()
            at.ann.awaitLeaving(AccountLeaving.WAITING)
            line.down = setOf(Request.Close)
            at.ann.core.rooms.refresh()
            at.ann.cancelAccountDeletion()
            assertEquals(CANCELLED, deleting.await().exceptionOrNull())
        }
        line.down = emptySet()
        at.ann.core.rooms.refresh()
        at.ann.stop()
        val again = harness.ann(line, home = at.ann.home)
        again.awaitModel { it.session == SessionState.Online }
        again.core.rooms.refresh()

        assertEquals(emptyList(), line.leavingSent())
        assertEquals(2, at.membersAt(again))
        assertEquals(2, at.membersAt(at.bob))
    }

    @Test
    fun aLeaveThatMissedTheEpochIsSentAgainAndCanStillBeCancelled() = scenario {
        val line = Line()
        val at = harness.annInBobsRoom(line)
        line.refuseLeave = {
            line.down = setOf(Request.RoomLeave)
            throw refusedWith(GrpcStatus.ABORTED, REASON_EPOCH_MOVED)
        }

        pace.held {
            val deleting = async { runCatching { at.ann.deleteAccountOnceOnline() } }
            at.ann.awaitDeletionPutOff()
            at.ann.awaitLeaving(AccountLeaving.WAITING)
            at.ann.cancelAccountDeletion()
            assertEquals(CANCELLED, deleting.await().exceptionOrNull())
        }
        line.refuseLeave = {}
        line.down = emptySet()
        at.ann.editAccount(null) { it.copy(main_card = Card(name = "Still here")) }
        at.bob.awaitModel { m -> m.cards[at.room].orEmpty().values.any { it.card?.name == "Still here" } }

        assertEquals(emptyList(), line.leavingSent())
        assertEquals(2, at.membersAt(at.bob))
    }

    @Test
    fun aRoomWhoseLeaveWasStoredBeforeARefusalIsMarkedAsLeaving() = scenario {
        val line = Line()
        val at = harness.annInBobsRoom(line)
        line.onLeaveStored = {
            line.down = setOf(Request.Close, Request.RoomLog)
            line.refuseLeave = { throw refusedWith(GrpcStatus.RESOURCE_EXHAUSTED, "") }
            throw refusedWith(GrpcStatus.UNAUTHENTICATED, "")
        }

        val deleting = async { runCatching { at.ann.deleteAccountOnceOnline() } }
        at.ann.awaitDeletionPutOff()

        assertEquals(true, at.ann.core.rooms.state.value.rooms[at.room]?.leaving)
        line.onLeaveStored = {}
        line.refuseLeave = {}
        line.down = emptySet()
        assertEquals(null, deleting.await().exceptionOrNull())
    }

    @Test
    fun aRoomErasedAfterTheServerRefusedItsLeaveIsPastTheCancel() = scenario {
        val line = Line()
        val ann = harness.ann(line).also { it.createAccount("Ann") }
        ann.createRoom("Home")
        line.refuseLeave = { throw refusedWith(GrpcStatus.NOT_FOUND, REASON_GROUP_NOT_FOUND) }
        line.down = setOf(Request.Close)
        val deleting = async { runCatching { ann.deleteAccountOnceOnline() } }

        pace.held {
            ann.awaitDeletionPutOff()
            ann.awaitModel { it.rooms.isEmpty() }
            ann.cancelAccountDeletion()
            assertEquals(AccountLeaving.SENT, ann.model.value.accountLeaving)
        }
        line.down = emptySet()

        assertEquals(null, deleting.await().exceptionOrNull())
        ann.awaitDeleted()
    }

    @Test
    fun aCodeOfTheOwnAccountIsRefusedAndNothingIsSent() = scenario {
        val line = Line()
        val ann = harness.ann(line).also { it.createAccount("Ann") }
        ann.awaitServerTime()
        val own = ann.identity.showAccountCode().code
        line.sent.clear()

        val refused = runCatching { ann.deleteAccountOnceOnline(own.toText()) }.exceptionOrNull()

        assertEquals(ClientError.Failed(ErrorReason.ERROR_REASON_ACCOUNT_EXISTS.wire), refused)
        assertEquals(null, ann.model.value.accountLeaving)
        assertEquals(emptyList(), line.leavingSent())
    }

    @Test
    fun aDeletionThatLeftOneOfTwoRoomsFinishesPastTheCodeAndTheJoinAsksForANewOne() = scenario {
        val line = Line()
        val clock = LateClock()
        val ann = harness.ann(line, clock = clock).also { it.createAccount("Ann") }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        val rooms = listOf("Home", "Work").map { bob.createRoom(it) }
        for (room in rooms) ann.joinAndWait(bob.invite(room, 1, 1.days))
        val other = harness.device("other").also { it.createAccount("Other") }
        ann.awaitServerTime()
        other.awaitServerTime()
        val code = other.identity.showAccountCode().code
        fun membersAtBob(model: AppModel) = rooms.map { id -> model.rooms.single { it.id == id }.members.size }.sorted()
        bob.awaitModel { membersAtBob(it) == listOf(2, 2) }
        line.cutOnceARoomIsLeft = true

        val deleting = async { ann.deleteAccountOnceOnline(code.toText()) }
        bob.awaitModel { membersAtBob(it) == listOf(1, 2) }
        ann.awaitDeletionPutOff()
        clock.by = PROVISION_WINDOW
        line.letTheRelayRunAheadBy(PROVISION_WINDOW)
        val severalDeadlineChecks = 30.seconds
        pace.pause(severalDeadlineChecks)
        ann.cancelAccountDeletion()
        assertEquals(AccountLeaving.SENT, ann.model.value.accountLeaving)
        line.cutOnceARoomIsLeft = false
        line.down = emptySet()
        deleting.await()

        ann.awaitDeleted()
        bob.awaitModel { membersAtBob(it) == listOf(1, 1) }
        other.identity.withdrawCode(code)
        val fresh = harness.startedOver(ann, line, clock)
        val refused = assertFailsWith<ClientError.InvalidCode> { fresh.joinByCode(code.toText()).collect {} }
        assertEquals(REASON_PROVISION_EXPIRED, refused.reason)
    }

    @Test
    fun aRoomTheServerKeepsFailingDoesNotHoldTheDeletion() = scenario {
        val line = Line()
        val ann = harness.ann(line).also { it.createAccount("Ann") }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        val rooms = listOf("Home", "Work").map { bob.createRoom(it) }
        for (room in rooms) ann.joinAndWait(bob.invite(room, 1, 1.days))
        var failing: ByteString? = null
        line.failLeaveOf = { group -> group == (failing ?: group.also { failing = it }) }

        ann.deleteAccountOnceOnline()

        ann.awaitDeleted()
        bob.awaitModel { m -> m.rooms.associate { it.id.bytes to it.members.size } == rooms.associate { it.bytes to if (it.bytes == failing) 2 else 1 } }
    }

    @Test
    fun twoRoomsTheServerFailsForAWhileAreBothLeft() = scenario {
        val line = Line()
        val ann = harness.ann(line).also { it.createAccount("Ann") }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        val rooms = listOf("Home", "Work").map { bob.createRoom(it) }
        for (room in rooms) ann.joinAndWait(bob.invite(room, 1, 1.days))
        line.failLeaveOf = { ann.log.events.count { it == "info:account_deletion_waits" } < 5 }

        ann.deleteAccountOnceOnline()

        ann.awaitDeleted()
        assertTrue("info:rooms_leave_failed" !in ann.log.events, "a room was left behind over the failures of the other")
        bob.awaitModel { m -> m.rooms.all { it.members.size == 1 } }
    }

    @Test
    fun aCodeTheServerCannotCheckLeavesNoRoomBehindAndClosesNothing() = scenario {
        val line = Line()
        val at = harness.annInBobsRoom(line)
        val other = harness.device("other").also { it.createAccount("Other") }
        at.ann.awaitServerTime()
        other.awaitServerTime()
        val code = other.identity.showAccountCode().code
        line.failTheCodeCheck = true
        val deleting = async { runCatching { at.ann.deleteAccountOnceOnline(code.toText()) } }

        at.ann.log.awaitCount(9, "info:account_deletion_waits")

        assertTrue("info:rooms_leave_failed" !in at.ann.log.events, "a room was left behind over the check of the code")
        assertEquals(emptyList(), line.leavingSent())
        pace.held {
            at.ann.awaitLeaving(AccountLeaving.WAITING)
            at.ann.cancelAccountDeletion()
            assertEquals(CANCELLED, deleting.await().exceptionOrNull())
        }
    }

    @Test
    fun aDeletionCancelledBeforeTheCloseKeepsTheRequestToJoinARoom() = scenario {
        val line = Line()
        val ann = harness.ann(line).also { it.createAccount("Ann") }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        val link = bob.invite(bob.createRoom("Home"), 1, 1.days)
        bob.kill()
        ann.join(link)
        line.sent.clear()
        line.down = setOf(Request.Close)
        val deleting = async { runCatching { ann.deleteAccountOnceOnline() } }

        pace.held {
            ann.awaitDeletionPutOff()
            ann.awaitLeaving(AccountLeaving.WAITING)
            ann.cancelAccountDeletion()
            assertEquals(CANCELLED, deleting.await().exceptionOrNull())
        }

        line.down = emptySet()
        assertEquals(emptyList(), line.leavingSent())
        assertTrue(ann.awaitModel { it.accountLeaving == null }.rooms.single().joining, "the request to join went with the cancelled deletion")
    }

    @Test
    fun aCancelledDeletionNeverTakesTheOtherOwnDeviceOutOfARoom() = scenario {
        val line = Line()
        val ann = harness.ann(line).also { it.createAccount("Ann") }
        val laptop = harness.device("laptop").also { it.joinAccountOf(ann) }
        val room = ann.createRoom("Home")
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        bob.joinAndWait(ann.invite(room, 1, 1.days))
        val bobAccount = checkNotNull(bob.awaitModel { it.me != null }.me).account
        laptop.awaitModel { m -> m.rooms.any { it.id == room && !it.joining && it.members.size == 2 } }
        line.down = setOf(Request.RoomCommit)
        val deleting = async { runCatching { ann.deleteAccountOnceOnline() } }
        pace.held {
            ann.awaitDeletionPutOff()
            ann.awaitLeaving(AccountLeaving.WAITING)
            ann.cancelAccountDeletion()
            assertEquals(CANCELLED, deleting.await().exceptionOrNull())
        }
        line.down = emptySet()

        ann.core.kick(room, bobAccount)

        laptop.awaitModel { m -> m.rooms.single { it.id == room }.members.size == 1 }
        val bobDevice = checkNotNull(bob.model.value.me).device.bytes
        assertEquals(setOf(bobDevice), line.takenOut.toSet())
    }

    @Test
    fun aRoomTheOtherOwnDeviceCouldNotBeTakenOutOfIsLeftBeforeTheAccountCloses() = scenario {
        val line = Line()
        val ann = harness.ann(line).also { it.createAccount("Ann") }
        val laptop = harness.device("laptop").also { it.joinAccountOf(ann) }
        val bob = harness.device("bob").also { it.createAccount("Bob") }
        val room = bob.createRoom("Home")
        ann.joinAndWait(bob.invite(room, 1, 1.days))
        laptop.awaitModel { m -> m.rooms.any { it.id == room && !it.joining } }
        line.sent.clear()
        line.down = setOf(Request.RoomCommit)

        val deleting = async { ann.deleteAccountOnceOnline() }
        ann.log.awaitCount(1, "info:account_deletion_waits", "info:rooms_leave_failed")
        line.down = emptySet()
        deleting.await()

        assertEquals(Request.RoomCommit, line.sent.first { it == Request.RoomCommit || it == Request.Close })
    }

    @Test
    fun aCloseWhoseAnswerWasLostStaysSentPastTheCancelAndTheCodeAndEndsDeleted() = scenario {
        val line = Line()
        val clock = LateClock()
        val ann = harness.ann(line, clock = clock).also { it.createAccount("Ann") }
        val other = harness.device("other").also { it.createAccount("Other") }
        ann.awaitServerTime()
        other.awaitServerTime()
        val code = other.identity.showAccountCode().code
        line.loseTheAnswerOfTheClose = true

        val deleting = async { ann.deleteAccountOnceOnline(code.toText()) }
        line.closeStored.await()
        clock.by = PROVISION_WINDOW
        val severalDeadlineChecks = 30.seconds
        pace.pause(severalDeadlineChecks)
        ann.cancelAccountDeletion()
        assertEquals(AccountLeaving.SENT, ann.model.value.accountLeaving)
        line.loseTheAnswerOfTheClose = false
        line.down = emptySet()
        deleting.await()

        ann.awaitDeleted()
    }

    @Test
    fun anAppClosedWhileTheDeletionWaitedKeepsTheAccountAndSendsNothing() = scenario {
        val line = Line()
        val at = harness.annInBobsRoom(line, down = ACCOUNT_SERVICE)
        val deleting = async { runCatching { at.ann.deleteAccountOnceOnline() } }
        at.ann.awaitLeaving(AccountLeaving.WAITING)

        at.ann.stop()
        deleting.await()
        line.down = emptySet()
        val again = harness.ann(line, home = at.ann.home)
        again.awaitModel { it.session == SessionState.Online && it.rooms.any { room -> room.id == at.room } }
        pace.advance(1.hours)
        assertTrue(again.identity.serverAnswers())

        assertEquals(null, again.model.value.accountLeaving)
        assertEquals(emptyList(), line.leavingSent())
        assertEquals(2, at.membersAt(at.bob))
    }

    @Test
    fun aCodeDeadByTheTimeOfTheRelayKeepsTheAccountAndAnOlderServerWithoutItLetsTheLinkGoOn() = scenario {
        val line = Line()
        val ann = harness.ann(line).also { it.createAccount("Ann") }
        val other = harness.device("other").also { it.createAccount("Other") }
        ann.awaitServerTime()
        other.awaitServerTime()
        val code = other.identity.showAccountCode().code.toText()
        line.sent.clear()
        line.letTheRelayRunAheadBy(PROVISION_WINDOW)

        pace.held {
            val refused = runCatching { ann.deleteAccountOnceOnline(code) }.exceptionOrNull()
            assertEquals(ClientError.InvalidCode(REASON_PROVISION_EXPIRED), refused)
        }
        assertEquals(emptyList(), line.leavingSent())
        ann.awaitLeaving(null)

        ann.core.serverClock.learn(other.core.serverClock.now())
        line.timeOfTheRelay = { null }
        ann.deleteAccountOnceOnline(code)

        ann.awaitDeleted()
    }

    @Test
    fun aPlainDeletionWithNoNetworkStillFailsAtOnce() = scenario {
        val line = Line()
        val ann = harness.ann(line).also { it.createAccount("Ann") }
        line.down = ACCOUNT_SERVICE

        assertFailsWith<ClientError.Offline> { ann.deleteAccount() }

        assertEquals(null, ann.model.value.accountLeaving)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = pace, quick = true)
    }
}
