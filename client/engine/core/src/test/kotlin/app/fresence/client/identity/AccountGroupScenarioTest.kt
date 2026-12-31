package app.fresence.client.identity

import app.fresence.client.NextHarness
import app.fresence.client.RecordingLogger
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.awaitWelcomeCommits
import app.fresence.client.awaitWhere
import app.fresence.client.delivery.ContentStore
import app.fresence.client.delivery.Network
import app.fresence.client.delivery.writtenBeforeTheAdd
import app.fresence.client.joinAndWait
import app.fresence.client.rooms.ROOM_POLICY_KIND
import app.fresence.client.scenario
import app.fresence.mls.CommitIntent
import app.fresence.mls.GroupExtension
import app.fresence.model.AccountId
import app.fresence.model.ClientError
import app.fresence.model.DeviceId
import app.fresence.model.PendingKind
import app.fresence.model.SessionState
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.content.v1.Card
import fresence.content.v1.ClockTile
import fresence.content.v1.Color
import fresence.content.v1.Content
import fresence.content.v1.ElementRef
import fresence.content.v1.Incognito
import fresence.content.v1.Layout
import fresence.content.v1.PhotosTile
import fresence.content.v1.Place
import fresence.content.v1.TextTile
import fresence.content.v1.Widget
import fresence.identity.v1.AccountServiceClient
import fresence.identity.v1.GetChainRequest
import fresence.identity.v1.GetChainResponse
import fresence.rooms.v1.DeviceRef
import fresence.rooms.v1.GetLogRequest
import fresence.rooms.v1.GetLogResponse
import fresence.rooms.v1.GetWelcomesRequest
import fresence.rooms.v1.GetWelcomesResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendCommitRequest
import fresence.rooms.v1.SendCommitResponse
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import org.junit.Rule
import org.junit.rules.TestWatcher
import org.junit.runner.Description
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.deviceId(): DeviceId = checkNotNull(awaitModel { it.me != null }.me).device

private suspend fun TestDevice.groupKeys(): Set<DeviceId> = identity.crypto.members(accountGroupId(account())).map { DeviceId(it.key.toByteString()) }.toSet()

private suspend fun TestDevice.awaitKeys(count: Int): Set<DeviceId> = awaitPasses(pass = { pass() }, probe = { groupKeys() }, done = { it.size == count })

private suspend fun TestDevice.pass() {
    identity.connect()
    core.rooms.refresh()
}

private suspend fun TestDevice.awaitName(name: String) = awaitModel("the name $name") { it.me?.content?.main_card?.name == name }

private suspend fun TestDevice.editCard(change: (Card) -> Card) = editAccount(null) { it.copy(main_card = change(it.main_card ?: Card())) }

private suspend fun TestDevice.addAvatar(image: ByteString) = editAccount(null) { it.copy(avatars = it.avatars + (image to image)) }

private fun note(text: String) = Widget(id = "note", place = Place(cols = 2, rows = 1), text = TextTile(text = text))

private fun clock(color: Color) =
    Widget(id = "clock", place = Place(col = 2, cols = 2, rows = 1), color = color, clock = ClockTile(ref = ElementRef(element = "time_zone")))

private val addedTile = Widget(id = "added", place = Place(row = 1, cols = 2, rows = 1), photos = PhotosTile())

private fun TestDevice.shownCard() = model.value.me?.content?.main_card?.let { it.name to it.layout?.detail }

private suspend fun TestDevice.awaitQueueSent() {
    core.stores.outbox.state.awaitWhere(60.seconds, "the queued rows are sent", { "${it.writes.size} rows" }) { it.writes.isEmpty() }
}

// The repeats for an added device are queued one at a time, so an empty queue alone can fall between two of them.
private suspend fun TestDevice.awaitRepeatsSent() {
    val me = checkNotNull(awaitModel { it.me != null }.me)
    val group = accountGroupId(me.account).toByteString()
    val store = ContentStore(core.stores.mls, RecordingLogger())
    val sent = awaitPasses(
        timeout = 60.seconds,
        pass = {},
        probe = {
            val added = core.rooms.state.value.accountGroupAddSeq
            added > 0 && writtenBeforeTheAdd(store.all(group), me.account, me.device, added).isEmpty() && core.stores.outbox.state.value.writes.isEmpty()
        },
        done = { it },
    )
    assertTrue(sent, "the repeats for the added device are sent")
}

// The first send after arming waits, with its request already built, until another device has been let through.
private class GatedPost(private val loseAnswer: Boolean) {
    val armed = AtomicBoolean(false)
    val reached = CompletableDeferred<Unit>()
    val release = CompletableDeferred<Unit>()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = real.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    if (!armed.getAndSet(false)) return call.execute(request)
                    reached.complete(Unit)
                    release.await()
                    if (!loseAnswer) return call.execute(request)
                    try {
                        call.execute(request)
                    } catch (_: GrpcException) {
                    }
                    throw IOException("the answer is lost")
                }
            }
        }
    }
}

// A refused send is not the one to hold: the client reads the log before it sends again.
private fun RoomServiceClient.holdingAnAnswerAndTheLog(armed: AtomicBoolean, release: CompletableDeferred<Unit>): RoomServiceClient {
    val logHeld = MutableStateFlow(false)
    return object : RoomServiceClient by this {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = this@holdingAnAnswerAndTheLog.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    if (!armed.getAndSet(false)) return call.execute(request)
                    logHeld.value = true
                    try {
                        return call.execute(request).also { release.await() }
                    } catch (e: GrpcException) {
                        armed.set(true)
                        throw e
                    } finally {
                        logHeld.value = false
                    }
                }
            }
        }

        override fun GetLog(): GrpcCall<GetLogRequest, GetLogResponse> {
            val call = this@holdingAnAnswerAndTheLog.GetLog()
            return object : GrpcCall<GetLogRequest, GetLogResponse> by call {
                override suspend fun execute(request: GetLogRequest): GetLogResponse {
                    logHeld.first { held -> !held }
                    return call.execute(request)
                }
            }
        }
    }
}

private fun RoomServiceClient.beforeWelcomes(run: suspend () -> Unit): RoomServiceClient = object : RoomServiceClient by this {
    override fun GetWelcomes(): GrpcCall<GetWelcomesRequest, GetWelcomesResponse> {
        val real = this@beforeWelcomes.GetWelcomes()
        return object : GrpcCall<GetWelcomesRequest, GetWelcomesResponse> by real {
            override suspend fun execute(request: GetWelcomesRequest): GetWelcomesResponse {
                run()
                return real.execute(request)
            }
        }
    }
}

private fun AccountServiceClient.mutedChains(muted: AtomicBoolean): AccountServiceClient = object : AccountServiceClient by this {
    override fun GetChain(): GrpcCall<GetChainRequest, GetChainResponse> {
        val real = this@mutedChains.GetChain()
        return object : GrpcCall<GetChainRequest, GetChainResponse> by real {
            override suspend fun execute(request: GetChainRequest): GetChainResponse = if (muted.get()) throw IOException("muted") else real.execute(request)
        }
    }
}

private val squareAvatar =
    byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, 1, 0, 1, 0, 3, 1, 0x22, 0, 2, 0x11, 1).toByteString()

private fun RoomServiceClient.sendingOnly(allowed: AtomicInteger): RoomServiceClient = object : RoomServiceClient by this {
    override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
        val call = this@sendingOnly.SendMessage()
        return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
            override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                if (allowed.getAndDecrement() <= 0) awaitCancellation()
                return try {
                    call.execute(request)
                } catch (e: Exception) {
                    allowed.incrementAndGet()
                    throw e
                }
            }
        }
    }
}

// The first message sent once hold is set reaches the server only after the next commit with a Welcome was accepted.
private class AddOvertakesAMessage {
    val hold = AtomicBoolean()
    val sealed = CompletableDeferred<Long>()
    val added = CompletableDeferred<SendCommitResponse>()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = real.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    if (hold.get() && sealed.complete(request.epoch)) added.await()
                    return call.execute(request)
                }
            }
        }

        override fun SendCommit(): GrpcCall<SendCommitRequest, SendCommitResponse> {
            val call = real.SendCommit()
            return object : GrpcCall<SendCommitRequest, SendCommitResponse> by call {
                override suspend fun execute(request: SendCommitRequest): SendCommitResponse = call.execute(request).also {
                    if (sealed.isCompleted && request.welcomes.isNotEmpty()) added.complete(it)
                }
            }
        }
    }
}

class AccountGroupScenarioTest {
    @get:Rule
    val deviceLogs = object : TestWatcher() {
        override fun failed(e: Throwable, description: Description) = System.err.println("${description.methodName}\n${harness.problems()}")
    }

    @Test
    fun aCardSealedBeforeALinkedDeviceIsAddedAndSentAfterReachesIt() = scenario {
        val race = AddOvertakesAMessage()
        val phone = harness.device("phone", wrapRoomService = race::wrap).also { it.createAccount("Ann") }
        phone.awaitQueueSent()
        val laptop = harness.device("laptop")
        race.hold.set(true)
        val renamed = async { phone.rename("Anna") }
        val sealedAt = withTimeout(30.seconds) { race.sealed.await() }

        val joined = async { laptop.joinAccountOf(phone) }
        val add = withTimeout(30.seconds) { race.added.await() }
        assertEquals(sealedAt + 1, add.epoch)
        joined.await()
        renamed.await()

        laptop.awaitName("Anna")
        val skipped = laptop.log.fields("warn:rooms_entry_skipped") + laptop.log.fields("error:rooms_entry_skipped")
        assertEquals(emptyList(), skipped.filter { (it["seq"] as Long) > add.seq })
    }

    @Test
    fun aCardEditUndoneBeforeItsAnswerCameStaysUndoneOverTheEditOfAnotherDevice() = scenario { anUndoStaysOverTheOtherDevicesEdit(killed = false) }

    @Test
    fun aCardEditUndoneBeforeItsAnswerCameStaysUndoneWhenTheAppIsKilledThen() = scenario { anUndoStaysOverTheOtherDevicesEdit(killed = true) }

    private suspend fun CoroutineScope.anUndoStaysOverTheOtherDevicesEdit(killed: Boolean) {
        val armed = AtomicBoolean()
        val release = CompletableDeferred<Unit>()
        val phone = harness.device("phone", wrapRoomService = { it.holdingAnAnswerAndTheLog(armed, release) }).also { it.createAccount("Ann") }
        phone.editCard { it.copy(layout = Layout(detail = listOf(note("draft"), clock(Color.COLOR_PRIMARY)))) }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        laptop.awaitModel("the first card", 30.seconds) { it.me?.content?.main_card?.layout?.detail?.size == 2 }
        phone.awaitRepeatsSent()
        armed.set(true)
        val edit = async { phone.core.rename("Anna") }
        laptop.awaitName("Anna")
        laptop.editCard { it.copy(layout = Layout(detail = listOf(note("draft"), clock(Color.COLOR_SECONDARY)))) }
        laptop.awaitQueueSent()

        val undo = async { phone.core.rename("Ann") }
        phone.awaitName("Ann")
        val back = if (killed) {
            listOf(edit, undo).forEach { it.cancelAndJoin() }
            phone.kill()
            harness.device("phone", home = phone.home)
        } else {
            release.complete(Unit)
            listOf(edit, undo).awaitAll()
            phone
        }
        back.awaitQueueSent()

        val merged = "Ann" to listOf(note("draft"), clock(Color.COLOR_SECONDARY))
        laptop.awaitModel("the undone name beside the new tile on the laptop", 60.seconds) { laptop.shownCard() == merged }
        back.awaitModel("the undone name beside the new tile on the phone", 60.seconds) { back.shownCard() == merged }
    }

    @Test
    fun aCardEditUndoneAfterTheServerTookItStaysUndone() = scenario {
        val armed = AtomicBoolean()
        val release = CompletableDeferred<Unit>()
        val phone = harness.device("phone", wrapRoomService = { it.holdingAnAnswerAndTheLog(armed, release) }).also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        laptop.awaitName("Ann")
        phone.awaitRepeatsSent()
        armed.set(true)
        val edit = async { phone.core.rename("Anna") }
        laptop.awaitName("Anna")
        phone.awaitName("Anna")

        val undo = async { phone.core.rename("Ann") }
        phone.awaitName("Ann")
        release.complete(Unit)
        edit.await()
        undo.await()
        phone.awaitQueueSent()

        laptop.awaitName("Ann")
        phone.awaitName("Ann")
    }

    @Test
    fun aRevokedDeviceIsRemovedFromTheAccountGroupOnTheNextConnect() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        assertEquals(2, phone.awaitKeys(2).size)

        phone.revokeDevice(laptop.deviceId())
        phone.identity.connect()

        assertEquals(setOf(phone.deviceId()), phone.groupKeys())
    }

    @Test
    fun theCommitThatRemovesARevokedDeviceListsItForTheServerToDropItsRoute() = scenario {
        val accepted = CopyOnWriteArrayList<SendCommitRequest>()
        val phone = harness.device("phone", wrapRoomService = { real ->
            object : RoomServiceClient by real {
                override fun SendCommit(): GrpcCall<SendCommitRequest, SendCommitResponse> {
                    val call = real.SendCommit()
                    return object : GrpcCall<SendCommitRequest, SendCommitResponse> by call {
                        override suspend fun execute(request: SendCommitRequest): SendCommitResponse = call.execute(request).also { accepted.add(request) }
                    }
                }
            }
        }).also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        assertEquals(2, phone.awaitKeys(2).size)
        val before = accepted.size
        val gone = DeviceRef(phone.account().bytes, laptop.deviceId().bytes)

        phone.revokeDevice(laptop.deviceId())
        phone.identity.connect()

        assertEquals(setOf(phone.deviceId()), phone.groupKeys())
        assertEquals(listOf(listOf(gone)), accepted.drop(before).map { it.meta?.removed }.filter { !it.isNullOrEmpty() })
    }

    @Test
    fun aDeviceAddedLaterWritesTheAccountDataAndTheFirstDeviceSeesIt() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        laptop.awaitName("Ann")

        laptop.rename("Anna")

        phone.awaitName("Anna")
    }

    @Test
    fun aLinkedDeviceShowsTheAccountAndWritesIntoARoomItJoinsWithTheFirstDeviceOff() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val annAccount = ann.account()
        val home = bob.createRoom("Home")
        ann.joinAndWait(bob.invite(home, 1, 1.days))
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(ann)
        laptop.awaitName("Ann")
        laptop.awaitModel("the room of the account") { m -> m.rooms.any { it.id == home && !it.joining } }
        ann.stop()
        val work = bob.createRoom("Work")

        laptop.joinAndWait(bob.invite(work, 1, 1.days))

        bob.awaitModel("the card the laptop wrote into the room") { m -> m.cards[work]?.get(annAccount)?.card?.name == "Ann" }
    }

    @Test
    fun theFirstDeviceShowsAFriendsCardInARoomTheLinkedDeviceJoins() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val bobAccount = bob.account()
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(ann)
        laptop.awaitName("Ann")
        val work = bob.createRoom("Work")

        laptop.joinAndWait(bob.invite(work, 1, 1.days))
        laptop.awaitModel("Bob's card on the laptop") { m -> m.cards[work]?.get(bobAccount)?.card?.name == "Bob" }

        ann.awaitModel("Bob's card on the phone", 30.seconds) { m -> m.cards[work]?.get(bobAccount)?.card?.name == "Bob" }
    }

    @Test
    fun aNewlyLinkedDeviceShowsAFriendsCardInARoomOfTheAccount() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val bobAccount = bob.account()
        val home = bob.createRoom("Home")
        ann.joinAndWait(bob.invite(home, 1, 1.days))
        ann.awaitModel("Bob's card on the phone") { m -> m.cards[home]?.get(bobAccount)?.card?.name == "Bob" }
        val laptop = harness.device("laptop")

        laptop.joinAccountOf(ann)

        laptop.awaitModel("Bob's card on the laptop", 30.seconds) { m -> m.cards[home]?.get(bobAccount)?.card?.name == "Bob" }
    }

    @Test
    fun twoDevicesEditingTheNameAtOnceEndWithTheSameLaterWrite() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        laptop.awaitName("Ann")

        listOf(async { phone.rename("Ann P") }, async { laptop.rename("Ann L") }).awaitAll()

        val (phoneName, laptopName) = phone.awaitPasses(
            pass = {
                phone.core.rooms.refresh()
                laptop.core.rooms.refresh()
            },
            probe = { phone.model.value.me?.content?.main_card?.name.orEmpty() to laptop.model.value.me?.content?.main_card?.name.orEmpty() },
            done = { (p, l) -> p == l && p in setOf("Ann P", "Ann L") },
        )
        assertEquals(phoneName, laptopName)
        assertTrue(phoneName in setOf("Ann P", "Ann L"), "the name is one of the two writes: $phoneName")
    }

    @Test
    fun aQueuedOfflineCardEditKeepsWhatAnotherDeviceChanged() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        phone.editCard { it.copy(layout = Layout(detail = listOf(note("draft"), clock(Color.COLOR_PRIMARY)))) }
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        desktop.awaitModel("the card on the desktop", 30.seconds) { it.me?.content?.main_card?.layout?.detail?.size == 2 }

        harness.setOffline(true)
        phone.editCard { it.copy(layout = Layout(detail = listOf(note("mine"), clock(Color.COLOR_PRIMARY)))) }
        phone.kill()
        harness.setOffline(false)
        desktop.core.setNetwork(Network(available = true, metered = false))
        desktop.editCard { it.copy(name = "Anna", layout = Layout(detail = listOf(note("draft"), clock(Color.COLOR_TERTIARY), addedTile))) }
        desktop.awaitModel("the newer card is sent", 60.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } }
        val back = harness.device("phone", home = phone.home)

        back.awaitModel("the queued edit is sent", 60.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } }
        desktop.awaitModel("the offline edit on the desktop", 60.seconds) { it.me?.content?.main_card?.layout?.detail?.firstOrNull()?.text?.text == "mine" }

        val merged = "Anna" to listOf(note("mine"), clock(Color.COLOR_TERTIARY), addedTile)
        assertEquals(merged, desktop.shownCard())
        assertEquals(merged, back.shownCard())
    }

    @Test
    fun aSecondOfflineCardEditKeepsTheNameTheFirstOneReturned() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        phone.editCard { it.copy(layout = Layout(detail = listOf(note("draft"), clock(Color.COLOR_PRIMARY)))) }
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        desktop.awaitModel("the card on the desktop", 30.seconds) { it.me?.content?.main_card?.layout?.detail?.size == 2 }
        desktop.rename("Anna")
        phone.awaitName("Anna")

        harness.setOffline(true)
        phone.rename("Ann")
        phone.editCard { it.copy(layout = Layout(detail = listOf(note("mine"), clock(Color.COLOR_PRIMARY)))) }
        phone.kill()
        harness.setOffline(false)
        desktop.core.setNetwork(Network(available = true, metered = false))
        desktop.editCard { it.copy(layout = Layout(detail = listOf(note("draft"), clock(Color.COLOR_TERTIARY)))) }
        desktop.awaitModel("the newer card is sent", 60.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } }
        val back = harness.device("phone", home = phone.home)

        back.awaitModel("the queued edit is sent", 60.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } }
        desktop.awaitModel("the offline edit on the desktop", 60.seconds) { it.me?.content?.main_card?.layout?.detail?.firstOrNull()?.text?.text == "mine" }

        val merged = "Ann" to listOf(note("mine"), clock(Color.COLOR_TERTIARY))
        assertEquals(merged, desktop.shownCard())
        assertEquals(merged, back.shownCard())
    }

    @Test
    fun aCardEditPostedWhileAnotherDeviceEditsTheCardKeepsBothEdits() = scenario { bothCardEditsAreKept(loseAnswer = false) }

    @Test
    fun aCardEditWhoseAnswerIsLostAfterAnotherDeviceEditedTheCardKeepsBothEdits() = scenario { bothCardEditsAreKept(loseAnswer = true) }

    private suspend fun CoroutineScope.bothCardEditsAreKept(loseAnswer: Boolean) {
        val gated = GatedPost(loseAnswer)
        val phone = harness.device("phone", wrapRoomService = gated::wrap).also { it.createAccount("Ann") }
        phone.editCard { it.copy(layout = Layout(detail = listOf(note("draft"), clock(Color.COLOR_PRIMARY)))) }
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        desktop.awaitModel("the first card", 30.seconds) { it.me?.content?.main_card?.layout?.detail?.size == 2 }
        phone.awaitRepeatsSent()

        gated.armed.set(true)
        val renaming = async { phone.editCard { it.copy(name = "Anna") } }
        gated.reached.await()
        assertTrue(phone.core.stores.outbox.state.value.writes.any { it.base_card != null }, "the gated post is the card edit")
        desktop.editCard { it.copy(layout = Layout(detail = listOf(note("draft"), clock(Color.COLOR_SECONDARY)))) }
        desktop.awaitQueueSent()
        gated.release.complete(Unit)
        renaming.await()
        phone.awaitQueueSent()

        val merged = "Anna" to listOf(note("draft"), clock(Color.COLOR_SECONDARY))
        desktop.awaitModel("both edits on the desktop", 60.seconds) { desktop.shownCard() == merged }
        phone.awaitModel("both edits on the phone", 60.seconds) { phone.shownCard() == merged }
    }

    @Test
    fun aFriendGetsTheMergedCardNotTheOfflineOneAfterTheEditingDeviceWasKilled() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        phone.editCard { it.copy(layout = Layout(detail = listOf(note("draft"), clock(Color.COLOR_PRIMARY)))) }
        val room = phone.createRoom("Friends")
        val friend = harness.device("friend").also { it.createAccount("Bob") }
        friend.joinAndWait(phone.invite(room, 1, 1.days))
        val desktop = harness.device("desktop")
        desktop.joinAccountOf(phone)
        desktop.awaitModel("the room on the desktop", 30.seconds) { m -> m.rooms.any { it.id == room && !it.joining } }
        val account = phone.account()
        friend.awaitModel("the first card at the friend", 30.seconds) { it.cards[room]?.get(account)?.card?.layout?.detail?.size == 2 }

        harness.setOffline(true)
        phone.editCard { it.copy(layout = Layout(detail = listOf(note("draft"), clock(Color.COLOR_SECONDARY)))) }
        phone.core.stores.outbox.state.awaitWhere(30.seconds, "the room card queued", { "${it.writes.size} rows" }) { box ->
            box.writes.any { row -> Content.ADAPTER.decode(row.content).card?.layout?.detail.orEmpty().any { it.color == Color.COLOR_SECONDARY } }
        }
        phone.kill()
        harness.setOffline(false)
        listOf(desktop, friend).forEach { it.core.setNetwork(Network(available = true, metered = false)) }
        desktop.editCard { it.copy(name = "Anna", layout = Layout(detail = listOf(note("draft"), clock(Color.COLOR_TERTIARY), addedTile))) }
        friend.awaitModel("the desktop's card at the friend", 60.seconds) { it.cards[room]?.get(account)?.card?.name == "Anna" }
        desktop.core.stores.outbox.state.awaitWhere(60.seconds, "the desktop's account edit is sent", { "${it.writes.size} rows" }) { box ->
            box.writes.none { Content.ADAPTER.decode(it.content).account != null }
        }
        val back = harness.device("phone", home = phone.home)

        back.awaitModel("the queued edit is sent", 60.seconds) { m -> m.pending.none { it.kind == PendingKind.Account } }
        back.core.stores.outbox.state.awaitWhere(60.seconds, "the queued rows are sent", { "${it.writes.size} rows" }) { it.writes.isEmpty() }

        val merged = "Anna" to listOf(note("draft"), clock(Color.COLOR_SECONDARY), addedTile)
        desktop.awaitModel("the offline edit on the desktop", 60.seconds) { desktop.shownCard() == merged }
        assertEquals(merged, back.shownCard())
        fun Pair<String, List<Widget>?>.looks() = first to second?.map { it.id to it.color }
        val atFriend = friend.awaitPasses(
            pass = { friend.core.rooms.refresh() },
            probe = { friend.model.value.cards[room]?.get(account)?.card?.let { (it.name to it.layout?.detail).looks() } },
            done = { it == merged.looks() },
        )
        assertEquals(merged.looks(), atFriend)

        back.kill()
        val again = harness.device("phone", home = phone.home)
        again.core.rooms.refresh()
        val afterRestart = friend.awaitPasses(
            pass = { friend.core.rooms.refresh() },
            probe = { friend.model.value.cards[room]?.get(account)?.card?.let { (it.name to it.layout?.detail).looks() } },
            done = { it == merged.looks() },
        )
        assertEquals(merged.looks(), afterRestart)
    }

    @Test
    fun anEditorDraftOlderThanTheViewDoesNotUndoALaterRename() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val opened = checkNotNull(phone.awaitModel { it.me?.content?.main_card?.name == "Ann" }.me).content
        val draft = checkNotNull(opened.main_card).copy(layout = Layout(detail = listOf(note("mine"))))
        phone.rename("Anna")
        phone.awaitName("Anna")

        phone.editAccount(opened) { it.copy(main_card = draft) }

        phone.awaitModel("the drafted tile") { it.me?.content?.main_card?.layout?.detail?.size == 1 }
        assertEquals("Anna" to listOf(note("mine")), phone.shownCard())
    }

    @Test
    fun aDeviceOfflineDuringARevocationDropsTheRevokedLeafWhenItReturns() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        val tablet = harness.device("tablet")
        tablet.joinAccountOf(phone)
        assertEquals(3, phone.awaitKeys(3).size)
        assertEquals(3, laptop.awaitKeys(3).size)
        laptop.stop()

        phone.revokeDevice(tablet.deviceId())
        phone.identity.connect()
        assertEquals(setOf(phone.deviceId(), laptop.deviceId()), phone.groupKeys())

        val back = harness.device("laptop again", home = laptop.home)
        assertEquals(setOf(phone.deviceId(), laptop.deviceId()), back.awaitKeys(2))
    }

    @Test
    fun anAccountEditWhoseFirstWriteIsRefusedStillQueuesTheOtherObjects() = scenario {
        val refuse = AtomicBoolean(false)
        val phone = harness.device("phone", wrapRoomService = { real ->
            object : RoomServiceClient by real {
                override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
                    val call = real.SendMessage()
                    return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                        override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                            if (refuse.compareAndSet(true, false)) throw GrpcException(GrpcStatus.INVALID_ARGUMENT, "refused")
                            return call.execute(request)
                        }
                    }
                }
            }
        }).also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        laptop.awaitName("Ann")
        val image = "face".encodeUtf8()

        assertEquals(2, phone.awaitKeys(2).size)
        laptop.awaitModel("all the phone sends a new device") { it.me?.content == phone.model.value.me?.content }
        refuse.set(true)
        assertFailsWith<Exception> {
            phone.editAccount(null) { it.copy(main_card = (it.main_card ?: Card()).copy(name = "Anna"), avatars = it.avatars + (image to image)) }
        }

        val seen = laptop.awaitModel("the avatar the refused edit carried with it") { it.me?.content?.avatars?.containsKey(image) == true }
        assertEquals("Ann", seen.me?.content?.main_card?.name)
    }

    @Test
    fun anAccountGroupBrokenOnOneDeviceIsRemovedAndReAddedByTheSibling() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        assertEquals(2, phone.awaitKeys(2).size)
        laptop.awaitName("Ann")
        val group = accountGroupId(phone.account())
        laptop.pass()
        laptop.stop()

        repeat(3) { phone.rename("Ann $it") }
        phone.addAvatar("face".encodeUtf8())
        phone.awaitQueueSent()
        phone.pass()
        harness.expireLog(group, keepLast = 1)
        val back = harness.device("laptop again", home = laptop.home)
        back.pass()
        assertNotNull(back.identity.crypto.broken(group), "the last rename expired before the laptop read it")

        phone.reconnectDevice(back.deviceId())

        assertEquals(setOf(phone.deviceId(), back.deviceId()), phone.groupKeys())
        back.awaitName("Ann 2")
        assertNull(back.identity.crypto.broken(group))
        assertEquals(setOf(phone.deviceId(), back.deviceId()), back.groupKeys())
        phone.rename("Ann Last")
        back.awaitName("Ann Last")
    }

    @Test
    fun aDeviceReconnectedWhileItAsksForWelcomesKeepsTheAccountGroup() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val beforeWelcomes = AtomicReference<suspend () -> Unit> {}
        val laptop = harness.device("laptop", wrapRoomService = { it.beforeWelcomes { beforeWelcomes.getAndSet {}() } })
        laptop.joinAccountOf(phone)
        assertEquals(2, phone.awaitKeys(2).size)
        laptop.awaitName("Ann")

        val target = laptop.deviceId()
        beforeWelcomes.set { async { phone.reconnectDevice(target) }.await() }
        laptop.core.rooms.refresh()

        phone.rename("Anna")
        laptop.awaitName("Anna")
        laptop.rename("Annie")
        phone.awaitName("Annie")
    }

    @Test
    fun oneNoticeOfARemovalAndAReAddBringsTheAccountGroupBack() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        assertEquals(2, phone.awaitKeys(2).size)
        laptop.awaitName("Ann")
        val group = accountGroupId(phone.account())
        laptop.stop()
        phone.reconnectDevice(laptop.deviceId())
        val offline = harness.device("laptop again", home = laptop.home, start = false)
        offline.identity.start()

        offline.core.rooms.onGroupLog(group, 0L)

        assertEquals(setOf(phone.deviceId(), laptop.deviceId()), offline.groupKeys())
    }

    @Test
    fun aDeviceReconnectedWhileItCannotReadTheEntriesBeforeItsRemovalReturnsOnceItCan() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        assertEquals(2, phone.awaitKeys(2).size)
        laptop.awaitName("Ann")
        laptop.stop()
        val tablet = harness.device("tablet")
        tablet.joinAccountOf(phone)
        assertEquals(3, phone.awaitKeys(3).size)
        phone.reconnectDevice(laptop.deviceId())
        val muted = AtomicBoolean(true)
        val back = harness.device("laptop again", home = laptop.home, start = false, wrapAccountService = { it.mutedChains(muted) })
        back.identity.start()

        back.core.rooms.refresh()
        assertEquals(setOf(phone.deviceId(), laptop.deviceId()), back.groupKeys())
        muted.set(false)
        back.core.rooms.refresh()

        assertEquals(setOf(phone.deviceId(), laptop.deviceId(), tablet.deviceId()), back.groupKeys())
    }

    @Test
    fun aHealthyDeviceReconnectedByTwoSiblingsAtOnceKeepsGettingAndMakingAccountChanges() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        val tablet = harness.device("tablet")
        tablet.joinAccountOf(phone)
        assertEquals(3, laptop.awaitKeys(3).size)
        assertEquals(3, tablet.awaitKeys(3).size)
        val target = tablet.deviceId()

        coroutineScope { listOf(phone, laptop).map { async { it.reconnectDevice(target) } }.awaitAll() }

        phone.rename("Anna")
        tablet.awaitName("Anna")
        tablet.rename("Annie")
        phone.awaitName("Annie")
        laptop.awaitName("Annie")
        assertEquals(setOf(phone.deviceId(), laptop.deviceId(), target), tablet.awaitKeys(3))
    }

    @Test
    fun anAccountGroupEveryDeviceRefusesShowsAccountSyncBrokenOffersANewAccountAndCreatesNoReplacement() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)
        assertEquals(2, phone.awaitKeys(2).size)
        laptop.awaitName("Ann")
        val group = accountGroupId(phone.account())
        assertEquals(AccountSync.Working, (phone.identity.state.value as IdentityState.Ready).sync)

        phone.awaitWelcomeCommits(laptop, group, before = 0uL)

        val held = phone.identity.crypto.extensions(group)
        val forged = held + GroupExtension(ROOM_POLICY_KIND, byteArrayOf(1))
        phone.core.rooms.committing(group) {
            val rows = phone.core.rooms.transport.stage(group, emptyList(), emptyList())
            phone.identity.crypto.commit(group, CommitIntent(emptyList(), emptyList(), forged, false), rows = rows)
            assertTrue(phone.core.rooms.transport.send(group))
        }

        for (device in listOf(phone, laptop)) {
            repeat(3) {
                device.core.rooms.refresh()
                device.identity.connect()
            }
            assertNotNull(device.identity.crypto.broken(group))
            val sync = (device.identity.state.value as IdentityState.Ready).sync
            assertEquals(AccountSync.Broken("proposal_not_allowed", pairNewAccount = true), sync)
            assertNull(device.identity.crypto.cursor(group))
        }
    }

    @Test
    fun aNewDeviceShowsTheCardAfterAFewWritesThoughManyDeletedRecordsWereWrittenBeforeIt() = scenario {
        aFewWritesShowTheCard { emptyMap() }
    }

    @Test
    fun aNewDeviceShowsTheCardAfterAFewWritesThoughManyKeptRecordsWereWrittenBeforeIt() = scenario {
        aFewWritesShowTheCard { it }
    }

    @Test
    fun aDeviceAddedDuringIncognitoHearsOfItWithinAFewWrites() = scenario {
        aFewWritesShowTheCard(Incognito(note = "away")) { it }
    }

    private suspend fun aFewWritesShowTheCard(incognito: Incognito? = null, kept: (Map<String, String>) -> Map<String, String>) {
        val allowed = AtomicInteger(Int.MAX_VALUE)
        val phone = harness.device("phone", wrapRoomService = { it.sendingOnly(allowed) }).also { it.createAccount("Ann") }
        val account = phone.account()
        val home = phone.createRoom("Home")
        val records = (1..20).associate { "code$it" to "phone" }
        phone.editAccount(null) { it.copy(feedback_devices = records) }
        phone.editAccount(null) { it.copy(feedback_devices = kept(records)) }
        phone.rename("Anna")
        if (incognito != null) phone.editAccount(null) { it.copy(incognito = incognito) }
        phone.awaitModel("the writes of the account are sent") { it.pending.isEmpty() }
        val laptop = harness.device("laptop")

        allowed.set(10)
        laptop.joinAccountOf(phone)

        if (incognito != null) laptop.awaitModel("the incognito", 30.seconds) { it.me?.content?.incognito == incognito }

        laptop.awaitName("Anna")
        laptop.awaitModel("the card of the room", 30.seconds) { m -> m.cards[home]?.get(account)?.card?.name == "Anna" }
    }

    @Test
    fun aDeletedRecordStaysDeletedOnANewDeviceThoughAThirdOneWasOfflineWhileItWasDeleted() = scenario {
        val phone = harness.device("phone").also { it.createAccount("Ann") }
        val tablet = harness.device("tablet")
        tablet.joinAccountOf(phone)
        phone.editAccount(null) { it.copy(feedback_devices = mapOf("gone" to "phone", "kept" to "phone")) }
        tablet.awaitModel("the records") { it.me?.content?.feedback_devices?.size == 2 }
        tablet.stop()
        phone.editAccount(null) { it.copy(feedback_devices = it.feedback_devices - "gone") }
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(phone)

        val back = harness.device("tablet again", home = tablet.home)

        back.awaitModel("the deletion on the third device") { it.me?.content?.feedback_devices?.keys == setOf("kept") }
        back.rename("Anna")
        laptop.awaitName("Anna")
        laptop.awaitModel("only the kept record") { it.me?.content?.feedback_devices?.keys == setOf("kept") }
    }

    @Test
    fun aPairingInterruptedAfterTheAddLeavesNoAccountDataOnTheNewDeviceUntilTheNextWriteOfEachObject() = scenario {
        val refuse = AtomicBoolean(false)
        val phone = harness.device("phone", wrapRoomService = { real ->
            object : RoomServiceClient by real {
                override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
                    val call = real.SendMessage()
                    return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                        override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                            if (refuse.get()) throw GrpcException(GrpcStatus.UNAVAILABLE, "interrupted")
                            return call.execute(request)
                        }
                    }
                }
            }
        }).also { it.createAccount("Ann") }
        val image = "face".encodeUtf8()
        phone.editAccount(null) { it.copy(avatars = it.avatars + (image to image)) }
        val laptop = harness.device("laptop")
        refuse.set(true)

        laptop.joinAccountOf(phone)

        assertEquals(2, phone.awaitKeys(2).size)
        assertEquals(2, laptop.awaitKeys(2).size)
        repeat(2) {
            phone.pass()
            laptop.pass()
        }
        val bare = laptop.model.value.me?.content
        assertNull(bare?.main_card?.name?.takeIf { it.isNotEmpty() })
        assertTrue(bare?.avatars.isNullOrEmpty())
        refuse.set(false)
        phone.rename("Anna")
        laptop.awaitName("Anna")
        phone.editAccount(null) { it.copy(avatars = it.avatars + ("two".encodeUtf8() to "two".encodeUtf8())) }
        laptop.awaitModel("the avatar written after the interruption") { it.me?.content?.avatars?.containsKey("two".encodeUtf8()) == true }
    }

    @Test
    fun aNewDeviceGetsTheAccountThoughItsFirstWritesWereRefusedAndTheAdderRestarted() = scenario {
        val refuse = AtomicBoolean(false)
        val refused = CompletableDeferred<Unit>()
        val phone = harness.device("phone", wrapRoomService = { real ->
            object : RoomServiceClient by real {
                override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
                    val call = real.SendMessage()
                    return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                        override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                            if (!refuse.get()) return call.execute(request)
                            refused.complete(Unit)
                            throw GrpcException(GrpcStatus.INVALID_ARGUMENT, "refused")
                        }
                    }
                }
            }
        }).also { it.createAccount("Ann") }
        phone.setAvatar(null, squareAvatar)
        val secret = checkNotNull(phone.awaitModel { it.me?.content?.name_secret?.size == 32 }.me).content.name_secret
        phone.awaitModel("the writes of the account are sent") { it.pending.isEmpty() }
        val laptop = harness.device("laptop")
        refuse.set(true)
        laptop.joinAccountOf(phone)
        refused.await()
        phone.awaitModel("the refused writes left the queue") { it.pending.isEmpty() }
        phone.stop()

        harness.device("phone again", home = phone.home)

        laptop.awaitModel("the account of the first device", 30.seconds) {
            val content = it.me?.content
            content?.name_secret == secret && content.main_card?.name == "Ann" && content.avatars.isNotEmpty()
        }
    }

    @Test
    fun aPairedDeviceSettingAnAvatarBeforeTheAccountDataArrivesDoesNotReplaceTheNameSecret() = scenario {
        val refuse = AtomicBoolean(false)
        val phone = harness.device("phone", wrapRoomService = { real ->
            object : RoomServiceClient by real {
                override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
                    val call = real.SendMessage()
                    return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                        override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                            if (refuse.get()) throw GrpcException(GrpcStatus.UNAVAILABLE, "interrupted")
                            return call.execute(request)
                        }
                    }
                }
            }
        }).also { it.createAccount("Ann") }
        phone.setAvatar(null, squareAvatar)
        val secret = checkNotNull(phone.awaitModel { it.me?.content?.name_secret?.size == 32 }.me).content.name_secret
        val laptop = harness.device("laptop")
        refuse.set(true)
        laptop.joinAccountOf(phone)

        assertFailsWith<ClientError> { laptop.setAvatar(null, squareAvatar) }

        refuse.set(false)
        phone.rename("Anna")
        laptop.awaitName("Anna")
        laptop.awaitModel("the name secret of the first device") { it.me?.content?.name_secret == secret }
        laptop.setAvatar(null, squareAvatar)
        assertEquals(secret, checkNotNull(phone.model.value.me).content.name_secret)
    }

    @Test
    fun aRevokedDeviceNeverReadsWhatIsWrittenAfterItsRemove() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val annAccount = ann.account()
        val room = bob.createRoom("Home")
        ann.joinAndWait(bob.invite(room, 1, 1.days))
        val laptop = harness.device("laptop")
        laptop.joinAccountOf(ann)
        laptop.awaitModel("the room on the laptop") { m -> m.rooms.any { it.id == room && !it.joining } }
        laptop.stop()

        ann.revokeDevice(laptop.deviceId())
        ann.identity.connect()
        ann.rename("Anna")
        bob.awaitModel("the rename Bob reads") { m -> m.cards[room]?.get(annAccount)?.card?.name == "Anna" }

        val back = harness.device("laptop again", home = laptop.home)
        back.awaitModel("the revoked device is told it is gone") { it.session is SessionState.Gone }
        runCatching { back.core.rooms.refresh() }
        val names = back.model.value.cards.values.flatMap { it.values }.map { it.card.name }
        assertTrue("Anna" !in names, "the revoked device read $names")
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
