package app.fresence.client.media

import app.fresence.client.AWAIT_CEILING
import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.WallJumpClock
import app.fresence.client.awaitModel
import app.fresence.client.awaitPasses
import app.fresence.client.awaitWhere
import app.fresence.client.delivery.StreamLink
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.client.showDeviceCode
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import com.squareup.wire.GrpcStreamingCall
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.SubscribeRequest
import fresence.delivery.v1.SubscribeResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import org.junit.ClassRule
import java.io.File
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private val TTL = 1.days
private const val STREAM_ONLINE = "info:delivery_stream_online"

private suspend fun NextHarness.person(name: String): TestDevice = device(name).also { it.createAccount(name) }

// SOI and a 640x480 SOF0 header, then noise: what photoFormat reads.
private fun photo(seed: Int): LocalFile {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, 1, 0xE0.toByte(), 2, 0x80.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    val file = File.createTempFile("fresence-arrival", ".jpg").apply { deleteOnExit() }
    file.writeBytes(head + Random(seed).nextBytes(10_000))
    return LocalFile(file.path)
}

private fun CoroutineScope.arrivalsOf(device: TestDevice): MutableStateFlow<List<MediaId>> {
    val seen = MutableStateFlow(emptyList<MediaId>())
    launch(start = CoroutineStart.UNDISPATCHED) { device.core.postArrivals.collect { arrival -> seen.update { it + arrival.item.ref.id } } }
    return seen
}

private fun MediaId.short() = bytes.hex().take(8)

private suspend fun MutableStateFlow<List<MediaId>>.await(count: Int): List<MediaId> =
    awaitWhere(AWAIT_CEILING, "$count arrivals", { "arrived ${it.map(MediaId::short)}" }) { it.size >= count }

private suspend fun TestDevice.linkWhere(predicate: (StreamLink) -> Boolean) {
    delivery.state.awaitWhere(AWAIT_CEILING, "a stream link", { "link ${it.link}" }) { predicate(it.link) }
}

// notifyAt is the author's server-time estimate and the first sync is this device's: a post counts as news only once the former is past the latter.
private suspend fun TestDevice.awaitNewsFrom(author: TestDevice, room: RoomId) {
    val synced = awaitModel(what = "the room synced") { m -> room in m.feedSyncedAt }.feedSyncedAt.getValue(room)
    awaitPasses(pass = {}, probe = { author.core.serverClock.now() }, done = { it > synced })
}

private fun TestDevice.arrivalsState(room: RoomId): String {
    val items = model.value.media.items[room].orEmpty().joinToString { "${it.ref.id.short()} notifyAt=${it.notifyAt}" }
    val notified = core.stores.sync.state.value.notified_posts.keys.map { it.take(8) }
    return "notified=$notified firstSyncedAt=${core.feed.syncedAt.value[room]} clockOffset=${core.serverClock.offset} items=[$items]"
}

private suspend fun TestDevice.post(room: RoomId, seed: Int, notify: Boolean): MediaId {
    val before = model.value.media.items[room].orEmpty().map { it.ref.id }.toSet()
    post(photo(seed), MediaKind.KIND_PHOTO, setOf(room), 1.hours, notify)
    val model = awaitModel { m -> m.media.uploads.isEmpty() && m.media.items[room].orEmpty().any { it.ref.id !in before } }
    return model.media.items.getValue(room).first { it.ref.id !in before }.ref.id
}

private class HeldHeartbeats {
    private val released = CompletableDeferred<Unit>()

    fun release() {
        released.complete(Unit)
    }

    fun wrap(real: DeliveryServiceClient): DeliveryServiceClient = object : DeliveryServiceClient by real {
        override fun Subscribe(): GrpcStreamingCall<SubscribeRequest, SubscribeResponse> {
            val call = real.Subscribe()
            return object : GrpcStreamingCall<SubscribeRequest, SubscribeResponse> by call {
                override fun executeIn(scope: CoroutineScope): Pair<SendChannel<SubscribeRequest>, ReceiveChannel<SubscribeResponse>> {
                    val (requests, responses) = call.executeIn(scope)
                    val passed = Channel<SubscribeResponse>(Channel.UNLIMITED)
                    scope.launch {
                        for (message in responses) {
                            if (message.heartbeat == null) {
                                passed.send(message)
                            } else {
                                launch {
                                    released.await()
                                    passed.send(message)
                                }
                            }
                        }
                        passed.close()
                    }
                    return requests to passed
                }
            }
        }
    }
}

class PostArrivalsScenarioTest {
    @Test
    fun aNotifiedPostArrivesOnceForAFriendThroughAReconnectAndARestartAndNeverForItsOwner() = scenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Home")
        val bob = harness.person("Bob")
        bob.join(ann.invite(room, 1, TTL))
        bob.awaitNewsFrom(ann, room)
        val atBob = arrivalsOf(bob)
        val atAnn = arrivalsOf(ann)

        ann.post(room, seed = 1, notify = false)
        val first = ann.post(room, seed = 2, notify = true)
        assertEquals(listOf(first), atBob.await(1))

        val online = bob.log.events.count { it == STREAM_ONLINE }
        harness.cutConnections()
        bob.log.awaitCount(online + 1, STREAM_ONLINE)
        ann.notifyUpload(ann.model.value.media.postIds.entries.single { it.value == first }.key)
        val second = ann.post(room, seed = 3, notify = true)
        assertEquals(listOf(first, second), atBob.await(2), "a reconnect and a newer notify_at do not notify again")

        harness.cutConnections()
        bob.linkWhere { it is StreamLink.Online }
        val third = ann.post(room, seed = 4, notify = true)
        assertEquals(listOf(first, second, third), atBob.await(3), "a second reconnect does not notify again")
        assertEquals(emptyList(), atAnn.value)
        coroutineContext.cancelChildren()

        bob.stop()
        val back = harness.device("Bob", home = bob.home, start = false)
        val kept = back.core.stores.sync.state.value.notified_posts.keys
        assertTrue(listOf(first, second, third).all { it.bytes.hex() in kept }, "a restart keeps the notified ids")
        val atBack = arrivalsOf(back)
        back.core.start()
        back.awaitModel(what = "the three notified posts replayed after the restart") { m ->
            m.media.items[room].orEmpty().map { it.ref.id }.containsAll(listOf(first, second, third)) && room in m.feedSyncedAt
        }
        val fourth = ann.post(room, seed = 7, notify = true)
        assertEquals(listOf(fourth), atBack.await(1), "a restart replays the notified posts without notifying; only the fresh one arrives")
        coroutineContext.cancelChildren()
    }

    @Test
    fun aNewDeviceHasNoPostsFromBeforeItJoinedAndNotifiesOnlyFreshOnes() = scenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Home")
        val bob = harness.person("Bob")
        bob.join(ann.invite(room, 1, TTL))
        val old = ann.post(room, seed = 5, notify = true)

        val phone = harness.device("Bob phone")
        val atPhone = arrivalsOf(phone)
        bob.addDevice(phone.showDeviceCode())
        phone.awaitNewsFrom(ann, room)
        val fresh = ann.post(room, seed = 6, notify = true)
        val arrived = atPhone.await(1)
        assertEquals(listOf(fresh), arrived, "old=${old.short()} fresh=${fresh.short()} arrived=${arrived.map(MediaId::short)} ${phone.arrivalsState(room)}")
        coroutineContext.cancelChildren()
    }

    @Test
    fun aPostSentRightAfterAJoinIsNotifiedOnADeviceWithAFastClockThatHasNoHeartbeatYet() = scenario {
        val ann = harness.person("Ann")
        val room = ann.createRoom("Home")
        val heartbeats = HeldHeartbeats()
        val bob = harness.device("Bob", clock = WallJumpClock().apply { by = 20.seconds }, wrapStream = heartbeats::wrap)
        bob.createAccount("Bob")
        bob.joinAndWait(ann.invite(room, 1, TTL))
        val atBob = arrivalsOf(bob)
        val fresh = ann.post(room, seed = 8, notify = true)
        bob.awaitModel(what = "the post on Bob") { m -> m.media.items[room].orEmpty().any { it.ref.id == fresh } }
        heartbeats.release()

        assertEquals(listOf(fresh), atBob.await(1), bob.arrivalsState(room))
        coroutineContext.cancelChildren()
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
