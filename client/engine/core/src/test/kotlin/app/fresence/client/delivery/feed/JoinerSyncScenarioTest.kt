package app.fresence.client.delivery.feed

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestHome
import app.fresence.client.WallJumpClock
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.awaitWhere
import app.fresence.client.collect.CollectRequest
import app.fresence.client.collect.Collector
import app.fresence.client.collect.Readings
import app.fresence.client.contract.note
import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.delivery.refusedWith
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.client.stickerTexts
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.LocalFile
import app.fresence.model.MediaItem
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.StickerId
import app.fresence.model.avatarIn
import app.fresence.model.hiddenIds
import app.fresence.model.stickerStacks
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Media
import fresence.content.v1.MediaTile
import fresence.content.v1.Photo
import fresence.content.v1.Place
import fresence.content.v1.Widget
import fresence.rooms.v1.GetLogRequest
import fresence.rooms.v1.GetLogResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.launch
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import org.junit.ClassRule
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val TTL = 1.days
private const val LARGE_AVATAR_PADDING = 4096
private const val LARGE_MESSAGE = 2048

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private fun AppModel.posts(room: RoomId): List<MediaItem> = media.items[room].orEmpty()

private fun AppModel.elementsOf(room: RoomId, account: AccountId) = cards[room]?.get(account)?.elements.orEmpty().values.flatMap { it.keys }

private fun jpeg(size: Int, seed: Int): ByteArray {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8,
        (480 shr 8).toByte(), 480.toByte(), (640 shr 8).toByte(), 640.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    return head + Random(seed).nextBytes(size - head.size)
}

private suspend fun <T> TestDevice.awaitOrFail(probe: suspend () -> T, done: (T) -> Boolean): T =
    awaitPasses(pass = {}, probe = probe, done = done).also { assertTrue(done(it), "timed out at $it") }

private fun refusal(status: GrpcStatus) = GrpcException(status, "refused", null, null)

private fun file(bytes: ByteArray): LocalFile =
    LocalFile(File.createTempFile("fresence-joiner", ".jpg").apply { deleteOnExit() }.also { it.writeBytes(bytes) }.path)

private class SendGate {
    @Volatile
    var failure: ((SendMessageRequest) -> Exception?)? = null

    @Volatile
    var refused = 0

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = real.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    failure?.invoke(request)?.let {
                        refused++
                        throw it
                    }
                    return call.execute(request)
                }
            }
        }
    }
}

private fun RoomServiceClient.withoutLogs(offline: AtomicBoolean): RoomServiceClient = object : RoomServiceClient by this {
    override fun GetLog(): GrpcCall<GetLogRequest, GetLogResponse> {
        val call = this@withoutLogs.GetLog()
        return object : GrpcCall<GetLogRequest, GetLogResponse> by call {
            override suspend fun execute(request: GetLogRequest): GetLogResponse = if (offline.get()) throw IOException("no network") else call.execute(request)
        }
    }
}

private class Asleep(val home: TestHome, val host: TestDevice, val account: AccountId, val newcomer: TestDevice, val room: RoomId)

private class Playing(@Volatile var title: String) : Collector {
    override val changes = MutableSharedFlow<Unit>()

    override suspend fun collect(request: CollectRequest): Readings = Readings.of(Element(id = "media", media = Media(playing = true, title = title)))

    override fun incognitoStarted(at: Instant) = Unit
}

private val trackLayout =
    Layout(detail = listOf(Widget(place = Place(cols = 2, rows = 1), media = MediaTile(ref = ElementRef(element = "media")))))

private suspend fun NextHarness.asleepThroughAJoin(
    bob: TestDevice = device("Bob", platform = "android"),
    beforeSleep: suspend (watcher: TestDevice, RoomId) -> Unit = { _, _ -> },
): Asleep {
    val ann = person("Ann")
    bob.createAccount("Bob")
    bob.core.setPresent(true)
    val cleo = person("Cleo")
    val dinner = ann.createRoom("Dinner")
    bob.joinAndWait(ann.invite(dinner, maxUses = 1, ttl = TTL))
    val bobId = bob.account()
    ann.awaitModel(30.seconds) { it.cards[dinner]?.get(bobId)?.card?.name == "Bob" }
    beforeSleep(ann, dinner)
    bob.stop()
    cleo.joinAndWait(ann.invite(dinner, maxUses = 1, ttl = TTL))
    return Asleep(bob.home, ann, bobId, cleo, dinner)
}

// Ann with objects in Bob's room, then offline for writes while Cleo's device is added.
private class Held(val gate: SendGate, val ann: TestDevice, val bob: TestDevice, val cleo: TestDevice, val room: RoomId)

private suspend fun NextHarness.held(): Held {
    val gate = SendGate()
    val ann = device("Ann", wrapRoomService = gate::wrap).also { it.createAccount("Ann") }
    val bob = person("Bob")
    val cleo = person("Cleo")
    val dinner = bob.createRoom("Dinner")
    ann.joinAndWait(bob.invite(dinner, maxUses = 1, ttl = TTL))
    return Held(gate, ann, bob, cleo, dinner)
}

private suspend fun Held.addCleoWhileTheWriteWaits(key: String) {
    cleo.joinAndWait(bob.invite(room, maxUses = 1, ttl = TTL))
    ann.core.rooms.refresh()
    ann.awaitOrFail({ ann.core.feed.queuedKeys(room) }) { keys -> keys.any { it.startsWith(key) } && gate.refused >= 2 }
    gate.failure = null
}

class JoinerSyncScenarioTest {
    private val avatar = checkNotNull(javaClass.getResource("/photos/avatar.webp")).readBytes().toByteString()
    private val changed = (avatar.toByteArray() + 0).toByteString()

    @Test
    fun anAvatarChangedWhileADeviceIsAddedSurvives() = scenario {
        val held = harness.held()
        val annId = held.ann.account()
        held.ann.setAvatar(held.room, avatar)
        held.bob.awaitModel(30.seconds) { it.avatarIn(held.room, annId)?.bytes == avatar }
        held.gate.failure = { IOException("offline") }
        held.ann.setAvatar(held.room, changed)

        held.addCleoWhileTheWriteWaits("avatar")

        held.cleo.awaitModel(30.seconds) { it.avatarIn(held.room, annId)?.bytes == changed }
        held.bob.awaitModel(30.seconds) { it.avatarIn(held.room, annId)?.bytes == changed }
    }

    @Test
    fun aStickerTornWhileADeviceIsAddedStaysTorn() = scenario {
        val held = harness.held()
        val bobId = held.bob.account()
        held.ann.stickText(held.room, bobId, "Torn")
        val torn = held.bob.awaitModel(30.seconds) { it.stickerTexts(held.room, bobId) == listOf("Torn") }
            .stickerStacks(held.room).getValue(bobId).shown.single()
        held.gate.failure = { IOException("offline") }
        launch { runCatching { held.ann.tear(held.room, bobId, StickerId(torn.sticker.id)) } }

        held.addCleoWhileTheWriteWaits("note/")
        held.ann.stickText(held.room, bobId, "Control")

        held.cleo.awaitModel(30.seconds) { it.stickerTexts(held.room, bobId) == listOf("Control") }
        held.bob.awaitModel(30.seconds) { it.stickerTexts(held.room, bobId) == listOf("Control") }
    }

    @Test
    fun aRefusedObjectDoesNotHoldBackTheOtherObjectsFromTheAddedDevice() = scenario {
        val gate = SendGate()
        val ann = harness.device("Ann", wrapRoomService = gate::wrap).also { it.createAccount("Ann") }
        val bob = harness.person("Bob")
        val cleo = harness.person("Cleo")
        val dinner = ann.createRoom("Dinner")
        bob.joinAndWait(ann.invite(dinner, maxUses = 1, ttl = TTL))
        val annId = ann.account()
        val bobId = bob.account()
        ann.setAvatar(dinner, (avatar.toByteArray() + ByteArray(LARGE_AVATAR_PADDING)).toByteString())
        ann.awaitModel(30.seconds) { it.avatarIn(dinner, annId) != null }
        ann.stickText(dinner, bobId, "hi")
        ann.awaitOrFail({ ann.core.feed.queuedKeys(dinner) }) { it.isEmpty() }
        gate.failure = { request -> refusal(GrpcStatus.PERMISSION_DENIED).takeIf { request.message.size > LARGE_MESSAGE } }

        cleo.joinAndWait(ann.invite(dinner, maxUses = 1, ttl = TTL))

        cleo.awaitModel(30.seconds) { it.stickerTexts(dinner, bobId) == listOf("hi") }
        assertTrue(gate.refused >= 1, "the avatar was not refused")
    }

    @Test
    fun aStickerTornOnTheOtherDeviceWhileThisOneWaitsToSendItAgainStaysTorn() = scenario {
        val gate = SendGate()
        val phone = harness.device("phone", wrapRoomService = gate::wrap).also { it.createAccount("Ann") }
        val laptop = harness.device("laptop").also { it.joinAccountOf(phone) }
        val bob = harness.person("Bob")
        val cleo = harness.person("Cleo")
        val dinner = bob.createRoom("Dinner")
        phone.joinAndWait(bob.invite(dinner, maxUses = 1, ttl = TTL))
        laptop.awaitModel(30.seconds) { model -> model.rooms.any { it.id == dinner } }
        val bobId = bob.account()
        phone.stickText(dinner, bobId, "Kept")
        phone.stickText(dinner, bobId, "Torn")
        val both = listOf("Kept", "Torn")
        val torn = laptop.awaitModel(30.seconds) { it.stickerTexts(dinner, bobId) == both }.stickerStacks(dinner).getValue(bobId).shown.last()
        laptop.kill()
        gate.failure = { IOException("offline") }
        cleo.joinAndWait(bob.invite(dinner, maxUses = 1, ttl = TTL))
        phone.core.rooms.refresh()
        phone.awaitOrFail({ phone.core.feed.queuedKeys(dinner) }) { keys -> keys.count { it.startsWith("note/") } == 2 }

        val reopened = harness.device("laptop", home = laptop.home)
        reopened.awaitModel(30.seconds) { it.stickerTexts(dinner, bobId) == both }
        reopened.tear(dinner, bobId, StickerId(torn.sticker.id))
        bob.awaitModel(30.seconds) { it.stickerTexts(dinner, bobId) == listOf("Kept") }
        phone.core.rooms.refresh()
        gate.failure = null
        phone.awaitOrFail({ phone.core.feed.queuedKeys(dinner) }) { keys -> keys.none { it.startsWith("note/") } }
        phone.stickText(dinner, bobId, "Control")

        cleo.awaitModel(30.seconds) { it.stickerTexts(dinner, bobId) == listOf("Kept", "Control") }
    }

    @Test
    fun aStickerPeeledBeforeADeviceWasPairedIsOnItsHiddenList() = scenario {
        val phone = harness.person("Ann")
        val bob = harness.person("Bob")
        val dinner = phone.createRoom("Dinner")
        bob.joinAndWait(phone.invite(dinner, maxUses = 1, ttl = TTL))
        val annId = phone.account()
        val stuck = bob.core.stick(dinner, annId, note())
        phone.awaitOrFail({ phone.core.feed.heldEntries(dinner) }) { list -> list.any { it.content.note != null } }
        bob.kill()
        phone.core.peel(dinner, StickerId(stuck.id))
        phone.awaitOrFail({ phone.core.feed.queuedKeys(dinner) }) { "hidden" !in it }
        phone.core.rooms.refresh()

        val laptop = harness.device("laptop").also { it.joinAccountOf(phone) }

        laptop.awaitOrFail({ hiddenIds(laptop.core.feed.heldEntries(dinner), annId).values.flatten() }) { ids: List<ByteString> ->
            ids.contains(stuck.id)
        }
    }

    @Test
    fun aFriendsAppClosedBeforeItSentTheCardAgainSendsItAfterARestart() = scenario {
        val gate = SendGate()
        val ann = harness.person("Ann")
        val bob = harness.device("Bob", wrapRoomService = gate::wrap).also { it.createAccount("Bob") }
        val cleo = harness.person("Cleo")
        val dinner = ann.createRoom("Dinner")
        bob.joinAndWait(ann.invite(dinner, maxUses = 1, ttl = TTL))
        val bobId = bob.account()
        ann.awaitModel(30.seconds) { it.cards[dinner]?.get(bobId)?.card?.name == "Bob" }
        gate.failure = { refusal(GrpcStatus.PERMISSION_DENIED) }

        cleo.joinAndWait(ann.invite(dinner, maxUses = 1, ttl = TTL))
        bob.core.rooms.refresh()
        bob.awaitOrFail({ gate.refused }) { it >= 1 }
        bob.kill()
        harness.device("Bob", home = bob.home)

        cleo.awaitModel("Bob's card", 30.seconds) { it.cards[dinner]?.get(bobId)?.card?.name == "Bob" }
    }

    @Test
    fun aPhoneWokenByAJoinSendsItsCardBeforeItSleeps() = scenario {
        val asleep = harness.asleepThroughAJoin()

        val woken = harness.device("Bob", platform = "android", home = asleep.home, start = false)
        woken.core.syncOnce(20.seconds)
        assertEquals(0, woken.log.events.count { it == "info:sync_once_objects_unsent" })
        woken.kill()

        asleep.newcomer.awaitModel("Bob's card", 15.seconds) { it.cards[asleep.room]?.get(asleep.account)?.card?.name == "Bob" }
    }

    @Test
    fun aSectionWithNothingLeftInItHoldsNoWake() = scenario {
        val bob = harness.device("Bob", platform = "android", collector = Playing("one"), starterLayout = { trackLayout })
        val asleep = harness.asleepThroughAJoin(bob) { ann, room ->
            val account = bob.account()
            bob.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = trackLayout)) }
            ann.awaitModel("the reading", 30.seconds) { it.elementsOf(room, account).isNotEmpty() }
            bob.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = Layout())) }
            ann.awaitModel("no reading", 30.seconds) { it.elementsOf(room, account).isEmpty() }
        }

        val woken = harness.device("Bob", platform = "android", home = asleep.home, start = false)
        woken.core.syncOnce(20.seconds)

        assertEquals(0, woken.log.events.count { it == "info:sync_once_objects_unsent" })
    }

    @Test
    fun aQueuedSectionThatNoLongerFitsTheRoomHoldsNoWake() = scenario {
        val gate = SendGate()
        val collector = Playing("one")
        val bob = harness.device("Bob", platform = "android", collector = collector, starterLayout = { trackLayout }, wrapRoomService = gate::wrap)
        val asleep = harness.asleepThroughAJoin(bob) { ann, room ->
            val account = bob.account()
            bob.editAccount(null) { it.copy(main_card = it.main_card?.copy(layout = trackLayout)) }
            ann.awaitModel("the reading", 30.seconds) { it.elementsOf(room, account).isNotEmpty() }
            gate.failure = { IOException("no network") }
            collector.title = "two"
            collector.changes.emit(Unit)
            bob.core.stores.outbox.state.awaitWhere(30.seconds, "the section to queue", { "${it.writes.size}" }) { it.writes.isNotEmpty() }
            val huge = Photo(media_id = "one".encodeUtf8(), key = ByteArray(64 * 1024).toByteString())
            val post = Element(id = "photo:one", photo = huge, observed_at = wireOf(WallJumpClock().now()), valid_for = wireDuration(1.hours))
            bob.core.publisher.submitMedia(post, setOf(room), null, null)
        }

        val woken = harness.device("Bob", platform = "android", home = asleep.home, start = false)
        woken.core.syncOnce(20.seconds)

        assertEquals(1, woken.log.events.count { it == "error:publish_section_too_large" })
        assertEquals(0, woken.log.events.count { it == "info:sync_once_objects_unsent" }, "the wake ran to its limit")
    }

    @Test
    fun aCardThatCouldNotLeaveInOneWakeLeavesInTheNext() = scenario {
        val asleep = harness.asleepThroughAJoin()
        val gate = SendGate().apply { failure = { IOException("no network") } }
        val woken = harness.device("Bob", platform = "android", home = asleep.home, start = false, wrapRoomService = gate::wrap)
        assertFalse(woken.core.syncOnce(5.seconds), "the wake said it was done")
        assertEquals(1, woken.log.events.count { it == "info:sync_once_objects_unsent" })
        assertEquals(0, woken.log.events.count { it == "warn:sync_once_timed_out" })

        gate.failure = null
        assertTrue(woken.core.syncOnce(20.seconds), "the wake left something behind")
        woken.kill()

        asleep.newcomer.awaitModel("Bob's card", 15.seconds) { it.cards[asleep.room]?.get(asleep.account)?.card?.name == "Bob" }
    }

    @Test
    fun aPhoneWokenByJoinsInTwoRoomsSendsItsCardToBoth() = scenario {
        val bob = harness.device("Bob", platform = "android")
        var second: RoomId? = null
        val asleep = harness.asleepThroughAJoin(bob) { ann, _ ->
            val home = ann.createRoom("Home")
            bob.joinAndWait(ann.invite(home, maxUses = 1, ttl = TTL))
            val bobId = bob.account()
            ann.awaitModel(30.seconds) { it.cards[home]?.get(bobId)?.card?.name == "Bob" }
            second = home
        }
        val home = checkNotNull(second)
        asleep.newcomer.joinAndWait(asleep.host.invite(home, maxUses = 1, ttl = TTL))

        val woken = harness.device("Bob", platform = "android", home = asleep.home, start = false)
        val done = woken.core.syncOnce(20.seconds)
        woken.kill()

        assertTrue(done)
        asleep.newcomer.awaitModel("Bob's cards", 15.seconds) { model ->
            listOf(asleep.room, home).all { model.cards[it]?.get(asleep.account)?.card?.name == "Bob" }
        }
    }

    @Test
    fun ofTwoWakesAtOnceNoneSaysItIsDoneBeforeTheCardLeft() = scenario {
        val asleep = harness.asleepThroughAJoin()
        val sent = AtomicInteger()
        val gate = SendGate().apply { failure = { null.also { sent.incrementAndGet() } } }
        val woken = harness.device("Bob", platform = "android", home = asleep.home, start = false, wrapRoomService = gate::wrap)

        val sentAtTheEnd = coroutineScope {
            List(2) { async { woken.core.syncOnce(20.seconds) to sent.get() } }.awaitAll()
        }

        assertTrue(sentAtTheEnd.all { (done, before) -> done && before > 0 }, "$sentAtTheEnd")
    }

    @Test
    fun aWakeThatCouldNotReadTheRoomIsNotDone() = scenario {
        val asleep = harness.asleepThroughAJoin()
        val offline = AtomicBoolean(true)
        val woken = harness.device("Bob", platform = "android", home = asleep.home, start = false, wrapRoomService = { it.withoutLogs(offline) })
        assertFalse(woken.core.syncOnce(5.seconds), "the wake said it was done")

        offline.set(false)
        assertTrue(woken.core.syncOnce(20.seconds), "the wake left something behind")
        woken.kill()

        asleep.newcomer.awaitModel("Bob's card", 15.seconds) { it.cards[asleep.room]?.get(asleep.account)?.card?.name == "Bob" }
    }

    @Test
    fun aWakeWhoseCardTheServerTurnsDownDoesNotRunToItsLimit() = turnedDownWakeEnds { refusal(GrpcStatus.PERMISSION_DENIED) }

    @Test
    fun aWakeOfARoomWithoutSpaceDoesNotRunToItsLimit() = turnedDownWakeEnds { refusedWith(GrpcStatus.RESOURCE_EXHAUSTED, "room_log_quota") }

    private fun turnedDownWakeEnds(answer: () -> Exception) = scenario {
        val asleep = harness.asleepThroughAJoin()
        val gate = SendGate().apply { failure = { answer() } }
        val woken = harness.device("Bob", platform = "android", home = asleep.home, start = false, wrapRoomService = gate::wrap)

        val done = woken.core.syncOnce(20.seconds)

        assertTrue(gate.refused > 0, "nothing was sent")
        assertEquals(0, woken.log.events.count { it == "info:sync_once_objects_unsent" }, "the wake ran to its limit")
        assertTrue(done, "a retry would only be turned down again")
    }

    @Test
    fun aJoinerSeesStickersStuckOnAnotherMemberBeforeTheJoin() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val cleo = harness.person("Cleo")
        val dinner = ann.createRoom("Dinner")
        bob.joinAndWait(ann.invite(dinner, maxUses = 1, ttl = TTL))
        val annId = ann.account()
        bob.stickText(dinner, annId, "hi")
        ann.awaitModel(30.seconds) { it.stickerTexts(dinner, annId) == listOf("hi") }

        cleo.joinAndWait(ann.invite(dinner, maxUses = 1, ttl = TTL))

        cleo.awaitModel(30.seconds) { it.stickerTexts(dinner, annId) == listOf("hi") }
    }

    @Test
    fun aJoinerSeesTheRoomAvatarSetBeforeTheJoin() = scenario {
        val ann = harness.person("Ann")
        val cleo = harness.person("Cleo")
        val dinner = ann.createRoom("Dinner")
        val annId = ann.account()

        ann.setAvatar(dinner, avatar)
        ann.awaitModel(30.seconds) { it.avatarIn(dinner, annId) != null }

        cleo.joinAndWait(ann.invite(dinner, maxUses = 1, ttl = TTL))

        val seen = cleo.awaitModel(30.seconds) { it.avatarIn(dinner, annId) != null }.avatarIn(dinner, annId)
        assertEquals(avatar, seen?.bytes)
    }

    @Test
    fun aJoinerSeesALivePostMadeBeforeTheJoin() = scenario {
        val ann = harness.person("Ann")
        val cleo = harness.person("Cleo")
        val home = ann.createRoom("Home")

        ann.post(file(jpeg(20_000, seed = 3)), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        ann.awaitModel(30.seconds) { it.posts(home).size == 1 && it.media.uploads.isEmpty() }

        cleo.joinAndWait(ann.invite(home, maxUses = 1, ttl = TTL))

        assertEquals(1, cleo.awaitModel(30.seconds) { it.posts(home).size == 1 }.posts(home).size)
    }

    @Test
    fun anExpiredPostIsNotSentToTheJoiner() = scenario {
        val ann = harness.person("Ann")
        val cleo = harness.person("Cleo")
        val home = ann.createRoom("Home")

        ann.post(file(jpeg(20_000, seed = 4)), MediaKind.KIND_PHOTO, setOf(home), 2.seconds, notify = false)
        ann.awaitModel(30.seconds) { it.posts(home).size == 1 }
        ann.awaitModel(30.seconds) { it.posts(home).isEmpty() }

        cleo.joinAndWait(ann.invite(home, maxUses = 1, ttl = TTL))
        ann.post(file(jpeg(20_000, seed = 5)), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)

        val seen = cleo.awaitModel(30.seconds) { it.posts(home).isNotEmpty() }.posts(home)
        assertEquals(1, seen.size)
        assertEquals(ann.awaitModel { it.posts(home).size == 1 }.posts(home).single().ref.id, seen.single().ref.id)
    }

    @Test
    fun aTornStickerIsNotSentToTheJoiner() = scenario {
        val ann = harness.person("Ann")
        val bob = harness.person("Bob")
        val cleo = harness.person("Cleo")
        val dinner = ann.createRoom("Dinner")
        bob.joinAndWait(ann.invite(dinner, maxUses = 1, ttl = TTL))
        val bobId = bob.account()
        ann.stickText(dinner, bobId, "Torn")
        val torn = ann.awaitModel(30.seconds) { it.stickerTexts(dinner, bobId) == listOf("Torn") }.stickerStacks(dinner).getValue(bobId).shown.single()
        ann.tear(dinner, bobId, StickerId(torn.sticker.id))
        ann.awaitModel(30.seconds) { it.stickerTexts(dinner, bobId).isEmpty() }

        cleo.joinAndWait(ann.invite(dinner, maxUses = 1, ttl = TTL))
        ann.stickText(dinner, bobId, "Control")

        cleo.awaitModel(30.seconds) { it.stickerTexts(dinner, bobId) == listOf("Control") }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true)
    }
}
