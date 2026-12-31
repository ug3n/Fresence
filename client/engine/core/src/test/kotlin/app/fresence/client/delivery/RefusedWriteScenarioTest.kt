package app.fresence.client.delivery

import app.fresence.client.AWAIT_CEILING
import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.WallJumpClock
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.contract.note
import app.fresence.client.identity.accountGroupId
import app.fresence.client.joinAndWait
import app.fresence.client.rpc.toClientError
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.PendingWrite
import app.fresence.model.RoomId
import app.fresence.model.StickerId
import app.fresence.model.stickerStacks
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.AnyMessage
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.TextTile
import fresence.content.v1.Widget
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.SubscribeRequest
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.consume
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import okio.ByteString
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

private val quota = ClientError.Limit("room_log_quota", null)

private const val SERVER_FULL = "room_log_server_quota"

private val held = PendingState.Held(ClientError.Limit(SERVER_FULL, null))

private val pace = TestPace()

private class RefusedSends(
    private val reason: String = quota.reason,
    private val status: GrpcStatus = GrpcStatus.RESOURCE_EXHAUSTED,
    private val fits: Int = 0,
    private val only: () -> RoomId? = { null },
) {
    val on = AtomicBoolean(false)
    val refused = AtomicInteger()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = real.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    if (on.get() && request.message.size > fits && only().let { it == null || it.bytes == request.group_id }) {
                        refused.incrementAndGet()
                        val info = AnyMessage.pack(ErrorInfo(reason = reason, domain = "fresence"))
                        throw GrpcException(status, "x", Status(code = status.code, details = listOf(info)).encode(), null)
                    }
                    return call.execute(request)
                }
            }
        }
    }
}

private class LostAnswers {
    val on = AtomicBoolean(false)

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = real.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    val answer = call.execute(request)
                    if (on.get()) throw GrpcException(GrpcStatus.UNAVAILABLE, "lost", null, null)
                    return answer
                }
            }
        }
    }
}

private class StalledSends(private val room: () -> RoomId?) {
    val reached = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = real.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    if (room()?.bytes == request.group_id) {
                        reached.complete(Unit)
                        release.await()
                    }
                    return call.execute(request)
                }
            }
        }
    }
}

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

// SOI and a SOF0 header of 640x480, then noise: enough to be taken for a photo.
private fun photo(): LocalFile {
    val header = byteArrayOf(-1, -40, -1, -64, 0, 17, 8, 1, -32, 2, -128, 3, 1, 34, 0, 2, 17, 1, 3, 17, 1)
    val file = File.createTempFile("fresence-refused", ".jpg").apply { deleteOnExit() }
    file.writeBytes(header + Random(1).nextBytes(10_000))
    return LocalFile(file.path)
}

private val PUBLISHER_STALL = 1.seconds

private val SHORT_LIFE = 3.seconds

// A device sends its card again for a joiner. Sent under a refusal, that card would count as one more refused write.
private suspend fun TestDevice.awaitCardResentFor(joiner: TestDevice, room: RoomId) {
    val me = account()
    joiner.awaitModel(30.seconds) { it.cards[room]?.get(me)?.card != null }
}

private suspend fun TestDevice.postHeld(room: RoomId, ttl: Duration): MediaId = pace.held {
    post(photo(), MediaKind.KIND_PHOTO, setOf(room), ttl, notify = false)
    val row = awaitModel(30.seconds) { m -> m.media.uploads.isEmpty() && m.pending.any { it.state is PendingState.Held } }.pending.single()
    (row.target as PendingTarget.Media).id
}

private suspend fun TestDevice.photosHandedOver(into: MutableSet<ByteString>, only: RoomId? = null): Nothing = core.elements.collect { rooms ->
    val devices = rooms.filterKeys { only == null || it == only }.values.flatMap { it.values }.flatMap { it.values }
    devices.flatMap { it.values }.mapNotNullTo(into) { it.photo?.media_id }
}

private fun AppModel.notSent(kind: PendingKind): List<PendingWrite> = pending.filter { it.kind == kind && it.state is PendingState.Failed }

private fun AppModel.photoRowStates(): List<PendingState> = pending.filter { it.kind == PendingKind.Photo }.map { it.state }

private val PendingWrite.sticker: StickerId get() = checkNotNull((target as PendingTarget.Sticker).id)

private fun AppModel.stickersOn(room: RoomId, owner: AccountId): List<StickerId> =
    stickerStacks(room)[owner]?.let { it.shown + it.waiting }.orEmpty().map { StickerId(it.sticker.id) }

// More than the server lets one device open at once.
private const val OPENS_PAST_THE_BURST = 10

// Each call is cancelled before the next one: a call left open keeps one of the host's slots in OkHttp's dispatcher.
private suspend fun firstRefusedSubscribe(client: DeliveryServiceClient): ClientError {
    repeat(OPENS_PAST_THE_BURST) {
        val refused = coroutineScope {
            val (requests, responses) = client.Subscribe().executeIn(this)
            requests.send(SubscribeRequest())
            requests.close()
            responses.consume { receiveCatching().exceptionOrNull() }.also { currentCoroutineContext().job.cancelChildren() }
        }
        if (refused != null) return refused.toClientError()
    }
    error("$OPENS_PAST_THE_BURST streams opened and none was refused")
}

class RefusedWriteScenarioTest {
    @Test
    fun aRefusedSubscribeReachesTheClientWithTheServersRetryAfter() = scenario {
        var client: DeliveryServiceClient? = null
        val ann = harness.device("Ann", wrapStream = { real -> real.also { client = it } }).also { it.createAccount("Ann") }

        val refusal = withTimeout(AWAIT_CEILING) { firstRefusedSubscribe(checkNotNull(client)) }

        assertTrue(refusal is ClientError.Limit, "$refusal")
        assertEquals("stream_rate_limited", refusal.reason)
        assertTrue(checkNotNull(refusal.retryAfter) > Duration.ZERO, "$refusal")
        ann.stop()
    }

    @Test
    fun aStickerTheServerRefusesForGoodStaysAsNotSentUntilTheSenderSendsItAgainOrDeletesIt() = scenario {
        val refusal = RefusedSends()
        val ann = harness.device("Ann", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        val bobId = bob.account()
        ann.awaitModel(30.seconds) { m -> m.rooms.single { it.id == room }.members.size == 2 }

        refusal.on.set(true)
        assertFailsWith<ClientError.Limit> { ann.stick(room, bobId, note("again")) }
        val first = ann.awaitModel { it.notSent(PendingKind.Sticker).size == 1 }.notSent(PendingKind.Sticker).single()
        assertFailsWith<ClientError.Limit> { ann.stick(room, bobId, note("never")) }
        val both = ann.awaitModel { it.notSent(PendingKind.Sticker).size == 2 }
        val second = both.notSent(PendingKind.Sticker).single { it.sticker != first.sticker }
        assertEquals(PendingState.Failed(quota), first.state)
        refusal.on.set(false)

        ann.stop()
        val back = harness.device("Ann again", home = ann.home, wrapRoomService = refusal::wrap)
        back.awaitModel(30.seconds) { m -> m.notSent(PendingKind.Sticker).size == 2 && first.sticker in m.stickersOn(room, bobId) }
        val later = back.stick(room, bobId, note("later"))
        val laterId = StickerId(later.id)
        val seen = bob.awaitModel(30.seconds) { laterId in it.stickersOn(room, bobId) }.stickersOn(room, bobId)
        assertEquals(listOf(laterId), seen, "a refused sticker is not sent by itself")

        back.retryPending(first)
        bob.awaitModel(30.seconds) { first.sticker in it.stickersOn(room, bobId) }
        back.cancelPending(second)
        back.awaitModel(30.seconds) { it.notSent(PendingKind.Sticker).isEmpty() && second.sticker !in it.stickersOn(room, bobId) }
    }

    @Test
    fun anAccountEditTheServerRefusesForGoodStaysAsNotSentAndCanBeDeleted() = scenario {
        val refusal = RefusedSends()
        val ann = harness.device("Ann", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        ann.awaitModel(30.seconds) { it.me?.content?.main_card?.name == "Ann" && it.pending.isEmpty() }

        refusal.on.set(true)
        assertFailsWith<ClientError.Limit> { ann.rename("Anna") }
        val row = ann.awaitModel { it.me?.content?.main_card?.name == "Ann" && it.notSent(PendingKind.Account).size == 1 }
            .notSent(PendingKind.Account).single()

        refusal.on.set(false)
        ann.retryPending(row)
        ann.awaitModel(30.seconds) { it.me?.content?.main_card?.name == "Anna" && it.pending.isEmpty() }

        refusal.on.set(true)
        assertFailsWith<ClientError.Limit> { ann.rename("Annie") }
        ann.cancelPending(ann.awaitModel { it.notSent(PendingKind.Account).size == 1 }.notSent(PendingKind.Account).single())
        ann.awaitModel { it.me?.content?.main_card?.name == "Anna" && it.notSent(PendingKind.Account).isEmpty() }
    }

    @Test
    fun rewritingAnObjectOfTheAccountDoesNotFillItsLog() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val accountLog = accountGroupId(phone.account()).toByteString().hex()
        suspend fun loggedAfterWriting(name: String): Long {
            phone.editAccount(null) { it.copy(feedback_devices = mapOf("one" to name)) }
            phone.awaitModel(30.seconds) { it.pending.isEmpty() }
            return harness.sql("SELECT count(*) FROM rooms.log WHERE group_id = decode('$accountLog', 'hex')").toLong()
        }

        val first = loggedAfterWriting("first")

        assertEquals(List(3) { first }, listOf("second", "third", "fourth").map { loggedAfterWriting(it) })
    }

    @Test
    fun aLinkedComputerGetsTheCardByItselfThoughTheAccountLogWasFullRightAfterTheAdd() =
        aLinkedComputerGetsTheCardAfter("account_log_quota", GrpcStatus.RESOURCE_EXHAUSTED)

    @Test
    fun aLinkedComputerGetsTheCardByItselfThoughTheLogOfAnUnlinkedAccountWasFullRightAfterTheAdd() =
        aLinkedComputerGetsTheCardAfter("account_unlinked", GrpcStatus.PERMISSION_DENIED)

    @Test
    fun aLinkedComputerGetsTheRecordsAndEditsThatFitWhileTheCardIsTooLargeForTheAccountLog() = scenario {
        var accountLog: RoomId? = null
        val refusal = RefusedSends("account_log_quota", fits = 8_000) { accountLog }
        val phone = harness.device("phone", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        accountLog = RoomId(accountGroupId(phone.account()).toByteString())
        val note = Widget(id = "note", place = Place(cols = 2, rows = 1), text = TextTile(text = "x".repeat(20_000)))
        phone.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout(detail = listOf(note)))) }
        phone.editAccount(null) { it.copy(feedback_devices = mapOf("one" to "phone")) }
        phone.awaitModel(30.seconds) { it.pending.isEmpty() }
        val laptop = harness.device("laptop")

        refusal.on.set(true)
        pace.held {
            laptop.joinAccountOf(phone)
            laptop.awaitModel(30.seconds) { it.me?.content?.feedback_devices?.keys == setOf("one") }
            assertEquals(1, refusal.refused.get(), "only the card is too large, and it waits")
            phone.editAccount(null) { it.copy(feedback_devices = it.feedback_devices + ("two" to "phone")) }
            laptop.awaitModel(30.seconds) { it.me?.content?.feedback_devices?.keys == setOf("one", "two") }
        }
        refusal.on.set(false)
        pace.advance(2.hours)

        laptop.awaitModel(30.seconds) { it.me?.content?.main_card?.name == "Ann" }
    }

    @Test
    fun aLinkedComputerGetsTheCardThoughItsEditWasRefusedWhileTheCardWaitedForSpace() = scenario {
        var accountLog: RoomId? = null
        val refusal = RefusedSends("account_log_quota") { accountLog }
        val phone = harness.device("phone", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        accountLog = RoomId(accountGroupId(phone.account()).toByteString())
        phone.awaitModel(30.seconds) { it.me?.content?.main_card?.name == "Ann" && it.pending.isEmpty() }
        val laptop = harness.device("laptop")

        refusal.on.set(true)
        pace.held {
            laptop.joinAccountOf(phone)
            phone.awaitModel(30.seconds) { refusal.refused.get() > 0 }
            assertFailsWith<ClientError.Limit> { phone.rename("Anna") }
            phone.awaitModel(30.seconds) { it.notSent(PendingKind.Account).size == 1 }
        }
        refusal.on.set(false)
        pace.advance(2.hours)

        laptop.awaitModel(30.seconds) { it.me?.content?.main_card?.name == "Ann" }
    }

    private fun aLinkedComputerGetsTheCardAfter(reason: String, status: GrpcStatus) = scenario {
        var accountLog: RoomId? = null
        val refusal = RefusedSends(reason, status) { accountLog }
        val phone = harness.device("phone", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        accountLog = RoomId(accountGroupId(phone.account()).toByteString())
        phone.editAccount(null) { it.copy(feedback_devices = mapOf("one" to "phone", "two" to "phone")) }
        phone.awaitModel(30.seconds) { it.pending.isEmpty() }
        val laptop = harness.device("laptop")

        refusal.on.set(true)
        pace.held {
            laptop.joinAccountOf(phone)
            phone.awaitModel(30.seconds) { refusal.refused.get() > 0 }
        }
        refusal.on.set(false)
        pace.advance(2.hours)

        laptop.awaitModel(30.seconds) { m ->
            m.me?.content?.let { it.main_card?.name == "Ann" && it.feedback_devices.size == 2 } == true
        }
    }

    @Test
    fun aRefusedAutomaticTearOfAPeeledStickerIsNotSentAgainAndAgain() = scenario {
        val refusal = RefusedSends()
        val ann = harness.device("Ann", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val room = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        val bobId = bob.account()
        ann.awaitModel(30.seconds) { m -> m.rooms.single { it.id == room }.members.size == 2 }
        val stuck = StickerId(ann.stick(room, bobId, note("peel me")).id)
        bob.awaitModel(30.seconds) { stuck in it.stickersOn(room, bobId) }

        ann.awaitCardResentFor(bob, room)
        refusal.on.set(true)
        bob.peel(room, stuck)
        ann.awaitModel(30.seconds) { refusal.refused.get() > 0 }
        val barrier = StickerId(bob.stick(room, ann.account(), note("after")).id)
        val annId = ann.account()
        ann.awaitModel(30.seconds) { barrier in it.stickersOn(room, annId) }
        assertEquals(1, refusal.refused.get())
    }

    @Test
    fun aStickerAFullServerRefusesWaitsWithoutBlockingOtherRoomsAndGoesOutByItselfOnceThereIsSpace() = scenario {
        var full: RoomId? = null
        val refusal = RefusedSends(SERVER_FULL) { full }
        val ann = harness.device("Ann", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val home = ann.createRoom("Home")
        val work = ann.createRoom("Work")
        bob.joinAndWait(ann.invite(home, maxUses = 1, ttl = 1.days))
        bob.joinAndWait(ann.invite(work, maxUses = 1, ttl = 1.days))
        val bobId = bob.account()
        ann.awaitModel(30.seconds) { m -> m.rooms.filter { it.id == home || it.id == work }.all { it.members.size == 2 } }
        listOf(home, work).forEach { ann.awaitCardResentFor(bob, it) }

        full = home
        refusal.on.set(true)
        val waiting = pace.held {
            val kept = StickerId(ann.stick(home, bobId, note("kept")).id)
            val other = StickerId(ann.stick(work, bobId, note("other room")).id)
            bob.awaitModel(30.seconds) { other in it.stickersOn(work, bobId) }
            val rowOfKept = { it: PendingWrite -> (it.target as? PendingTarget.Sticker)?.id == kept }
            ann.awaitModel { m -> m.pending.singleOrNull(rowOfKept)?.state == held }
            assertEquals(1, refusal.refused.get(), "a full server is not asked again before the wait is over")
            kept
        }

        refusal.on.set(false)
        pace.advance(2.hours)
        bob.awaitModel(30.seconds) { waiting in it.stickersOn(home, bobId) }
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }
    }

    @Test
    fun aStickerRemovalAndAnAccountEditOnAFullServerSayItIsFullAndRetrySendsThemAtOnce() = scenario {
        val refusal = RefusedSends(SERVER_FULL)
        val ann = harness.device("Ann", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val home = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(home, maxUses = 1, ttl = 1.days))
        val bobId = bob.account()
        ann.awaitModel(30.seconds) { m -> m.rooms.single { it.id == home }.members.size == 2 }
        val sticker = StickerId(ann.stick(home, bobId, note("torn")).id)
        bob.awaitModel(30.seconds) { sticker in it.stickersOn(home, bobId) }
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }

        refusal.on.set(true)
        pace.held {
            ann.tear(home, bobId, sticker)
            ann.rename("Anna")
            val kinds = setOf(PendingKind.StickerRemoval, PendingKind.Account)
            val rows = ann.awaitModel { m -> m.pending.filter { it.state == held }.map { it.kind }.toSet() == kinds }
                .pending.filter { it.kind in kinds }

            refusal.on.set(false)
            rows.forEach { ann.retryPending(it) }
            bob.awaitModel(30.seconds) { sticker !in it.stickersOn(home, bobId) }
            ann.awaitModel(30.seconds) { m -> m.me?.content?.main_card?.name == "Anna" && m.pending.none { it.kind in kinds } }
        }
    }

    @Test
    fun aPhotoAFullServerRefusesSaysTheServerIsFullAndGoesOutByItself() = scenario {
        val refusal = RefusedSends(SERVER_FULL)
        val ann = harness.device("Ann", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val home = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(home, maxUses = 1, ttl = 1.days))
        ann.awaitModel(30.seconds) { m -> m.rooms.single { it.id == home }.members.size == 2 && m.pending.isEmpty() }

        refusal.on.set(true)
        pace.held {
            ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
            val row = ann.awaitModel(30.seconds) { m -> m.media.uploads.isEmpty() && m.pending.any { it.state is PendingState.Held } }
                .pending.single()
            assertEquals(PendingKind.Photo, row.kind)
            assertEquals(PendingState.Held(ClientError.Limit(SERVER_FULL, null)), row.state)
        }

        refusal.on.set(false)
        pace.advance(2.hours)
        bob.awaitModel(30.seconds) { it.media.items[home].orEmpty().size == 1 }
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }
    }

    @Test
    fun aPhotoWhoseSectionCouldNotLeaveIsShownWaitingUntilItGoesOut() = scenario {
        val unreachable = RefusedSends("unreachable", GrpcStatus.UNAVAILABLE)
        val ann = harness.device("Ann", wrapRoomService = unreachable::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val home = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(home, maxUses = 1, ttl = 1.days))
        ann.awaitModel(30.seconds) { m -> m.rooms.single { it.id == home }.members.size == 2 && m.pending.isEmpty() }

        unreachable.on.set(true)
        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        ann.awaitModel(30.seconds) { m -> m.media.uploads.isEmpty() && m.photoRowStates() == listOf(PendingState.Waiting) }

        unreachable.on.set(false)
        pace.advance(2.minutes)
        bob.awaitModel(30.seconds) { it.media.items[home].orEmpty().size == 1 }
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }
    }

    @Test
    fun aPhotoPostedWhileThePublisherIsPausedIsShownWaiting() = scenario {
        val unreachable = RefusedSends("unreachable", GrpcStatus.UNAVAILABLE)
        val ann = harness.device("Ann", wrapRoomService = unreachable::wrap).also { it.createAccount("Ann") }
        val home = ann.createRoom("Home")
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }

        unreachable.on.set(true)
        pace.held {
            ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
            ann.awaitModel(30.seconds) { m -> m.media.uploads.isEmpty() && m.photoRowStates() == listOf(PendingState.Waiting) }
            ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
            ann.awaitModel(30.seconds) { m -> m.media.uploads.isEmpty() && m.photoRowStates() == List(2) { PendingState.Waiting } }
        }
    }

    @Test
    fun aPhotoAfterOneWhoseAnswerWasLostFlashesNoRow() = scenario {
        val lost = LostAnswers()
        val ann = harness.device("Ann", wrapRoomService = lost::wrap).also { it.createAccount("Ann") }
        val home = ann.createRoom("Home")
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }

        lost.on.set(true)
        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        ann.awaitModel(30.seconds) { m -> m.media.uploads.isEmpty() && m.media.items[home].orEmpty().size == 1 && m.pending.isEmpty() }
        ann.awaitPasses(pass = {}, probe = { ann.core.publisher.ownSections()[home]?.elements.orEmpty().count { it.photo != null } }, done = { it == 1 })
        lost.on.set(false)
        ann.core.publisher.firstTries.first { it.isEmpty() }
        pace.advance(2.minutes)
        ann.core.publisher.pausedKeys.first { it.isEmpty() }

        val seen = CopyOnWriteArrayList<PendingWrite>()
        val watch = launch(Dispatchers.Unconfined) { ann.model.collect { m -> seen += m.pending.filter { it.target is PendingTarget.Media } } }
        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        ann.awaitPasses(pass = {}, probe = { ann.core.publisher.ownSections()[home]?.elements.orEmpty().count { it.photo != null } }, done = { it == 2 })
        ann.awaitModel(30.seconds) { it.media.uploads.isEmpty() && it.pending.isEmpty() }
        watch.cancel()
        assertEquals(emptyList(), seen)
    }

    @Test
    fun aPhotoTheServerRefusesForGoodIsShownAsNotSent() = scenario {
        val tooLarge = ClientError.Limit("message_too_large", null)
        val refusal = RefusedSends(tooLarge.reason)
        val ann = harness.device("Ann", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        val home = ann.createRoom("Home")
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }

        refusal.on.set(true)
        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        ann.awaitModel(30.seconds) { m -> m.media.uploads.isEmpty() && m.photoRowStates() == listOf(PendingState.Failed(tooLarge)) }
    }

    @Test
    fun aPhotoSentToTwoRoomsOnAGoodConnectionFlashesNoRowBeforeItsEcho() = scenario {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val rooms = setOf(ann.createRoom("Home"), ann.createRoom("Work"))
        for (room in rooms) bob.joinAndWait(ann.invite(room, maxUses = 1, ttl = 1.days))
        ann.awaitModel(30.seconds) { m -> m.rooms.count { it.members.size == 2 } == 2 && m.pending.isEmpty() }

        val seen = CopyOnWriteArrayList<PendingWrite>()
        val watch = launch(Dispatchers.Unconfined) { ann.model.collect { m -> seen += m.pending.filter { it.target is PendingTarget.Media } } }
        ann.post(photo(), MediaKind.KIND_PHOTO, rooms, 1.hours, notify = true)
        bob.awaitModel(30.seconds) { m -> rooms.all { m.media.items[it].orEmpty().size == 1 } }
        ann.awaitModel(30.seconds) { it.media.uploads.isEmpty() && it.pending.isEmpty() }
        watch.cancel()
        assertEquals(emptyList(), seen)

        harness.setOffline(true)
        try {
            ann.kill()
            val reopened = harness.device("Ann", home = ann.home)
            val watchAgain = launch(Dispatchers.Unconfined) { reopened.model.collect { m -> seen += m.pending } }
            reopened.awaitModel(30.seconds) { m -> rooms.all { m.media.items[it].orEmpty().size == 1 } }
            watchAgain.cancel()
            assertEquals(emptyList(), seen)
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aPhotoAFullRoomRefusesStaysHeldAndGoesOutByItself() = scenario {
        val refusal = RefusedSends()
        val ann = harness.device("Ann", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val home = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(home, maxUses = 1, ttl = 1.days))
        ann.awaitModel(30.seconds) { m -> m.rooms.single { it.id == home }.members.size == 2 && m.pending.isEmpty() }

        refusal.on.set(true)
        pace.held {
            ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
            val row = ann.awaitModel(30.seconds) { m -> m.media.uploads.isEmpty() && m.pending.any { it.state is PendingState.Held } }
                .pending.single()
            assertEquals(PendingState.Held(quota), row.state)
        }

        refusal.on.set(false)
        pace.advance(2.hours)
        bob.awaitModel(30.seconds) { it.media.items[home].orEmpty().size == 1 }
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }
    }

    @Test
    fun aPhotoAFullServerRefusedStillSaysSoAfterARestartOffline() = scenario {
        val refusal = RefusedSends(SERVER_FULL)
        val ann = harness.device("Ann", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        val home = ann.createRoom("Home")
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }

        refusal.on.set(true)
        pace.held {
            ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
            ann.awaitModel(30.seconds) { m -> m.media.uploads.isEmpty() && m.pending.any { it.state is PendingState.Held } }
        }

        harness.setOffline(true)
        try {
            ann.kill()
            val reopened = harness.device("Ann", home = ann.home, wrapRoomService = refusal::wrap)
            val row = reopened.awaitModel(30.seconds) { m -> m.pending.any { it.kind == PendingKind.Photo } }
                .pending.single { it.kind == PendingKind.Photo }
            assertEquals(PendingState.Held(ClientError.Limit(SERVER_FULL, null)), row.state)
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aPhotoThatExpiredWhileTheAppWasClosedHasNoRowSentOrNot() = scenario {
        val unreachable = RefusedSends("unreachable", GrpcStatus.UNAVAILABLE)
        val ann = harness.device("Ann", wrapRoomService = unreachable::wrap).also { it.createAccount("Ann") }
        val home = ann.createRoom("Home")
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }
        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        ann.awaitPasses(pass = {}, probe = { ann.core.publisher.ownSections()[home]?.elements.orEmpty().count { it.photo != null } }, done = { it == 1 })

        unreachable.on.set(true)
        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        ann.awaitModel(30.seconds) { m -> m.media.uploads.isEmpty() && m.photoRowStates() == listOf(PendingState.Waiting) }

        harness.setOffline(true)
        try {
            ann.kill()
            val reopened = harness.device("Ann", home = ann.home, clock = WallJumpClock().apply { by = 2.hours })
            val model = reopened.awaitModel(30.seconds) { m -> m.rooms.any { it.id == home && it.members.isNotEmpty() } }
            assertEquals(emptyList(), model.photoRowStates())
        } finally {
            harness.setOffline(false)
        }
    }

    @Test
    fun aPostAfterADeletedHeldOneNeverSaysTheServerIsFull() = scenario {
        val refusal = RefusedSends(SERVER_FULL)
        val ann = harness.device("Ann", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val home = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(home, maxUses = 1, ttl = 1.days))
        ann.awaitModel(30.seconds) { m -> m.rooms.single { it.id == home }.members.size == 2 && m.pending.isEmpty() }

        refusal.on.set(true)
        val held = pace.held {
            ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
            ann.awaitModel(30.seconds) { m -> m.media.uploads.isEmpty() && m.pending.any { it.state is PendingState.Held } }
                .pending.single().target as PendingTarget.Media
        }
        ann.deleteMedia(held.id)
        refusal.on.set(false)
        pace.advance(2.hours)
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }

        val seen = CopyOnWriteArrayList<PendingState>()
        val watch = launch(Dispatchers.Unconfined) { ann.model.collect { m -> seen += m.pending.map { it.state } } }
        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        bob.awaitModel(30.seconds) { it.media.items[home].orEmpty().isNotEmpty() }
        ann.awaitModel(30.seconds) { it.media.uploads.isEmpty() && it.pending.isEmpty() }
        watch.cancel()
        assertEquals(emptyList(), seen.filterIsInstance<PendingState.Held>())
    }

    @Test
    fun aDeletedHeldPostIsNeverSentIntoItsRoom() = scenario {
        val refusal = RefusedSends(SERVER_FULL)
        val wall = WallJumpClock()
        val ann = harness.device("Ann", clock = wall, wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val home = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(home, maxUses = 1, ttl = 1.days))
        ann.awaitModel(30.seconds) { m -> m.rooms.single { it.id == home }.members.size == 2 && m.pending.isEmpty() }
        val handed = ConcurrentHashMap.newKeySet<ByteString>()
        val watch = launch(Dispatchers.Unconfined) { bob.photosHandedOver(handed) }

        refusal.on.set(true)
        val held = ann.postHeld(home, 1.hours)
        // The publisher waits out its gap between passes, so the writer's timer is due first.
        wall.by = -PUBLISHER_STALL
        ann.deleteMedia(held)
        refusal.on.set(false)
        pace.advance(2.hours)

        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        bob.awaitModel(30.seconds) { m -> m.media.items[home].orEmpty().any { it.ref.id != held } }
        watch.cancel()
        assertFalse(held.bytes in handed, "the deleted photo reached the room")
    }

    @Test
    fun aHeldPostMovedOutOfARoomIsNeverSentIntoIt() = scenario {
        val refusal = RefusedSends(SERVER_FULL)
        val ann = harness.device("Ann", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val home = ann.createRoom("Home")
        val den = ann.createRoom("Den")
        bob.joinAndWait(ann.invite(home, maxUses = 1, ttl = 1.days))
        ann.awaitModel(30.seconds) { m -> m.rooms.single { it.id == home }.members.size == 2 && m.pending.isEmpty() }
        val handed = ConcurrentHashMap.newKeySet<ByteString>()
        val watch = launch(Dispatchers.Unconfined) { bob.photosHandedOver(handed) }

        refusal.on.set(true)
        val held = ann.postHeld(home, 1.hours)
        ann.setMediaRooms(held, setOf(den))
        refusal.on.set(false)
        pace.advance(2.hours)
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }

        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        bob.awaitModel(30.seconds) { m -> m.media.items[home].orEmpty().any { it.ref.id != held } }
        watch.cancel()
        assertFalse(held.bytes in handed, "the photo reached the room it was taken out of")
    }

    @Test
    fun aPostOfAnotherOwnDeviceTakenBackOutOfARoomThatNeverHadSpaceForItIsNeverSentThere() = scenario {
        var full: RoomId? = null
        val refusal = RefusedSends(SERVER_FULL) { full }
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val laptop = harness.device("Laptop", wrapRoomService = refusal::wrap)
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val den = ann.createRoom("Den")
        val home = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(den, maxUses = 1, ttl = 1.days))
        bob.joinAndWait(ann.invite(home, maxUses = 1, ttl = 1.days))
        ann.awaitModel(30.seconds) { m -> m.rooms.filter { it.id == home || it.id == den }.all { it.members.size == 2 } && m.pending.isEmpty() }
        val handed = ConcurrentHashMap.newKeySet<ByteString>()
        val watch = launch(Dispatchers.Unconfined) { bob.photosHandedOver(handed, only = home) }

        laptop.joinAccountOf(ann)
        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(den), 1.hours, notify = false)
        val held = laptop.awaitModel(30.seconds) { m -> m.media.items[den].orEmpty().size == 1 && m.rooms.any { it.id == home } }
            .media.items.getValue(den).single().ref.id

        full = home
        refusal.on.set(true)
        pace.held {
            laptop.setMediaRooms(held, setOf(den, home))
            laptop.awaitModel(30.seconds) { m -> m.pending.any { it.state is PendingState.Held } }
        }
        laptop.setMediaRooms(held, setOf(den))
        refusal.on.set(false)
        pace.advance(2.hours)

        laptop.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        bob.awaitModel(30.seconds) { m -> m.media.items[home].orEmpty().any { it.ref.id != held } }
        watch.cancel()
        assertFalse(held.bytes in handed, "the room got the photo it was taken out of")
        assertTrue(bob.awaitModel { true }.media.items[den].orEmpty().any { it.ref.id == held }, "the other room keeps it")
    }

    @Test
    fun aPostTakenOutOfARoomBeforeItWasSentThereGivesThatRoomNothing() = scenario {
        var stalling: RoomId? = null
        val stall = StalledSends { stalling }
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val laptop = harness.device("Laptop", wrapRoomService = stall::wrap)
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val den = ann.createRoom("Den")
        val home = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(den, maxUses = 1, ttl = 1.days))
        bob.joinAndWait(ann.invite(home, maxUses = 1, ttl = 1.days))
        ann.awaitModel(30.seconds) { m -> m.rooms.filter { it.id == home || it.id == den }.all { it.members.size == 2 } && m.pending.isEmpty() }
        val handed = ConcurrentHashMap.newKeySet<ByteString>()
        val watch = launch(Dispatchers.Unconfined) { bob.photosHandedOver(handed, only = home) }

        laptop.joinAccountOf(ann)
        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(den), 1.hours, notify = false)
        val moved = laptop.awaitModel(30.seconds) { m -> m.media.items[den].orEmpty().size == 1 && m.rooms.any { it.id == home } }
            .media.items.getValue(den).single().ref.id

        stalling = den
        laptop.post(photo(), MediaKind.KIND_PHOTO, setOf(den), 1.hours, notify = false)
        withTimeout(AWAIT_CEILING) { stall.reached.await() }
        laptop.setMediaRooms(moved, setOf(den, home))
        laptop.setMediaRooms(moved, setOf(den))
        stall.release.complete(Unit)

        laptop.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        bob.awaitModel(30.seconds) { m -> m.media.items[home].orEmpty().any { it.ref.id != moved } }
        watch.cancel()
        assertFalse(moved.bytes in handed, "a room the photo was never in got it")
    }

    @Test
    fun aSecondPostIntoAFullServerSaysSoToo() = scenario {
        val refusal = RefusedSends(SERVER_FULL)
        val ann = harness.device("Ann", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        val home = ann.createRoom("Home")
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }

        refusal.on.set(true)
        ann.postHeld(home, 1.hours)
        pace.held {
            ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
            ann.awaitModel(30.seconds) { m -> m.pending.count { it.state is PendingState.Held } == 2 }
        }
    }

    @Test
    fun aPostThatExpiresWhileItWaitsIsNeverSentAndTheNextOneDoesNotSayTheServerIsFull() = scenario {
        val refusal = RefusedSends(SERVER_FULL)
        val ann = harness.device("Ann", wrapRoomService = refusal::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val home = ann.createRoom("Home")
        bob.joinAndWait(ann.invite(home, maxUses = 1, ttl = 1.days))
        ann.awaitModel(30.seconds) { m -> m.rooms.single { it.id == home }.members.size == 2 && m.pending.isEmpty() }
        val handed = ConcurrentHashMap.newKeySet<ByteString>()
        val watch = launch(Dispatchers.Unconfined) { bob.photosHandedOver(handed) }

        refusal.on.set(true)
        val held = ann.postHeld(home, SHORT_LIFE)
        ann.awaitModel(30.seconds) { it.pending.isEmpty() }
        refusal.on.set(false)

        val seen = CopyOnWriteArrayList<PendingState>()
        val states = launch(Dispatchers.Unconfined) { ann.model.collect { m -> seen += m.pending.map { it.state } } }
        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        bob.awaitModel(30.seconds) { m -> m.media.items[home].orEmpty().any { it.ref.id != held } }
        ann.awaitModel(30.seconds) { it.media.uploads.isEmpty() && it.pending.isEmpty() }
        states.cancel()
        pace.advance(2.hours)
        watch.cancel()
        assertFalse(held.bytes in handed, "the expired photo reached the room")
        assertEquals(emptyList(), seen.filterIsInstance<PendingState.Held>())
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true, pace = pace, publishGap = 100.milliseconds)
    }
}
