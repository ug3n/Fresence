package app.fresence.ui.connection

import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountId
import app.fresence.model.Agent
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.Connection
import app.fresence.model.GoneReason
import app.fresence.model.MediaId
import app.fresence.model.NoticeId
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.RoomName
import app.fresence.model.RoomView
import app.fresence.model.ServerNoticeView
import app.fresence.model.StickerId
import app.fresence.model.UploadId
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.sampleModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val Unfinished = setOf(
    PendingKind.Delete,
    PendingKind.Audience,
    PendingKind.Notify,
)

internal class Stage(clock: DemoClock) : Agent by SampleAgent(clock) {
    val state = MutableStateFlow(sampleModel(clock.now()))
    val retried = mutableListOf<PendingWrite>()
    var retryFails: ClientError? = null

    override val model: StateFlow<AppModel> = state

    override suspend fun retryPending(write: PendingWrite) {
        retried += write
        retryFails?.let { throw it }
        state.update { m -> m.copy(pending = m.pending.map { if (it == write) it.copy(state = PendingState.Sending(0f)) else it }) }
    }

    override suspend fun cancelPending(write: PendingWrite) {
        if (write.kind in Unfinished) throw ClientError.NotAllowed("pending_not_cancellable")
        state.update { m -> m.copy(pending = m.pending - write) }
    }

    fun connection(value: Connection) = state.update { it.copy(connection = value) }

    fun pending(vararg writes: PendingWrite) = state.update { it.copy(pending = writes.toList()) }

    override suspend fun markNoticeRead(id: NoticeId) = state.update { m ->
        m.copy(serverNotice = m.serverNotice?.let { if (it.id == id) it.copy(read = true) else it })
    }

    fun notice(value: ServerNoticeView?) = state.update { it.copy(serverNotice = value) }
}

class ConnectionStateTest : MainClockTest() {
    private val clock = DemoClock()
    private val stage = Stage(clock)
    private val photo = PendingWrite(PendingKind.Photo, PendingTarget.Upload(UploadId("u1"), setOf(Sample.friends)), PendingState.Waiting)
    private val delete = PendingWrite(PendingKind.Delete, PendingTarget.Media(MediaId(ByteArray(16) { 1 }.toByteString())), PendingState.Waiting)

    private fun TestScope.state() = closing(ConnectionState(stage, clock)).also { runCurrent() }

    @Test
    fun openingOneHeaderPanelClosesTheOther() = runTestOnMain {
        val host = ConnectionPanelHost(state())
        host.noticeOpen = true
        host.open = true
        assertTrue(host.open)
        assertFalse(host.noticeOpen)

        host.noticeOpen = true
        assertTrue(host.noticeOpen)
        assertFalse(host.open)

        host.open = false
        assertTrue(host.noticeOpen)
    }

    @Test
    fun aTwoSecondDropShowsNoIcon() = runTestOnMain {
        val state = state()
        stage.connection(Connection.NoNetwork)
        runCurrent()
        advanceTimeBy(2.seconds)
        assertNull(state.ui.value.trouble)
        assertFalse(state.ui.value.flagged)

        stage.connection(Connection.Connected)
        runCurrent()
        advanceTimeBy(10.seconds)
        assertNull(state.ui.value.trouble)
        assertFalse(state.ui.value.flagged)

        stage.connection(Connection.Connecting)
        runCurrent()
        advanceTimeBy(TroubleGrace + 1.seconds)
        assertEquals(Trouble.CONNECTING, state.ui.value.trouble)
        assertTrue(state.ui.value.flagged)

        stage.connection(Connection.Connected)
        runCurrent()
        assertNull(state.ui.value.trouble)
        assertFalse(state.ui.value.flagged)
    }

    private fun AppModel.inFriends(change: (RoomView) -> RoomView) = copy(rooms = rooms.map { if (it.id == Sample.friends) change(it) else it })

    private fun RoomView.forking(account: AccountId) = copy(members = members.map { it.copy(forked = it.account == account) })

    @Test
    fun aDivergedRoomAndAForkedMemberFlagTheConnectionIcon() = runTestOnMain {
        val state = state()
        assertEquals(emptyList(), state.ui.value.warnings)
        assertNull(state.ui.value.glyph())

        stage.state.update { m -> m.inFriends { it.forking(Sample.jonas).copy(diverged = "epoch_tag_mismatch") } }
        runCurrent()

        assertEquals(
            listOf(ServerWarning.Diverged(Sample.friends, "Friends"), ServerWarning.MemberFork(Sample.jonas, "Jonas")),
            state.ui.value.warnings,
        )
        assertTrue(state.ui.value.flagged)
        assertEquals(ConnectionGlyph.WARNING, state.ui.value.glyph())
    }

    @Test
    fun aForkOfMyOwnAccountIsNamedAsMineOnceForAllRooms() = runTestOnMain {
        val state = state()
        stage.state.update { m -> m.copy(rooms = m.rooms.map { it.forking(Sample.me) }) }
        runCurrent()
        assertEquals(listOf<ServerWarning>(ServerWarning.OwnFork), state.ui.value.warnings)
    }

    @Test
    fun aNetworkTroubleIsShownBeforeAWarning() = runTestOnMain {
        val state = state()
        stage.state.update { m -> m.inFriends { it.copy(diverged = "epoch_tag_mismatch") } }
        stage.connection(Connection.NoNetwork)
        runCurrent()
        advanceTimeBy(TroubleGrace + 1.seconds)
        assertEquals(ConnectionGlyph.NO_NETWORK, state.ui.value.glyph())
    }

    @Test
    fun eachConnectionStateNamesItsTrouble() = runTestOnMain {
        val state = state()
        assertNull(state.ui.value.trouble)

        stage.connection(Connection.Connecting)
        runCurrent()
        advanceTimeBy(TroubleGrace + 1.seconds)
        assertEquals(Trouble.CONNECTING, state.ui.value.trouble)
        assertNull(state.ui.value.offlineSince)

        stage.connection(Connection.NoNetwork)
        runCurrent()
        assertEquals(Trouble.NO_NETWORK, state.ui.value.trouble)

        val since = clock.now() - 40.seconds
        stage.connection(Connection.ServerDown(since))
        runCurrent()
        assertEquals(Trouble.SERVER_DOWN, state.ui.value.trouble)
        assertEquals(since, state.ui.value.offlineSince)
    }

    @Test
    fun aServerNeverReachedOutranksConnectingButNotAKnownCause() = runTestOnMain {
        val state = state()
        stage.connection(Connection.Connecting)
        runCurrent()
        advanceTimeBy(TroubleGrace + 1.seconds)
        stage.state.update { it.copy(me = null) }
        runCurrent()

        state.account(AccountProblem.Offline)
        assertEquals(Trouble.UNREACHED, state.ui.value.trouble)
        assertNull(state.ui.value.account)

        stage.connection(Connection.NoNetwork)
        runCurrent()
        assertEquals(Trouble.NO_NETWORK, state.ui.value.trouble)

        stage.connection(Connection.Connected)
        runCurrent()
        assertEquals(Trouble.UNREACHED, state.ui.value.trouble)

        state.account(null)
        assertNull(state.ui.value.trouble)
    }

    @Test
    fun aRefusedAccountStaysThroughAClosedPanelUntilTheAccountArrives() = runTestOnMain {
        val state = state()
        val me = stage.state.value.me
        stage.state.update { it.copy(me = null) }
        runCurrent()
        var retries = 0

        listOf(AccountProblem.Limited(25.minutes), AccountProblem.Failed).forEach { problem ->
            state.account(problem) { retries++ }
            state.acknowledgeProblem()
            assertEquals(problem, state.ui.value.account)
            assertTrue(state.ui.value.flagged)
            state.retryAccount()
        }
        assertEquals(2, retries)

        stage.state.update { it.copy(me = me) }
        runCurrent()
        assertNull(state.ui.value.account)
        assertFalse(state.ui.value.flagged)
    }

    @Test
    fun theDataAgeCountsFromTheLastServerMessage() = runTestOnMain {
        val state = state()
        assertNull(state.dataAge())
        stage.state.update { it.copy(syncedAt = clock.now() - 90.seconds) }
        runCurrent()
        assertEquals(90.seconds, state.dataAge())
        clock.advance(30.seconds)
        assertEquals(120.seconds, state.dataAge())
    }

    @Test
    fun aFailedWriteKeepsTheIconWithTheNetworkUp() = runTestOnMain {
        val state = state()
        val failed = photo.copy(state = PendingState.Failed(ClientError.Failed("media_too_large")))
        stage.pending(failed)
        runCurrent()
        advanceTimeBy(TroubleGrace + 1.seconds)

        assertNull(state.ui.value.trouble)
        assertTrue(state.ui.value.failed)
        assertTrue(state.ui.value.flagged)
        assertFalse(state.ui.value.idle)

        state.cancel(state.ui.value.rows.single())
        runCurrent()
        assertFalse(state.ui.value.flagged)
        assertTrue(state.ui.value.idle)
    }

    @Test
    fun aDeleteRowCannotBeCancelled() = runTestOnMain {
        val state = state()
        stage.connection(Connection.NoNetwork)
        stage.pending(photo, delete)
        runCurrent()
        advanceTimeBy(TroubleGrace + 1.seconds)

        val rows = state.ui.value.rows.associateBy { it.write.kind }
        assertFalse(rows.getValue(PendingKind.Delete).canCancel)
        assertTrue(rows.getValue(PendingKind.Photo).canCancel)
    }

    @Test
    fun aPostWaitingForSpaceOnTheServerOffersNeitherRetryNorCancel() = runTestOnMain {
        val state = state()
        val posted = PendingTarget.Media(MediaId(ByteArray(16) { 3 }.toByteString()))
        val full = PendingState.Held(ClientError.Limit("room_log_server_quota", null))
        stage.pending(PendingWrite(PendingKind.Photo, posted, full))
        runCurrent()

        val row = state.ui.value.rows.single()
        assertFalse(row.canRetry)
        assertFalse(row.canCancel)
    }

    @Test
    fun aStickerLifetimeOrAccountRowCanBeCancelledOnlyBeforeItsSendStarts() = runTestOnMain {
        val state = state()
        val media = PendingTarget.Media(MediaId(ByteArray(16) { 2 }.toByteString()))
        val sticker = PendingTarget.Sticker(Sample.friends, null)
        val waiting = listOf(
            PendingWrite(PendingKind.Sticker, sticker, PendingState.Waiting),
            PendingWrite(PendingKind.StickerRemoval, sticker, PendingState.Waiting),
            PendingWrite(PendingKind.Account, PendingTarget.Account, PendingState.Waiting),
            PendingWrite(PendingKind.Avatar, PendingTarget.Avatar("avatar".toByteArray().toByteString()), PendingState.Waiting),
        )
        stage.pending(*waiting.toTypedArray())
        runCurrent()
        val offered = state.ui.value.rows.filter { it.canCancel }.map { it.write.kind }.toSet()
        assertEquals(setOf(PendingKind.Sticker, PendingKind.Avatar), offered, "a waiting removal or profile change has no cancel")

        stage.pending(*waiting.map { it.copy(state = PendingState.Failed(ClientError.NotAllowed("refused"))) }.toTypedArray())
        runCurrent()
        assertTrue(state.ui.value.rows.all { it.canCancel })

        stage.pending(*waiting.map { it.copy(state = PendingState.Failed(ClientError.UpgradeRequired("9.9"))) }.toTypedArray())
        runCurrent()
        assertEquals(offered, state.ui.value.rows.filter { it.canCancel }.map { it.write.kind }.toSet(), "an upgrade is not a refusal")

        stage.pending(*waiting.map { it.copy(state = PendingState.Failed(ClientError.Gone(GoneReason.DeviceRevoked))) }.toTypedArray())
        runCurrent()
        assertEquals(offered, state.ui.value.rows.filter { it.canCancel }.map { it.write.kind }.toSet(), "nor is a session taken away")

        stage.pending(*waiting.map { it.copy(state = PendingState.Sending(0f)) }.toTypedArray())
        runCurrent()
        assertTrue(state.ui.value.rows.none { it.canCancel })
    }

    @Test
    fun anUploadHeldByAServerLimitOffersRetryAndCancelWithoutCountingAsFailed() = runTestOnMain {
        val state = state()
        stage.pending(photo.copy(state = PendingState.Held(ClientError.Limit("media_server_quota", null))))
        runCurrent()

        val row = state.ui.value.rows.single()
        assertTrue(row.canRetry && row.canCancel)
        assertFalse(state.ui.value.failed)
    }

    @Test
    fun aFullOwnStorageMarksTheIconAsFailedAndAFullServerDoesNot() = runTestOnMain {
        val state = state()
        stage.pending(photo.copy(state = PendingState.Held(ClientError.Limit("media_quota", null))))
        runCurrent()

        assertEquals(ConnectionGlyph.FAILED, state.ui.value.glyph())
        assertTrue(state.ui.value.flagged)

        stage.pending(photo.copy(state = PendingState.Held(ClientError.Limit("media_server_quota", null))))
        advanceTimeBy(TroubleGrace)
        runCurrent()

        assertEquals(ConnectionGlyph.WAITING, state.ui.value.glyph())
    }

    @Test
    fun anUnreadableOrOversizedFileOffersCancelOnly() = runTestOnMain {
        val state = state()
        val unreadable = photo.copy(state = PendingState.Failed(ClientError.Failed("media_unreadable")))
        val oversized = photo.copy(
            target = PendingTarget.Upload(UploadId("u2"), setOf(Sample.friends)),
            state = PendingState.Failed(ClientError.Limit("media_too_large", null)),
        )
        stage.pending(unreadable, oversized)
        runCurrent()

        assertTrue(state.ui.value.rows.all { it.failed && !it.canRetry && it.canCancel })
    }

    @Test
    fun aRefusedWriteKeptInTheOutboxOffersRetryAndRemove() = runTestOnMain {
        val state = state()
        val refused = PendingState.Failed(ClientError.Limit("too_large", null))
        stage.pending(
            PendingWrite(PendingKind.Account, PendingTarget.Account, PendingState.Failed(ClientError.Failed("account_data_too_large"))),
            PendingWrite(PendingKind.Sticker, PendingTarget.Sticker(Sample.friends, StickerId("a".encodeUtf8())), refused),
            PendingWrite(PendingKind.StickerRemoval, PendingTarget.Sticker(Sample.friends, null), refused),
        )
        runCurrent()

        assertEquals(3, state.ui.value.rows.size)
        assertTrue(state.ui.value.rows.all { it.canRetry && it.canCancel })
    }

    @Test
    fun aRefusedJoinCannotBeRetried() = runTestOnMain {
        val state = state()
        val join = PendingWrite(
            PendingKind.Join,
            PendingTarget.Join("https://fresence.example.com/j#abc", Sample.weekend, RoomName("Lisbon trip"), clock.now()),
            PendingState.Failed(ClientError.NotFound("invite_gone")),
        )
        stage.pending(join)
        runCurrent()

        assertFalse(state.ui.value.rows.single().canRetry)
        assertTrue(state.ui.value.rows.single().canCancel)
    }

    @Test
    fun aWriteDoneInTwoSecondsShowsNoIcon() = runTestOnMain {
        val state = state()
        stage.pending(photo)
        runCurrent()
        advanceTimeBy(2.seconds)
        assertFalse(state.ui.value.flagged)

        stage.pending()
        runCurrent()
        advanceTimeBy(10.seconds)
        assertFalse(state.ui.value.flagged)

        stage.pending(delete)
        runCurrent()
        advanceTimeBy(TroubleGrace + 1.seconds)
        assertTrue(state.ui.value.flagged)
        assertFalse(state.ui.value.failed)
    }

    @Test
    fun healthyUploadsStayOutOfThePanelAndBringNoIcon() = runTestOnMain {
        val state = state()
        fun upload(id: String, sends: PendingState) = photo.copy(target = PendingTarget.Upload(UploadId(id), setOf(Sample.friends)), state = sends)
        val failed = upload("failed", PendingState.Failed(ClientError.Failed("media_rejected")))

        stage.pending(upload("sending", PendingState.Sending(0.4f)), upload("queued", PendingState.Waiting).copy(kind = PendingKind.Clip))
        runCurrent()
        advanceTimeBy(TroubleGrace + 1.seconds)
        assertEquals(emptyList(), state.ui.value.rows)
        assertFalse(state.ui.value.flagged)

        stage.pending(failed, upload("queued", PendingState.Waiting))
        runCurrent()
        assertEquals(listOf(failed), state.ui.value.rows.map { it.write })

        stage.connection(Connection.NoNetwork)
        runCurrent()
        advanceTimeBy(TroubleGrace + 1.seconds)
        assertEquals(2, state.ui.value.rows.size)

        stage.connection(Connection.Connected)
        runCurrent()
        assertEquals(listOf(failed), state.ui.value.rows.map { it.write })
    }

    @Test
    fun retryAndCancelActOnTheirOwnRow() = runTestOnMain {
        val state = state()
        val failed = photo.copy(state = PendingState.Failed(ClientError.Offline))
        stage.pending(failed, delete)
        runCurrent()
        val photoRow = state.ui.value.rows.first { it.write.kind == PendingKind.Photo }
        assertTrue(photoRow.canRetry)

        state.retry(photoRow)
        runCurrent()
        assertEquals(listOf(failed), stage.retried)
        assertEquals(listOf(PendingKind.Delete), state.ui.value.rows.map { it.write.kind })
        assertFalse(state.ui.value.failed)

        state.cancel(state.ui.value.rows.single())
        runCurrent()
        assertEquals(listOf(PendingKind.Delete), state.ui.value.rows.map { it.write.kind })
        val deleteRow = state.ui.value.rows.single()
        assertEquals(mapOf(deleteRow.key to ClientError.NotAllowed("pending_not_cancellable")), state.ui.value.failures)
        state.cancel(deleteRow)
        assertTrue(state.ui.value.failures.isEmpty())
    }

    @Test
    fun aFailedCancelIsNamedByItsRowAndLeavesWithTheRow() = runTestOnMain {
        val state = state()
        stage.pending(delete)
        runCurrent()
        val row = state.ui.value.rows.single()

        state.cancel(row)
        runCurrent()
        assertEquals(setOf(row.key), state.ui.value.failures.keys)

        stage.pending()
        runCurrent()
        assertTrue(state.ui.value.failures.isEmpty())
    }
}
