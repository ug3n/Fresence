package app.fresence.client.rooms

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.media.UPLOADS_PATH
import app.fresence.client.runtime.PhotoEncoder
import app.fresence.client.scenario
import app.fresence.model.AccountId
import app.fresence.model.AppModel
import app.fresence.model.ClientError
import app.fresence.model.LocalFile
import app.fresence.model.MediaItem
import app.fresence.model.MediaKind
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.model.UploadStatus
import com.squareup.wire.GrpcCall
import fresence.rooms.v1.ListJoinRequestsRequest
import fresence.rooms.v1.ListJoinRequestsResponse
import fresence.rooms.v1.RequestJoinRequest
import fresence.rooms.v1.RequestJoinResponse
import fresence.rooms.v1.RoomServiceClient
import fresence.rooms.v1.SendMessageRequest
import fresence.rooms.v1.SendMessageResponse
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Response
import org.junit.ClassRule
import java.io.File
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds

private const val UPLOAD_OFFLINE = "info:media_upload_offline"
private val WAIT = 30.seconds

private fun photo(seed: Int): LocalFile {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, 1, 0xE0.toByte(), 2, 0x80.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    val file = File.createTempFile("fresence-left", ".jpg").apply { deleteOnExit() }
    file.writeBytes(head + Random(seed).nextBytes(10_000 * seed))
    return LocalFile(file.path)
}

private class Network : Interceptor {
    @Volatile
    var uploadsDown = false

    @Volatile
    var messagesDown = false

    @Volatile
    var joinAnswersLost = false

    @Volatile
    var lastAnswerHeld: CountDownLatch? = null
    val answerArrived = CountDownLatch(1)

    @Volatile
    private var joinRequestsHeld: CompletableDeferred<Unit>? = null

    fun holdJoinRequests() {
        joinRequestsHeld = CompletableDeferred()
    }

    fun releaseJoinRequests() {
        joinRequestsHeld?.complete(Unit)
    }

    fun media(client: OkHttpClient): OkHttpClient = client.newBuilder().addInterceptor(this).build()

    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        if (!request.url.encodedPath.startsWith(UPLOADS_PATH)) return chain.proceed(request)
        if (uploadsDown) throw IOException("held")
        val response = chain.proceed(request)
        lastAnswerHeld?.takeIf { request.method == "PATCH" }?.let {
            answerArrived.countDown()
            it.await(WAIT.inWholeSeconds, TimeUnit.SECONDS)
        }
        return response
    }

    fun rooms(client: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by client {
        override fun RequestJoin(): GrpcCall<RequestJoinRequest, RequestJoinResponse> {
            val call = client.RequestJoin()
            return object : GrpcCall<RequestJoinRequest, RequestJoinResponse> by call {
                override suspend fun execute(request: RequestJoinRequest): RequestJoinResponse {
                    if (joinAnswersLost) call.execute(request).also { throw IOException("held") }
                    return call.execute(request)
                }
            }
        }

        override fun ListJoinRequests(): GrpcCall<ListJoinRequestsRequest, ListJoinRequestsResponse> {
            val call = client.ListJoinRequests()
            return object : GrpcCall<ListJoinRequestsRequest, ListJoinRequestsResponse> by call {
                override suspend fun execute(request: ListJoinRequestsRequest): ListJoinRequestsResponse {
                    joinRequestsHeld?.await()
                    return call.execute(request)
                }
            }
        }

        override fun SendMessage(): GrpcCall<SendMessageRequest, SendMessageResponse> {
            val call = client.SendMessage()
            return object : GrpcCall<SendMessageRequest, SendMessageResponse> by call {
                override suspend fun execute(request: SendMessageRequest): SendMessageResponse {
                    if (messagesDown) throw IOException("held")
                    return call.execute(request)
                }
            }
        }
    }
}

private fun leftPostScenario(block: suspend CoroutineScope.() -> Unit) = scenario {
    try {
        block()
    } finally {
        RoomsLeftPostScenarioTest.harness.stopDevices()
    }
}

private suspend fun NextHarness.person(name: String, network: Network = Network(), photos: PhotoEncoder? = null): TestDevice =
    device(name, wrapMediaHttp = network::media, wrapRoomService = network::rooms, photos = photos).also { it.createAccount(name) }

private fun NextHarness.restarted(device: TestDevice, network: Network): TestDevice =
    device(device.name, home = device.home, wrapMediaHttp = network::media, wrapRoomService = network::rooms)

private fun AppModel.items(room: RoomId): List<MediaItem> = media.items[room].orEmpty()

private fun AppModel.failures(): List<ClientError?> = media.uploads.map { (it.status as? UploadStatus.Failed)?.error }

private suspend fun TestDevice.account(): AccountId = checkNotNull(awaitModel { it.me != null }.me).account

private suspend fun TestDevice.asks(host: TestDevice, room: RoomId) = asksWith(host.invite(room, 1, 1.days), room)

private suspend fun TestDevice.asksWith(link: String, room: RoomId) {
    join(link)
    awaitModel("$name asked to join", WAIT) { m -> m.rooms.any { it.id == room } }
}

private suspend fun TestDevice.asksUnanswered(link: String, room: RoomId, hostNetwork: Network) {
    hostNetwork.holdJoinRequests()
    asksWith(link, room)
}

private suspend fun TestDevice.letIn(host: TestDevice, room: RoomId) {
    host.core.rooms.refresh()
    core.rooms.refresh()
    awaitModel("$name is in the room", WAIT) { m -> m.rooms.any { it.id == room && !it.joining && it.broken == null } }
    host.core.rooms.refresh()
}

private suspend fun TestDevice.joins(host: TestDevice, room: RoomId) {
    asks(host, room)
    letIn(host, room)
}

private suspend fun TestDevice.seesItIsGone(room: RoomId) {
    core.rooms.refresh()
    awaitModel("$name sees the room gone", WAIT) { m -> m.rooms.none { it.id == room } }
}

private suspend fun TestDevice.kicks(guest: TestDevice, room: RoomId) {
    kick(room, guest.account())
    guest.seesItIsGone(room)
}

private suspend fun TestDevice.postWaiting(rooms: Set<RoomId>): UploadId {
    val attempts = log.events.count { it == UPLOAD_OFFLINE }
    // Not the model: it shows a join the server has not answered as a queued row, without a room.
    val joining = core.rooms.state.value.rooms.any { (id, entry) -> id in rooms && entry.joining }
    val id = post(photo(1), MediaKind.KIND_PHOTO, rooms, 1.hours, false)
    if (!joining) log.awaitCount(attempts + 1, UPLOAD_OFFLINE)
    awaitModel("$name's photo waits", WAIT) { m -> m.media.uploads.map { it.status } == listOf(UploadStatus.Queued) }
    return id
}

private suspend fun TestDevice.sees(room: RoomId, count: Int): List<MediaItem> {
    core.rooms.refresh()
    return awaitModel("$name sees $count photos", WAIT) { it.items(room).size >= count }.items(room)
}

private fun AppModel.sizes(room: RoomId): List<Long?> = items(room).map { item -> media.files[item.ref.id]?.let { File(it).length() } }

private suspend fun TestDevice.seesOnly(room: RoomId, photo: LocalFile, message: String) {
    core.rooms.refresh()
    val size: Long? = File(photo.path).length()
    val model = awaitModel("$name sees the new photo", WAIT) { size in it.sizes(room) }
    assertEquals(listOf(size), model.sizes(room), message)
}

// Uploads go out oldest first, so the old photo would be in the room by the time the next one is.
private suspend fun TestDevice.postsAgainAndOnlyThatArrives(friend: TestDevice, room: RoomId) {
    val photo = photo(2)
    val next = post(photo, MediaKind.KIND_PHOTO, setOf(room), 1.hours, false)
    awaitModel("$name's next photo is up", WAIT) { m -> m.media.uploads.none { it.id == next } }
    seesOnly(room, photo, "$name posted the old photo by itself")
    friend.seesOnly(room, photo, "${friend.name} got the old photo")
}

private suspend fun NextHarness.breaks(room: RoomId, host: TestDevice) {
    repeat(3) { host.setRoomName(room, "Name $it") }
    expireLog(room.bytes.toByteArray(), keepLast = 1)
}

private suspend fun TestDevice.seesItIsBroken(room: RoomId) {
    core.rooms.refresh()
    awaitModel("$name sees the room broken", WAIT) { m -> m.rooms.any { it.id == room && it.broken != null } }
}

class RoomsLeftPostScenarioTest {
    @Test
    fun aPhotoWaitingWhenItsAuthorWasRemovedIsNotPostedAfterARestartAndAReinvite() = leftPostScenario {
        val network = Network()
        val mal = harness.person("Mal")
        val vic = harness.person("Vic", network)
        val room = mal.createRoom("Dinner")
        vic.joins(mal, room)
        network.uploadsDown = true
        vic.postWaiting(setOf(room))
        mal.kicks(vic, room)
        vic.stop()

        val back = harness.restarted(vic, network)
        back.joins(mal, room)
        network.uploadsDown = false

        back.postsAgainAndOnlyThatArrives(mal, room)
    }

    @Test
    fun aPhotoWaitingWhenItsAuthorLeftIsNotSentBeforeTheLeaveIsTakenOrAfterAReinvite() = leftPostScenario {
        val network = Network()
        val mal = harness.person("Mal")
        val vic = harness.person("Vic", network)
        val room = mal.createRoom("Dinner")
        val office = mal.createRoom("Office")
        vic.joins(mal, room)
        vic.joins(mal, office)
        network.uploadsDown = true
        val old = vic.postWaiting(setOf(room))

        vic.leave(room)
        network.uploadsDown = false
        val next = vic.post(photo(2), MediaKind.KIND_PHOTO, setOf(office), 1.hours, false)
        val model = vic.awaitModel("Vic's next photo is up", WAIT) { m -> m.media.uploads.none { it.id == next } }

        assertEquals(listOf(old), model.media.uploads.map { it.id }, "the photo went to the room its author left")
        mal.core.rooms.refresh()
        vic.seesItIsGone(room)
        vic.joins(mal, room)

        vic.postsAgainAndOnlyThatArrives(mal, room)
    }

    @Test
    fun aPhotoWaitingWhenItsAuthorCalledOffTheJoinIsNotPostedAfterANewOne() = leftPostScenario {
        val network = Network()
        val hostNetwork = Network()
        val mal = harness.person("Mal", hostNetwork)
        val vic = harness.person("Vic", network)
        val room = mal.createRoom("Dinner")
        vic.asksUnanswered(mal.invite(room, 1, 1.days), room, hostNetwork)
        network.uploadsDown = true
        vic.postWaiting(setOf(room))

        vic.leave(room)
        hostNetwork.releaseJoinRequests()
        vic.joins(mal, room)
        network.uploadsDown = false

        vic.postsAgainAndOnlyThatArrives(mal, room)
    }

    @Test
    fun aPhotoWaitingWhenItsAuthorCancelledAnUnansweredJoinIsNotPostedAfterANewOne() = leftPostScenario {
        val network = Network()
        val mal = harness.person("Mal")
        val vic = harness.person("Vic", network)
        val room = mal.createRoom("Dinner")
        val link = mal.invite(room, 1, 1.days)
        val again = mal.invite(room, 1, 1.days)
        mal.stop()
        vic.join(link)
        vic.awaitModel("Vic asked to join", WAIT) { m -> m.rooms.any { it.id == room } }
        network.uploadsDown = true
        vic.postWaiting(setOf(room))

        network.joinAnswersLost = true
        vic.join(again)
        vic.cancelJoin(again)
        vic.awaitModel("Vic's photo is shown as not sent", WAIT) { it.failures() == listOf(ClientError.NotFound(RoomReason.NOT_FOUND)) }
        network.joinAnswersLost = false
        val back = harness.restarted(mal, Network())
        vic.joins(back, room)
        network.uploadsDown = false

        vic.postsAgainAndOnlyThatArrives(back, room)
    }

    @Test
    fun aPhotoWaitingForAJoinCancelledOverACalledOffMembershipIsNotPostedAfterANewOne() = leftPostScenario {
        val network = Network()
        val mal = harness.person("Mal")
        val vic = harness.person("Vic", network)
        val room = mal.createRoom("Dinner")
        val link = mal.invite(room, 1, 1.days)
        val again = mal.invite(room, 1, 1.days)
        vic.join(link)
        vic.awaitModel("Vic asked to join", WAIT) { m -> m.rooms.any { it.id == room } }
        vic.leave(room)
        mal.core.rooms.refresh()
        mal.stop()
        vic.core.rooms.refresh()

        network.joinAnswersLost = true
        vic.join(again)
        network.uploadsDown = true
        vic.postWaiting(setOf(room))
        vic.cancelJoin(again)
        vic.awaitModel("Vic's photo is shown as not sent", WAIT) { it.failures() == listOf(ClientError.NotFound(RoomReason.NOT_FOUND)) }
        network.joinAnswersLost = false
        val back = harness.restarted(mal, Network())
        vic.joins(back, room)
        network.uploadsDown = false

        vic.postsAgainAndOnlyThatArrives(back, room)
    }

    @Test
    fun aPhotoWaitingForAJoinThatWasRefusedIsNotPostedAfterANewOne() = leftPostScenario {
        val network = Network()
        val hostNetwork = Network()
        val mal = harness.person("Mal", hostNetwork)
        val vic = harness.person("Vic", network)
        val room = mal.createRoom("Dinner")
        vic.joins(mal, room)
        val stale = mal.invite(room, 1, 1.days)
        mal.kicks(vic, room)
        vic.asksUnanswered(stale, room, hostNetwork)
        network.uploadsDown = true
        vic.postWaiting(setOf(room))

        hostNetwork.releaseJoinRequests()
        mal.core.rooms.refresh()
        vic.core.rooms.refresh()
        vic.awaitModel("Vic is refused", WAIT) { m -> m.rooms.any { it.id == room && it.refused } }
        vic.post(photo(3), MediaKind.KIND_PHOTO, setOf(room), 1.hours, false)
        vic.joins(mal, room)
        network.uploadsDown = false

        vic.postsAgainAndOnlyThatArrives(mal, room)
    }

    @Test
    fun aPhotoUploadedButNotYetInTheRoomIsNotPostedAfterARemovalAndAReinvite() = leftPostScenario {
        val network = Network()
        val mal = harness.person("Mal")
        val vic = harness.person("Vic", network)
        val room = mal.createRoom("Dinner")
        vic.joins(mal, room)
        network.messagesDown = true
        vic.post(photo(1), MediaKind.KIND_PHOTO, setOf(room), 1.hours, false)
        vic.awaitModel("Vic's photo is uploaded", WAIT) { m -> m.media.uploads.isEmpty() && m.items(room).size == 1 }

        mal.kicks(vic, room)
        vic.awaitModel("Vic's photo is shown as not sent", WAIT) { it.failures() == listOf(ClientError.NotFound(RoomReason.NOT_FOUND)) }
        vic.joins(mal, room)
        network.messagesDown = false

        vic.postsAgainAndOnlyThatArrives(mal, room)
        mal.kicks(vic, room)
        assertEquals(1, vic.awaitModel { true }.media.uploads.size, "a photo the room had is not shown as not sent")
    }

    @Test
    fun aPhotoWhoseUploadEndsAfterItsAuthorWasRemovedIsNotPostedAfterAReinvite() = leftPostScenario {
        val network = Network()
        val mal = harness.person("Mal")
        val vic = harness.person("Vic", network)
        val room = mal.createRoom("Dinner")
        vic.joins(mal, room)
        val answer = CountDownLatch(1)
        network.lastAnswerHeld = answer
        val old = vic.post(photo(1), MediaKind.KIND_PHOTO, setOf(room), 1.hours, false)
        check(network.answerArrived.await(WAIT.inWholeSeconds, TimeUnit.SECONDS)) { "the upload never reached its last part" }

        mal.kicks(vic, room)
        network.lastAnswerHeld = null
        answer.countDown()
        vic.awaitModel("Vic's photo has no room left", WAIT) { it.failures() == listOf(ClientError.NotFound(RoomReason.NOT_FOUND)) }
        vic.joins(mal, room)
        vic.postsAgainAndOnlyThatArrives(mal, room)

        assertEquals(listOf(old), vic.awaitModel { true }.media.uploads.map { it.id })
    }

    @Test
    fun aPhotoStillBeingEncodedWhenItsAuthorLeftOrWasRemovedIsNotAddressedThereEvenAfterAReinvite() = leftPostScenario {
        val network = Network()
        val encoding = CountDownLatch(1)
        val removed = CountDownLatch(1)
        val mal = harness.person("Mal")
        val vic = harness.person("Vic", network) { image, _, _, _, _ ->
            encoding.countDown()
            removed.await(WAIT.inWholeSeconds, TimeUnit.SECONDS)
            image
        }
        val room = mal.createRoom("Dinner")
        val office = mal.createRoom("Office")
        vic.joins(mal, room)
        vic.joins(mal, office)
        val posting = async(Dispatchers.Default) { vic.post(photo(1), MediaKind.KIND_PHOTO, setOf(room, office), 1.hours, false) }
        check(encoding.await(WAIT.inWholeSeconds, TimeUnit.SECONDS)) { "the photo never reached the encoder" }

        vic.leave(room)
        mal.core.rooms.refresh()
        vic.seesItIsGone(room)
        mal.kicks(vic, office)
        network.uploadsDown = true
        vic.joins(mal, room)
        removed.countDown()
        posting.await()
        network.uploadsDown = false

        vic.postsAgainAndOnlyThatArrives(mal, room)
        assertEquals(listOf(emptySet<RoomId>()), vic.awaitModel { true }.media.uploads.map { it.rooms })
    }

    @Test
    fun aPhotoPostedOnlineToARoomStillBeingJoinedWaitsAndIsSentOnceLetIn() = leftPostScenario {
        val hostNetwork = Network()
        val mal = harness.person("Mal", hostNetwork)
        val vic = harness.person("Vic")
        val home = vic.createRoom("Home")
        val room = mal.createRoom("Dinner")
        vic.asksUnanswered(mal.invite(room, 1, 1.days), room, hostNetwork)

        val early = vic.post(photo(1), MediaKind.KIND_PHOTO, setOf(room), 1.hours, false)
        val next = vic.post(photo(2), MediaKind.KIND_PHOTO, setOf(home), 1.hours, false)
        val passed = vic.awaitModel("Vic's photo at home is up", WAIT) { m -> m.media.uploads.none { it.id == next } }

        assertEquals(listOf(early to UploadStatus.Queued), passed.media.uploads.map { it.id to it.status })

        hostNetwork.releaseJoinRequests()
        vic.letIn(mal, room)

        mal.sees(room, 1)
    }

    @Test
    fun aPhotoWaitingInARoomStillBeingJoinedOrAcrossARestartIsStillPosted() = leftPostScenario {
        val network = Network()
        val hostNetwork = Network()
        val mal = harness.person("Mal", hostNetwork)
        val vic = harness.person("Vic", network)
        val room = mal.createRoom("Dinner")
        vic.asksUnanswered(mal.invite(room, 1, 1.days), room, hostNetwork)
        network.uploadsDown = true
        vic.postWaiting(setOf(room))

        hostNetwork.releaseJoinRequests()
        vic.letIn(mal, room)
        network.uploadsDown = false
        mal.sees(room, 1)
        network.uploadsDown = true
        vic.postWaiting(setOf(room))
        vic.stop()

        val back = harness.restarted(vic, network)
        back.core.rooms.refresh()
        network.uploadsDown = false

        mal.sees(room, 2)
    }

    @Test
    fun aPhotoForTwoRoomsStillReachesTheOneItsAuthorWasNotRemovedFrom() = leftPostScenario {
        val network = Network()
        val mal = harness.person("Mal")
        val vic = harness.person("Vic", network)
        val room = mal.createRoom("Dinner")
        val office = mal.createRoom("Office")
        vic.joins(mal, room)
        vic.joins(mal, office)
        network.uploadsDown = true
        vic.postWaiting(setOf(room, office))

        mal.kicks(vic, room)
        network.uploadsDown = false
        mal.sees(office, 1)
        vic.joins(mal, room)

        vic.postsAgainAndOnlyThatArrives(mal, room)
    }

    @Test
    fun aPhotoWaitingInABrokenRoomIsStillPostedOnceTheRoomIsEnteredAgain() = leftPostScenario {
        val network = Network()
        val mal = harness.person("Mal")
        val vic = harness.person("Vic", network)
        val room = mal.createRoom("Dinner")
        vic.joins(mal, room)
        network.uploadsDown = true
        vic.postWaiting(setOf(room))
        vic.stop()
        harness.breaks(room, mal)
        val back = harness.restarted(vic, network)
        back.seesItIsBroken(room)

        back.joins(mal, room)
        network.uploadsDown = false

        mal.sees(room, 1)
    }

    @Test
    fun aPhotoWaitingInABrokenRoomIsNotPostedOnceItsRemovedAuthorComesBack() = leftPostScenario {
        val network = Network()
        val mal = harness.person("Mal")
        val vic = harness.person("Vic", network)
        val room = mal.createRoom("Dinner")
        vic.joins(mal, room)
        network.uploadsDown = true
        vic.postWaiting(setOf(room))
        vic.stop()
        harness.breaks(room, mal)
        val back = harness.restarted(vic, network)
        back.seesItIsBroken(room)
        mal.kick(room, back.account())

        back.joins(mal, room)
        network.uploadsDown = false

        back.postsAgainAndOnlyThatArrives(mal, room)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace())
    }
}
