package app.fresence.client.delivery

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.awaitWhere
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.MediaKind
import app.fresence.model.PendingState
import app.fresence.model.RoomId
import com.google.rpc.ErrorInfo
import com.google.rpc.Status
import com.squareup.wire.AnyMessage
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import com.squareup.wire.GrpcStreamingCall
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.SubscribeRequest
import fresence.delivery.v1.SubscribeResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okio.ByteString
import org.junit.ClassRule
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

private val pace = TestPace()

private class SpacelessRoom(private val room: () -> RoomId?) {
    val on = AtomicBoolean(false)
    val offline = AtomicBoolean(false)
    val lost = CompletableDeferred<Unit>()

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = real.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    if (offline.get() && room()?.bytes == request.group_id) {
                        lost.complete(Unit)
                        throw IOException("down")
                    }
                    if (on.get() && room()?.bytes == request.group_id) {
                        val status = GrpcStatus.RESOURCE_EXHAUSTED
                        val info = AnyMessage.pack(ErrorInfo(reason = "room_log_server_quota", domain = "fresence"))
                        throw GrpcException(status, "x", Status(code = status.code, details = listOf(info)).encode(), null)
                    }
                    return call.execute(request)
                }
            }
        }
    }
}

private fun photo(): LocalFile {
    val header = byteArrayOf(-1, -40, -1, -64, 0, 17, 8, 1, -32, 2, -128, 3, 1, 34, 0, 2, 17, 1, 3, 17, 1)
    val file = File.createTempFile("fresence-other-device", ".jpg").apply { deleteOnExit() }
    file.writeBytes(header + Random(1).nextBytes(10_000))
    return LocalFile(file.path)
}

private suspend fun TestDevice.photosHandedOver(into: MutableSet<ByteString>, only: RoomId): Nothing = core.elements.collect { rooms ->
    val devices = rooms[only].orEmpty().values.flatMap { it.values }
    devices.flatMap { it.values }.mapNotNullTo(into) { it.photo?.media_id }
}

private suspend fun TestDevice.awaitPhoto(room: RoomId, id: MediaId, there: Boolean) {
    awaitModel(30.seconds) { m -> m.media.items[room].orEmpty().any { it.ref.id == id } == there }
}

private fun deafStream(real: DeliveryServiceClient): DeliveryServiceClient = object : DeliveryServiceClient by real {
    override fun Subscribe(): GrpcStreamingCall<SubscribeRequest, SubscribeResponse> = throw IOException("down")
}

class OtherDeviceQueuedPostScenarioTest {
    @Test
    fun aRowQueuedOfflineIsNotSentAfterAnotherOwnDeviceDeletedItsPost() = scenario {
        var cut: RoomId? = null
        val server = SpacelessRoom { cut }
        val ann = harness.device("Ann", wrapRoomService = server::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val den = ann.createRoom("Den")
        val home = ann.createRoom("Home")
        listOf(den, home).forEach { bob.joinAndWait(ann.invite(it, maxUses = 1, ttl = 1.days)) }
        ann.awaitModel(30.seconds) { m -> m.rooms.filter { it.id in setOf(den, home) }.all { it.members.size == 2 } && m.pending.isEmpty() }
        val laptop = harness.device("Laptop")
        laptop.joinAccountOf(ann)
        val handed = ConcurrentHashMap.newKeySet<ByteString>()
        val watch = launch(Dispatchers.Unconfined) { bob.photosHandedOver(handed, home) }

        cut = home
        server.offline.set(true)
        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(den, home), 1.hours, notify = false)
        server.lost.await()
        val post = laptop.awaitModel(30.seconds) { m -> m.media.items[den].orEmpty().size == 1 }.media.items.getValue(den).single().ref.id
        ann.stop()
        laptop.deleteMedia(post)
        bob.awaitPhoto(den, post, there = false)

        val restarted = harness.device("Ann", home = ann.home, wrapStream = ::deafStream)
        restarted.core.stores.outbox.state.awaitWhere(30.seconds, "the queued rows of the room to leave", { "${it.writes}" }) { box ->
            box.writes.none { it.group == home.bytes }
        }
        laptop.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        bob.awaitModel(30.seconds) { m -> m.media.items[home].orEmpty().any { it.ref.id != post } }
        watch.cancel()
        assertFalse(post.bytes in handed, "the room got a post another own device took back")
    }

    @Test
    fun aPostMovedOnAnotherOwnDeviceWhileItWaitsForARoomNeverReachesIt() = scenario {
        var full: RoomId? = null
        val server = SpacelessRoom { full }
        val ann = harness.device("Ann", wrapRoomService = server::wrap).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val den = ann.createRoom("Den")
        val home = ann.createRoom("Home")
        val work = ann.createRoom("Work")
        listOf(den, home, work).forEach { bob.joinAndWait(ann.invite(it, maxUses = 1, ttl = 1.days)) }
        ann.awaitModel(30.seconds) { m -> m.rooms.filter { it.id in setOf(den, home, work) }.all { it.members.size == 2 } && m.pending.isEmpty() }
        val laptop = harness.device("Laptop")
        laptop.joinAccountOf(ann)
        val handed = ConcurrentHashMap.newKeySet<ByteString>()
        val watch = launch(Dispatchers.Unconfined) { bob.photosHandedOver(handed, home) }

        full = home
        server.on.set(true)
        val post = pace.held {
            ann.post(photo(), MediaKind.KIND_PHOTO, setOf(den, home), 1.hours, notify = false)
            ann.awaitModel(30.seconds) { m -> m.pending.any { it.state is PendingState.Held } }
            laptop.awaitModel(30.seconds) { m -> m.media.items[den].orEmpty().size == 1 && m.rooms.any { it.id == work } }
                .media.items.getValue(den).single().ref.id
        }
        laptop.setMediaRooms(post, setOf(work))
        bob.awaitPhoto(den, post, there = false)
        // Ann has read the Den log past the change once a later entry of it shows.
        laptop.post(photo(), MediaKind.KIND_PHOTO, setOf(den), 1.hours, notify = false)
        ann.awaitModel(30.seconds) { m -> m.media.items[den].orEmpty().any { it.ref.id != post } }
        server.on.set(false)
        pace.advance(2.hours)

        ann.post(photo(), MediaKind.KIND_PHOTO, setOf(home), 1.hours, notify = false)
        bob.awaitModel(30.seconds) { m -> m.media.items[home].orEmpty().any { it.ref.id != post } }
        watch.cancel()
        assertFalse(post.bytes in handed, "the room got a post another own device took back")
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true, pace = pace, publishGap = 100.milliseconds)
    }
}
