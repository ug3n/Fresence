package app.fresence.client.delivery

import app.fresence.client.SeededRunner
import app.fresence.client.identity.AccountWrite
import app.fresence.client.rooms.RoomReason
import app.fresence.client.store.OutboxStore
import app.fresence.client.store.errorOf
import app.fresence.mls.CommitIntent
import app.fresence.mls.MlsException
import app.fresence.mls.Processed
import app.fresence.mls.Refusal
import app.fresence.model.ClientError
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.content.v1.AccountContent
import fresence.content.v1.AccountEntry
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.Layout
import fresence.content.v1.Note
import fresence.content.v1.PhotosTile
import fresence.content.v1.Place
import fresence.content.v1.PrivateContent
import fresence.content.v1.SavedCard
import fresence.content.v1.Sticker
import fresence.content.v1.TileRecord
import fresence.content.v1.TileRecords
import fresence.content.v1.Tombstone
import fresence.content.v1.Widget
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.runner.RunWith
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private fun named(name: String) = Content(card = Card(name = name))

private fun sticker(id: String) = Content(note = Note(sticker = Sticker(id = id.encodeUtf8())))

private fun accountNamed(name: String) = Content(account = AccountEntry(name = "main_card", content = AccountContent(main_card = Card(name = name))))

private fun glasses(vararg ids: String) =
    Content(tile_records = TileRecords("water", "2027-03", "phone".encodeUtf8(), 0, ids.map { TileRecord(id = it.encodeUtf8()) }))

private fun unreachable() = GrpcException(GrpcStatus.UNAVAILABLE, "x", null, null)

private const val ROOM = "room"
private const val CARD = "card"

private fun savedCard(card: SavedCard) =
    Content(account = AccountEntry(name = "saved_cards", key = CARD, private_content = PrivateContent(saved_cards = mapOf(CARD to card))))

private fun roomCard(card: Card?) =
    Content(account = AccountEntry(name = "room_cards", key = ROOM, content = card?.let { AccountContent(room_cards = mapOf(ROOM to it)) }))

private fun tile(id: String, row: Int) = Widget(id = id, place = Place(row = row, cols = 2, rows = 1), photos = PhotosTile())

private fun cardOf(vararg tiles: Widget) = Card(layout = Layout(detail = tiles.toList()))

// The edit is made with the server out of reach, so its row waits.
private suspend fun Rig.queueOffline(write: AccountWrite): ContentWriter {
    accountGroup = true
    catchUps = {}
    sendFailure[0] = unreachable()
    return writer().also { it.writeAll(group, listOf(write)) }
}

private fun Rig.sentRecords(): Int = mls.records().count { it.key.decodeToString().startsWith("app/sent/") }

@OptIn(ExperimentalCoroutinesApi::class)
private fun TestScope.resend(writer: ContentWriter) {
    backgroundScope.launch { writer.run() }
    advanceTimeBy(1.minutes)
    runCurrent()
}

private fun Rig.intake(writer: ContentWriter) = ContentIntake(
    env.log,
    content,
    { true },
    { accountGroup },
    forgotten = writer::forgotten,
    departing = writer::departing,
    unaddressed = writer::unaddress,
)

private suspend fun Rig.waiting(vararg contents: Content): ContentWriter {
    catchUps = {}
    sendFailure[0] = unreachable()
    return writer().also { writer -> contents.forEach { writer.write(group, it) } }
}

private fun OutboxStore.rows(): List<Pair<String?, ClientError?>> = state.value.writes.map {
    Content.ADAPTER.decode(it.content).note?.sticker?.id?.utf8() to it.refused?.let(::errorOf)
}

private fun notSent(id: String) = id to ClientError.NotFound(RoomReason.NOT_FOUND)

private suspend fun Rig.leaveRoom(writer: ContentWriter) = intake(writer).gone(group) { crypto.deleteGroup(group) }

private fun Rig.takeOutOnTheNextSend(writer: ContentWriter) {
    val sendsBefore = sends
    sendFailure[0] = refusedWith(GrpcStatus.PERMISSION_DENIED, "device_removed")
    catchUps = { if (sends > sendsBefore) leaveRoom(writer) }
}

@RunWith(SeededRunner::class)
class ContentResendTest {
    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun aServerOutOfReachForAnHourIsAskedAFewDozenTimesAndGetsTheWriteOnceItAnswers() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.waiting(named("Bob"))
        val before = rig.sends

        backgroundScope.launch { writer.run() }
        advanceTimeBy(1.hours)
        val asked = rig.sends - before
        rig.sendFailure[0] = null
        rig.catchUps = { rig.echoLastSent() }
        advanceTimeBy(5.minutes)
        runCurrent()

        assertTrue(asked in 10..40, "asked $asked times in an hour")
        assertEquals(emptyList(), rig.rows())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun theWritesOfTenRoomsLeaveTogetherAfterAShortOutage() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.waiting()
        repeat(10) { room ->
            val group = "room $room".encodeToByteArray()
            rig.crypto.createGroup(group)
            writer.write(group, named("Bob"))
        }

        backgroundScope.launch { writer.run() }
        advanceTimeBy(2.seconds)
        rig.sendFailure[0] = null
        advanceTimeBy(10.seconds)
        runCurrent()

        assertEquals(10, rig.sentNames.size)
    }

    @Test
    fun aWriteMadeAfterLeavingIsNotSentOnceTheDeviceRejoins() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.leaveRoom(writer)

        runCatching { writer.write(rig.group, named("Bob")) }
        rig.crypto.createGroup(rig.group)
        resend(writer)

        assertEquals(0, rig.sends)
    }

    @Test
    fun aRepeatMadeAfterLeavingIsNotSentOnceTheDeviceRejoins() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.read(1, named("Bob"))
        val logged = rig.content.all(rig.group.toByteString()).single()
        val writer = rig.writer()
        rig.leaveRoom(writer)

        writer.repeat(logged)
        rig.crypto.createGroup(rig.group)
        resend(writer)

        assertEquals(0, rig.sends)
    }

    @Test
    fun aWriteIntoARoomJustLeftReachesTheCallerAsNotFound() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.leaveRoom(writer)

        assertFailsWith<ClientError.NotFound> { writer.write(rig.group, named("Bob")) }
    }

    @Test
    fun aWriteCutOffByLeavingItsRoomReachesTheCallerAsNotFound() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.hold = CompletableDeferred()
        rig.sendFailure[0] = unreachable()
        val written = backgroundScope.async { runCatching { writer.write(rig.group, named("Bob")) } }
        runCurrent()

        rig.leaveRoom(writer)
        rig.hold.complete(Unit)

        assertIs<ClientError.NotFound>(written.await().exceptionOrNull())
    }

    @Test
    fun aWriteThatFailsBeforeItsLeftRoomIsDeletedReachesTheCallerAsNotFound() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.hold = CompletableDeferred()
        rig.sendFailure[0] = unreachable()
        val written = backgroundScope.async { runCatching { writer.write(rig.group, named("Bob")) } }
        runCurrent()

        rig.intake(writer).gone(rig.group) {
            rig.hold.complete(Unit)
            runCurrent()
            rig.crypto.deleteGroup(rig.group)
        }

        assertIs<ClientError.NotFound>(written.await().exceptionOrNull())
    }

    @Test
    fun aWriteStillWaitingToLeaveWhenItsRoomIsLeftReachesTheCallerAsNotFound() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.hold = CompletableDeferred()
        backgroundScope.launch { writer.write(rig.group, named("Ann")) }
        runCurrent()
        val written = backgroundScope.async { runCatching { writer.write(rig.group, named("Bob")) } }
        runCurrent()

        rig.leaveRoom(writer)
        rig.hold.complete(Unit)

        assertIs<ClientError.NotFound>(written.await().exceptionOrNull())
    }

    @Test
    fun aWriteMadeWhileItsRoomIsBeingLeftIsRefused() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.sendFailure[0] = unreachable()
        val writer = rig.writer()
        var written: Deferred<Result<Unit>>? = null

        rig.intake(writer).gone(rig.group) {
            written = backgroundScope.async { runCatching { writer.write(rig.group, named("Bob")) } }
            runCurrent()
            rig.crypto.deleteGroup(rig.group)
        }

        assertIs<ClientError.NotFound>(written?.await()?.exceptionOrNull())
        assertEquals(emptyList(), rig.rows())
    }

    @Test
    fun aQueuedWriteOfARoomStillHeldIsSentAfterAnotherRoomIsLeft() = runTest {
        val rig = Rig(this).also { it.start() }
        val other = "other".encodeToByteArray()
        rig.crypto.createGroup(other)
        rig.catchUps = {}
        rig.sendFailure[0] = unreachable()
        val writer = rig.writer()
        writer.write(rig.group, named("Bob"))

        writer.forgotten(other)
        rig.crypto.deleteGroup(other)
        rig.sendFailure[0] = null
        resend(writer)

        assertEquals(listOf<String?>("Bob"), rig.sentNames.takeLast(1))
    }

    @Test
    fun recordsQueuedOfflineAreSentAfterTheDeviceLostTheAccountGroupAndCameBack() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.queueOffline(AccountWrite(glasses("a")))

        rig.leaveRoom(writer)
        val kept = writer.unsentRecords(rig.group)
        rig.crypto.createGroup(rig.group)
        rig.sendFailure[0] = null
        rig.departed.clear()
        resend(writer)

        assertEquals(listOf(glasses("a").tile_records), kept)
        assertEquals(listOf(glasses("a")), rig.departed)
    }

    @Test
    fun recordsSentButNotReadBackAreSentAgainAfterTheDeviceLostTheAccountGroup() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        rig.catchUps = {}
        val writer = rig.writer()
        writer.queue(rig.group, glasses("a"))
        resend(writer)

        rig.leaveRoom(writer)
        rig.crypto.createGroup(rig.group)
        writer.wake()
        advanceTimeBy(1.minutes)
        runCurrent()

        assertEquals(listOf(glasses("a"), glasses("a")), rig.departed)
    }

    @Test
    fun recordsStillOnTheirWayWhenTheDeviceLostTheAccountGroupAreSentAgain() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        rig.catchUps = {}
        rig.hold = CompletableDeferred()
        val writer = rig.writer()
        writer.queue(rig.group, glasses("a"))
        resend(writer)

        rig.leaveRoom(writer)
        rig.hold.complete(Unit)
        runCurrent()
        rig.crypto.createGroup(rig.group)
        writer.wake()
        advanceTimeBy(1.minutes)
        runCurrent()

        assertEquals(listOf(glasses("a"), glasses("a")), rig.departed)
    }

    @Test
    fun aNameChangeQueuedOfflineEndsWithTheAccountGroup() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.queueOffline(AccountWrite(savedCard(SavedCard())))

        rig.leaveRoom(writer)

        assertEquals(emptyList(), rig.outbox.state.value.writes)
    }

    @Test
    fun aWriteIntoARoomTheDeviceRejoinedIsSent() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.leaveRoom(writer)
        rig.crypto.createGroup(rig.group)

        writer.write(rig.group, named("Bob"))

        assertEquals(listOf<String?>("Bob"), rig.sentNames)
    }

    @Test
    fun aWriteQueuedAfterTheDeviceLeftItsRoomDoesNotStayQueued() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.crypto.deleteGroup(rig.group)

        assertFalse(writer.writeOrThrow(rig.group, named("Bob")))
        resend(writer)

        assertEquals(emptyList(), rig.rows())
    }

    @Test
    fun publishingIntoARoomLeftWhileTheSendIsOutIsNotAFailure() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.hold = CompletableDeferred()
        rig.sendFailure[0] = unreachable()
        val written = backgroundScope.async { writer.writeOrThrow(rig.group, named("Bob")) }
        runCurrent()

        rig.leaveRoom(writer)
        rig.hold.complete(Unit)

        assertFalse(written.await())
    }

    @Test
    fun aQueuedCardRefusedAsRemovedBeforeTheRemovalIsReadLogsNoFailure() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.waiting(named("Bob"))
        rig.takeOutOnTheNextSend(writer)

        resend(writer)

        assertEquals(2, rig.sends)
        assertEquals(emptyList(), rig.problems.problems())
        assertEquals(emptyList(), rig.rows())
    }

    @Test
    fun aQueuedStickerRefusedAsRemovedBeforeTheRemovalIsReadShowsNotSentLikeAnyDeparture() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.waiting(sticker("a"))
        rig.takeOutOnTheNextSend(writer)

        resend(writer)

        assertEquals(2, rig.sends)
        assertEquals(emptyList(), rig.problems.problems())
        assertEquals(listOf(notSent("a")), rig.outbox.rows())
    }

    @Test
    fun aRepeatQueuedAfterTheDeviceLeftItsRoomDoesNotStayQueued() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.read(1, named("Bob"))
        val logged = rig.content.all(rig.group.toByteString()).single()
        val writer = rig.writer()
        rig.crypto.deleteGroup(rig.group)

        writer.repeat(logged)
        resend(writer)

        assertEquals(emptyList(), rig.rows())
    }

    @Test
    fun aRowLeftQueuedOfflineIsDroppedOnceItsGroupIsGone() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = {}
        rig.sendFailure[0] = unreachable()
        val writer = rig.writer()
        writer.write(rig.group, named("Bob"))
        resend(writer)
        assertEquals(listOf<String?>("Bob"), rig.rows())

        rig.crypto.deleteGroup(rig.group)
        writer.wake()
        runCurrent()

        assertEquals(emptyList(), rig.rows())
    }

    @Test
    fun aWaitingStickerOfALeftRoomShowsNotSentOnceAndNeverGoesAfterARejoin() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = {}
        val writer = rig.writer()
        writer.write(rig.group, sticker("arrived"))
        rig.sendFailure[0] = unreachable()
        val removal = Content(tombstone = Tombstone(removed = sticker("old")))
        listOf(sticker("cat"), sticker("dog"), named("Bob"), removal).forEach { writer.write(rig.group, it) }
        val intake = rig.intake(writer)

        intake.left(rig.group)
        intake.left(rig.group)
        intake.gone(rig.group) { rig.crypto.deleteGroup(rig.group) }
        val told = rig.outbox.rows()
        rig.crypto.createGroup(rig.group)
        rig.sendFailure[0] = null
        val sends = rig.sends
        resend(writer)

        assertEquals(listOf<Pair<String?, ClientError?>>(notSent("cat"), notSent("dog")), told)
        assertEquals(sends, rig.sends)
        assertEquals(told, rig.outbox.rows())
    }

    @Test
    fun aStickerShownAsNotSentStaysAfterARestartUntilDismissed() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.waiting(sticker("cat"))
        rig.intake(writer).left(rig.group)

        assertEquals(listOf<Pair<String?, ClientError?>>(notSent("cat")), rig.storedOutbox().rows())
        writer.discard { true }

        assertEquals(emptyList(), rig.storedOutbox().rows())
    }

    @Test
    fun aStickerLeftQueuedOfflineShowsNotSentOnceItsGroupIsGone() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.waiting(sticker("cat"))
        resend(writer)

        rig.crypto.deleteGroup(rig.group)
        repeat(2) {
            writer.wake()
            runCurrent()
        }

        assertEquals(listOf<Pair<String?, ClientError?>>(notSent("cat")), rig.outbox.rows())
    }

    @Test
    fun aWaitingStickerOfABrokenRoomWaitsUntilThePersonIsOut() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.waiting(sticker("cat"), named("Bob"))
        val intake = rig.intake(writer)

        rig.crypto.deleteGroup(rig.group, Refusal.UNKNOWN_DEVICE)
        intake.gone(rig.group) {}
        resend(writer)
        assertEquals(listOf<Pair<String?, ClientError?>>("cat" to null), rig.outbox.rows())
        intake.left(rig.group)

        assertEquals(listOf<Pair<String?, ClientError?>>(notSent("cat")), rig.outbox.rows())
    }

    @Test
    fun aWriteQueuedAfterItsBrokenRoomWasClearedDoesNotStayQueued() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        rig.crypto.deleteGroup(rig.group, Refusal.UNKNOWN_DEVICE)

        val refusal = assertFailsWith<ClientError.Failed> { writer.write(rig.group, named("Bob")) }
        assertEquals("room_broken", refusal.reason)
        resend(writer)

        assertEquals(emptyList(), rig.rows())
    }

    @Test
    fun aRowItsCallerIsStillSendingIsNotDroppedUnderIt() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.writer()
        backgroundScope.launch { writer.run() }
        runCurrent()
        rig.hold = CompletableDeferred()
        backgroundScope.launch { writer.write(rig.group, named("Bob")) }
        runCurrent()

        rig.crypto.deleteGroup(rig.group)
        writer.wake()
        runCurrent()

        assertEquals(listOf<String?>("Bob"), rig.rows())
    }

    @Test
    fun aRowStaysQueuedWhenItsGroupCannotBeRead() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.read(1, named("Bob"))
        val logged = rig.content.all(rig.group.toByteString()).single()
        val writer = rig.writer()
        rig.cryptoFailure[0] = IllegalStateException("no account on this device")

        writer.repeat(logged)
        resend(writer)

        assertEquals(listOf<String?>("Bob"), rig.rows())
    }

    @Test
    fun aRowStaysQueuedWhileTheAccountGroupIsUnknown() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.signedIn = false
        val writer = rig.writer()
        rig.crypto.deleteGroup(rig.group)

        assertFailsWith<MlsException.UnknownGroup> { writer.writeOrThrow(rig.group, named("Bob")) }
        resend(writer)

        assertEquals(listOf<String?>("Bob"), rig.rows())
    }

    @Test
    fun aWriteIntoAnAccountGroupTheDeviceDoesNotHoldYetStaysQueued() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        val writer = rig.writer()
        rig.crypto.deleteGroup(rig.group)

        assertFailsWith<MlsException.UnknownGroup> { writer.writeOrThrow(rig.group, named("Bob")) }
        resend(writer)

        assertEquals(listOf<String?>("Bob"), rig.rows())
    }

    @Test
    fun aWriteRetriedOfflineIsSealedOnceAndKeepsOneSentRecord() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = {}
        rig.sendFailure[0] = unreachable()
        val writer = rig.writer()

        writer.write(rig.group, named("A"))
        resend(writer)

        assertTrue(rig.sends > 5, "${rig.sends} tries")
        assertEquals(1, rig.requests.map { it.message }.distinct().size)
        assertEquals(1, rig.sentRecords())
        assertEquals(1, rig.crypto.epochSends(rig.group))
    }

    @Test
    fun aWriteStoredByTheServerBeforeTheCallTimedOutGoesAgainAsTheSameBytesAndIsConfirmed() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.failOnce = GrpcException(GrpcStatus.DEADLINE_EXCEEDED, "x", null, null)
        val writer = rig.writer()
        val echoes = mutableListOf<Processed>()
        rig.catchUps = {
            if (rig.sends >= 2 && echoes.isEmpty()) {
                val echo = rig.crypto.process(rig.group, 1, rig.requests.last().message.toByteArray(), AcceptAll)
                echoes += echo
                writer.confirmed(rig.group, checkNotNull(assertIs<Processed.OwnMessage>(echo).plaintext))
            }
        }

        writer.write(rig.group, named("A"))
        resend(writer)

        assertEquals(2, rig.sends)
        assertEquals(rig.requests[0].message, rig.requests[1].message)
        assertEquals(emptyList(), rig.rows())
        assertEquals(0, rig.sentRecords())
        assertEquals(null, rig.content.attempt(rig.requests[0].group_id, "card"))
    }

    @Test
    fun aWriteSentAfterLaterOnesStillOpensForAPeerAndIsSealedAgainOnlyPastItsWindow() = runTest {
        for (later in listOf(4, 5)) {
            val rig = Rig(this).also { it.start() }
            val peer = rig.addPeer()
            rig.catchUps = {}
            rig.failOnce = unreachable()
            val writer = rig.writer()
            writer.write(rig.group, sticker("late"))
            repeat(later) { writer.write(rig.group, sticker("$it")) }

            resend(writer)

            val (first, resent) = rig.requests.first() to rig.requests.last()
            assertEquals(later + 2, rig.sends)
            assertEquals(later < 5, first.message == resent.message, "$later later writes")
            val opened = rig.requests.drop(1).mapIndexed { i, request -> peer.process(rig.group, 10L + i, request.message.toByteArray(), AcceptAll) }
            assertEquals(sticker("late"), Content.ADAPTER.decode(assertIs<Processed.Application>(opened.last()).plaintext))
        }
    }

    @Test
    fun writesReplacedOfflineOrRefusedLeaveNoRecordBehind() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = {}
        rig.sendFailure[0] = unreachable()
        val writer = rig.writer()

        listOf("A", "B", "C").forEach { writer.write(rig.group, named(it)) }

        assertEquals(listOf<String?>("C"), rig.rows())
        assertEquals(1, rig.sentRecords())
        rig.sendFailure[0] = GrpcException(GrpcStatus.INVALID_ARGUMENT, "refused", null, null)
        resend(writer)
        assertEquals(listOf<String?>(), rig.rows())
        assertEquals(0, rig.sentRecords())
    }

    @Test
    fun anEditCutOffWhileSendingItsFirstObjectLeavesNoSealedCopyOfTheValuesItReplaced() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = {}
        rig.sendFailure[0] = unreachable()
        val writer = rig.writer()
        writer.writeAll(rig.group, listOf(named("A"), accountNamed("A")).map { AccountWrite(it) })
        rig.hold = CompletableDeferred()

        val edit = backgroundScope.launch { writer.writeAll(rig.group, listOf(named("B"), accountNamed("B")).map { AccountWrite(it) }) }
        runCurrent()
        edit.cancel()
        runCurrent()

        assertEquals(1, rig.mls.rows("content_attempt").size)
        assertEquals(1, rig.sentRecords())
    }

    @Test
    fun aCardEditWhoseAnswerWasLostIsNotSentOverALaterEdit() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.queueOffline(AccountWrite(accountNamed("Anna"), 1, Card(name = "Ann")))
        val sends = rig.sends
        rig.sendFailure[0] = null
        rig.catchUps = {
            rig.readOwn(2, rig.requests.last())
            rig.read(3, accountNamed("Annie"))
        }

        resend(writer)

        assertEquals(sends, rig.sends)
        assertEquals(emptyList(), rig.outbox.state.value.writes)
    }

    @Test
    fun aQueuedRoomCardEditDoesNotBringBackACardAnotherDeviceReset() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        val before = cardOf(tile("old", 0))
        rig.read(1, roomCard(before))
        val writer = rig.queueOffline(AccountWrite(roomCard(cardOf(tile("old", 0), tile("mine", 1))), 1, before))
        val sends = rig.sends
        rig.sendFailure[0] = null
        rig.catchUps = { rig.read(2, roomCard(null)) }

        resend(writer)

        assertEquals(sends, rig.sends)
        assertEquals(emptyList(), rig.outbox.state.value.writes)
    }

    @Test
    fun aRoomCardCreatedOnTwoDevicesKeepsTheTilesOfBoth() = runTest {
        val rig = Rig(this).also { it.start() }
        val writer = rig.queueOffline(AccountWrite(roomCard(cardOf(tile("mine", 0))), 0, Card()))
        rig.catchUps = { rig.read(2, roomCard(cardOf(tile("theirs", 1)))) }

        resend(writer)

        val queued = Content.ADAPTER.decode(rig.outbox.state.value.writes.single().content)
        val tiles = queued.account?.content?.room_cards?.get(ROOM)?.layout?.detail.orEmpty()
        assertEquals(setOf("mine", "theirs"), tiles.map { it.id }.toSet())
    }

    @Test
    fun aRenameQueuedOfflineKeepsTheCorrectionAnotherDeviceSaved() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.accountGroup = true
        val before = SavedCard(name = "Tokyo", plan = "a tower")
        rig.read(1, savedCard(before))
        val writer = rig.queueOffline(AccountWrite(savedCard(before.copy(name = "Night")), 1, baseSaved = before))
        rig.catchUps = { rig.read(2, savedCard(before.copy(plan = "a taller tower"))) }

        resend(writer)

        val queued = Content.ADAPTER.decode(rig.outbox.state.value.writes.single().content)
        assertEquals(SavedCard(name = "Night", plan = "a taller tower"), queued.account?.private_content?.saved_cards?.get(CARD))
    }

    @Test
    fun aSealedWriteWhoseRowWasLostToAKillLeavesNothingAfterTheNextStart() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = {}
        rig.sendFailure[0] = unreachable()
        val before = rig.writer()
        before.write(rig.group, sticker("lost"))
        before.write(rig.group, named("kept"))
        rig.outbox.edit { box -> box.copy(writes = box.writes.filter { Content.ADAPTER.decode(it.content).note == null }) }

        resend(rig.writer())

        assertEquals(1, rig.mls.rows("content_attempt").size)
        assertEquals(1, rig.sentRecords())
        assertEquals(rig.requests[1].message, rig.requests.last().message)
    }

    @Test
    fun aCommitBetweenTriesSealsTheWriteAgainInTheNewEpoch() = runTest {
        val rig = Rig(this).also { it.start() }
        rig.catchUps = {}
        rig.failOnce = unreachable()
        val writer = rig.writer()
        writer.write(rig.group, named("A"))
        val intent = CommitIntent(add = emptyList(), remove = emptyList(), extensions = null, updatePath = true)
        rig.crypto.process(rig.group, 1, rig.crypto.commit(rig.group, intent).commit, AcceptAll)

        resend(writer)

        val (first, second) = rig.requests
        assertEquals(first.epoch + 1, second.epoch)
        assertNotEquals(first.message, second.message)
        assertEquals(1, rig.sentRecords())
    }
}
