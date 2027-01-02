package app.fresence.client.media

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.model.AccountId
import app.fresence.model.FeedEntry
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.model.UploadId
import app.fresence.model.toInstant
import com.squareup.wire.GrpcCall
import com.squareup.wire.GrpcStreamingCall
import fresence.content.v1.Answer
import fresence.content.v1.Ink
import fresence.content.v1.Note
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.delivery.v1.DeliveryServiceClient
import fresence.delivery.v1.SubscribeRequest
import fresence.delivery.v1.SubscribeResponse
import fresence.local.v1.Outbox
import fresence.media.v1.DeleteMediaRequest
import fresence.media.v1.DeleteMediaResponse
import fresence.media.v1.MediaServiceClient
import fresence.rooms.v1.GetLogRequest
import fresence.rooms.v1.GetLogResponse
import fresence.rooms.v1.RoomServiceClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.SendChannel
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

internal val STICKER_ID = "0123456789abcdef".encodeUtf8()
internal val OTHER_STICKER_ID = "fedcba9876543210".encodeUtf8()

internal suspend fun TestDevice.shared(friend: TestDevice): RoomId {
    val room = createRoom("Home")
    friend.joinAndWait(invite(room, 1, 1.days))
    awaitModel { m -> m.rooms.firstOrNull { it.id == room }?.members.orEmpty().size == 2 }
    return room
}

internal fun TestDevice.account(): AccountId = checkNotNull(model.value.me).account

internal fun TestDevice.noteFor(friend: TestDevice, room: RoomId, id: ByteString = STICKER_ID): Note {
    val target = friend.account()
    val member = core.rooms.state.value.rooms.getValue(room).policy?.members?.firstOrNull { it.account == target.bytes }
    val item = StickerItem(ink = Ink.INK_BLACK, text = StickerText("show me", 100, 400, 150))
    return Note(
        target = target.bytes,
        sticker = Sticker(id = id, paper = Paper.PAPER_YELLOW, items = listOf(item)),
        target_since_epoch = assertNotNull(member).sinceEpoch,
    )
}

internal suspend fun TestDevice.awaitEntry(room: RoomId, wanted: (FeedEntry) -> Boolean): FeedEntry {
    fun List<FeedEntry>.found() = firstOrNull { !it.pending && wanted(it) }
    return checkNotNull(awaitModel(30.seconds) { it.feed[room].orEmpty().found() != null }.feed[room].orEmpty().found())
}

internal suspend fun TestDevice.asked(friend: TestDevice, room: RoomId): FeedEntry {
    core.media.askForPhoto(exchangePhoto(), room, noteFor(friend, room))
    return friend.awaitEntry(room) { it.content.note != null }
}

internal fun FeedEntry.senderPhoto(): ByteString = checkNotNull(content.note?.exchange?.photo).media_id

internal fun FeedEntry.answerPhoto(): ByteString = checkNotNull(content.answer?.photo?.photo).media_id

internal suspend fun TestDevice.answers(room: RoomId, note: FeedEntry): UploadId = core.media.answerWithPhoto(
    exchangePhoto(),
    room,
    Answer(author = note.author.bytes, sticker = note.slot),
    MediaId(note.senderPhoto()),
    checkNotNull(note.content.note?.ends_at).toInstant(),
)

internal suspend fun TestDevice.sendsThroughTheRoomTo(other: TestDevice, room: RoomId) {
    val item = StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 100, 400, 150))
    val stuck = core.stick(room, other.account(), Sticker(paper = Paper.PAPER_PINK, items = listOf(item)))
    other.awaitEntry(room) { it.slot == stuck.id }
}

internal fun NextHarness.awaitOutbox(device: TestDevice, what: String, done: (Outbox) -> Boolean): Outbox =
    awaitOutside(what, 15.seconds, { device.core.stores.outbox.state.value }, done)

internal fun NextHarness.awaitNothingQueued(device: TestDevice): Outbox =
    awaitOutbox(device, "an empty outbox") { it.writes.isEmpty() && it.exchanges.isEmpty() && it.media_ops.isEmpty() }

internal fun exchangePhoto(): LocalFile {
    val head = byteArrayOf(
        0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, 1, 0xE0.toByte(), 2, 0x80.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
    )
    val file = File.createTempFile("fresence-exchange", ".jpg").apply { deleteOnExit() }
    file.writeBytes(head + ByteArray(20_000))
    return LocalFile(file.path)
}

internal fun MediaServiceClient.recordingDeletes(deleted: MutableStateFlow<List<ByteString>>): MediaServiceClient {
    val real = this
    return object : MediaServiceClient by real {
        override fun DeleteMedia(): GrpcCall<DeleteMediaRequest, DeleteMediaResponse> {
            val call = real.DeleteMedia()
            return object : GrpcCall<DeleteMediaRequest, DeleteMediaResponse> by call {
                override suspend fun execute(request: DeleteMediaRequest): DeleteMediaResponse {
                    deleted.update { it + request.media_id }
                    return call.execute(request)
                }
            }
        }
    }
}

internal class MediaLink {
    val down = MutableStateFlow(false)
    private val methods = MutableStateFlow(emptyList<String>())

    fun created(): List<String> = methods.value.filter { it == "POST" }

    fun wrap(http: OkHttpClient): OkHttpClient = http.newBuilder().addInterceptor { chain ->
        if (down.value) throw IOException("the media link is down")
        methods.update { it + chain.request().method }
        chain.proceed(chain.request())
    }.build()
}

// The reply to the finished upload is lost, and by the retry the server has forgotten the upload.
internal class ForgettingServer(private val harness: NextHarness) {
    val forgetNext = AtomicBoolean()
    val created = MutableStateFlow(0)

    fun wrap(http: OkHttpClient): OkHttpClient = http.newBuilder().addInterceptor { chain ->
        val method = chain.request().method
        if (method == "POST") created.update { it + 1 }
        val answer = chain.proceed(chain.request())
        if (method == "PATCH" && forgetNext.compareAndSet(true, false)) {
            answer.close()
            harness.sql("DELETE FROM media.uploads")
            throw IOException("the reply is lost")
        }
        answer
    }.build()
}

// A held notice does not keep an entry from a device: a read begun earlier may reach the server after the entry landed.
internal class FrozenLog {
    private class Frozen(val room: RoomId, val head: Long)

    private val frozen = MutableStateFlow<Frozen?>(null)

    fun freeze(room: RoomId, head: Long) {
        frozen.value = Frozen(room, head)
    }

    fun thaw() {
        frozen.value = null
    }

    fun wrap(real: RoomServiceClient): RoomServiceClient = object : RoomServiceClient by real {
        override fun GetLog(): GrpcCall<GetLogRequest, GetLogResponse> {
            val call = real.GetLog()
            return object : GrpcCall<GetLogRequest, GetLogResponse> by call {
                override suspend fun execute(request: GetLogRequest): GetLogResponse {
                    val page = call.execute(request)
                    val head = frozen.value?.takeIf { it.room.bytes == request.group_id }?.head ?: return page
                    return page.copy(entries = page.entries.filter { it.seq <= head }, head_seq = minOf(page.head_seq, head))
                }
            }
        }
    }
}

internal class HeldNotices {
    val held = MutableStateFlow(false)

    fun wrap(real: DeliveryServiceClient): DeliveryServiceClient = object : DeliveryServiceClient by real {
        override fun Subscribe(): GrpcStreamingCall<SubscribeRequest, SubscribeResponse> {
            val call = real.Subscribe()
            return object : GrpcStreamingCall<SubscribeRequest, SubscribeResponse> by call {
                override fun executeIn(scope: CoroutineScope): Pair<SendChannel<SubscribeRequest>, ReceiveChannel<SubscribeResponse>> {
                    val (requests, answers) = call.executeIn(scope)
                    return requests to scope.produce {
                        for (answer in answers) {
                            held.first { !it }
                            send(answer)
                        }
                    }
                }
            }
        }
    }
}
