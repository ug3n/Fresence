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
import app.fresence.model.RoomId
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcException
import com.squareup.wire.GrpcStatus
import com.squareup.wire.GrpcStreamingCall
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.SubscribeRequest
import fresence.delivery.v1.SubscribeResponse
import fresence.rooms.v1.GetLogRequest
import fresence.rooms.v1.GetLogResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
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

private class Wire {
    val deaf = AtomicBoolean(false)
    val refusing: MutableSet<RoomId> = ConcurrentHashMap.newKeySet()
    val unreadable: MutableSet<RoomId> = ConcurrentHashMap.newKeySet()

    fun stream(real: DeliveryServiceClient): DeliveryServiceClient = object : DeliveryServiceClient by real {
        override fun Subscribe(): GrpcStreamingCall<SubscribeRequest, SubscribeResponse> = if (deaf.get()) throw IOException("down") else real.Subscribe()
    }

    fun rooms(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun GetLog(): GrpcCall<GetLogRequest, GetLogResponse> {
            val call = real.GetLog()
            return object : GrpcCall<GetLogRequest, GetLogResponse> by call {
                override suspend fun execute(request: GetLogRequest): GetLogResponse {
                    if (RoomId(request.group_id) in unreadable) throw GrpcException(GrpcStatus.INTERNAL, "x", null, null)
                    return call.execute(request)
                }
            }
        }

        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = real.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    if (RoomId(request.group_id) in refusing) throw IOException("down")
                    return call.execute(request)
                }
            }
        }
    }
}

private fun photo(): LocalFile {
    val header = byteArrayOf(-1, -40, -1, -64, 0, 17, 8, 1, -32, 2, -128, 3, 1, 34, 0, 2, 17, 1, 3, 17, 1)
    val file = File.createTempFile("fresence-unread-removal", ".jpg").apply { deleteOnExit() }
    file.writeBytes(header + Random(1).nextBytes(10_000))
    return LocalFile(file.path)
}

private suspend fun TestDevice.awaitPhoto(room: RoomId, id: MediaId, there: Boolean) {
    awaitModel(30.seconds) { m -> m.media.items[room].orEmpty().any { it.ref.id == id } == there }
}

private suspend fun TestDevice.onlyPhoto(room: RoomId): MediaId =
    awaitModel(30.seconds) { m -> m.media.items[room].orEmpty().size == 1 }.media.items.getValue(room).single().ref.id

private class Cast(val ann: TestDevice, val laptop: TestDevice, val bob: TestDevice, val rooms: List<RoomId>)

class OtherDeviceUnreadRemovalScenarioTest {
    private val wire = Wire()

    private suspend fun cast(): Cast {
        val ann = harness.device("Ann", wrapRoomService = wire::rooms, wrapStream = wire::stream).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val rooms = listOf("Den", "Home", "Work").map { ann.createRoom(it) }
        rooms.forEach { bob.joinAndWait(ann.invite(it, maxUses = 1, ttl = 1.days)) }
        ann.awaitModel(30.seconds) { m -> m.rooms.filter { it.id in rooms }.all { it.members.size == 2 } && m.pending.isEmpty() }
        val laptop = harness.device("Laptop")
        laptop.joinAccountOf(ann)
        laptop.awaitModel(30.seconds) { m -> m.rooms.map { it.id }.containsAll(rooms) }
        return Cast(ann, laptop, bob, rooms)
    }

    @Test
    fun aMoveOfAPostAnotherOwnDeviceDeletedDoesNotBringItBack() = scenario {
        val cast = cast()
        val (den, home, work) = cast.rooms
        cast.ann.post(photo(), MediaKind.KIND_PHOTO, setOf(den, home), 1.hours, notify = false)
        val post = cast.bob.onlyPhoto(home)
        listOf(den, home).forEach { cast.laptop.awaitPhoto(it, post, there = true) }
        cast.ann.awaitModel(30.seconds) { it.pending.isEmpty() }

        wire.deaf.set(true)
        harness.cutConnections()
        wire.unreadable += listOf(den, home)
        cast.laptop.deleteMedia(post)
        listOf(den, home).forEach { cast.bob.awaitPhoto(it, post, there = false) }
        val handed = ConcurrentHashMap.newKeySet<ByteString>()
        val watch = launch(Dispatchers.Unconfined) {
            cast.bob.core.elements.collect { rooms ->
                rooms[work].orEmpty().values.flatMap { it.values }.flatMap { it.values }.mapNotNullTo(handed) { it.photo?.media_id }
            }
        }
        cast.ann.setMediaRooms(post, setOf(work))
        wire.unreadable -= setOf(den, home)

        cast.ann.post(photo(), MediaKind.KIND_PHOTO, setOf(work), 1.hours, notify = false)
        cast.bob.awaitModel(30.seconds) { m -> m.media.items[work].orEmpty().any { it.ref.id != post } }
        watch.cancel()
        assertFalse(post.bytes in handed, "the room got a post another own device deleted")
    }

    @Test
    fun aRoomStillWaitingForAPostGetsItWhenTheLogThatShowsItIsReadLate() = scenario {
        val cast = cast()
        val (den, home, work) = cast.rooms
        wire.refusing += home
        cast.ann.post(photo(), MediaKind.KIND_PHOTO, setOf(den, home, work), 1.hours, notify = false)
        val post = cast.laptop.onlyPhoto(den)
        listOf(cast.laptop, cast.ann).forEach { it.awaitPhoto(work, post, there = true) }

        wire.unreadable += den
        cast.laptop.setMediaRooms(post, setOf(den))
        cast.ann.core.stores.outbox.state.awaitWhere(30.seconds, "the room the laptop took off", { "${it.media}" }) { box ->
            box.media.none { work.bytes in it.rooms }
        }
        wire.refusing -= home
        wire.unreadable -= den

        cast.bob.awaitPhoto(home, post, there = true)
    }

    @Test
    fun aRoomKeptInAMoveGetsThePhotoBackWhenAnotherOwnDeviceHadTakenItOutUnread() = scenario {
        val cast = cast()
        val (den, home, work) = cast.rooms
        cast.ann.post(photo(), MediaKind.KIND_PHOTO, setOf(den, home), 1.hours, notify = false)
        val post = cast.bob.onlyPhoto(home)
        listOf(den, home).forEach { cast.laptop.awaitPhoto(it, post, there = true) }
        cast.ann.awaitModel(30.seconds) { it.pending.isEmpty() }

        wire.deaf.set(true)
        harness.cutConnections()
        cast.laptop.setMediaRooms(post, setOf(den))
        cast.bob.awaitPhoto(home, post, there = false)
        cast.ann.setMediaRooms(post, setOf(den, home, work))
        cast.bob.awaitPhoto(work, post, there = true)
        wire.deaf.set(false)

        cast.bob.awaitPhoto(home, post, there = true)
        cast.ann.awaitModel(30.seconds) { it.pending.isEmpty() }
    }

    @Test
    fun aRoomLeftAloneByAMoveGetsThePhotoBackThoughTheWithdrawalIsReadLate() = scenario {
        val cast = cast()
        val (den, home) = cast.rooms
        cast.ann.post(photo(), MediaKind.KIND_PHOTO, setOf(den, home), 1.hours, notify = false)
        val post = cast.bob.onlyPhoto(home)
        listOf(den, home).forEach { cast.laptop.awaitPhoto(it, post, there = true) }
        cast.ann.awaitModel(30.seconds) { it.pending.isEmpty() }

        wire.deaf.set(true)
        harness.cutConnections()
        cast.laptop.setMediaRooms(post, setOf(den))
        cast.bob.awaitPhoto(home, post, there = false)
        cast.ann.setMediaRooms(post, setOf(home))

        cast.bob.awaitPhoto(home, post, there = true)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(quick = true, pace = pace, publishGap = 100.milliseconds)
    }
}
