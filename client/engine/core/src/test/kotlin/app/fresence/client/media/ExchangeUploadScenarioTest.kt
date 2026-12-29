package app.fresence.client.media

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.joinAndWait
import app.fresence.client.scenario
import app.fresence.client.store.UPLOAD_DIR
import app.fresence.model.AccountId
import app.fresence.model.FeedEntry
import app.fresence.model.LocalFile
import app.fresence.model.MediaId
import app.fresence.model.RoomId
import app.fresence.model.StickerId
import app.fresence.model.toInstant
import app.fresence.model.toWire
import com.squareup.wire.GrpcCall
import fresence.content.v1.Answer
import fresence.content.v1.Content
import fresence.content.v1.Ink
import fresence.content.v1.Note
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.local.v1.Outbox
import fresence.media.v1.DeleteMediaRequest
import fresence.media.v1.DeleteMediaResponse
import fresence.media.v1.GetMediaRequest
import fresence.media.v1.GetMediaResponse
import fresence.media.v1.MediaServiceClient
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import org.junit.ClassRule
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection.HTTP_NOT_FOUND
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds

private val STICKER_ID = "0123456789abcdef".encodeUtf8()
private val OTHER_STICKER_ID = "fedcba9876543210".encodeUtf8()

class ExchangeUploadScenarioTest {
    @Test
    fun aPhotoAskedForOfflineIsSentAfterARestartAndAnswered() = scenario {
        val (ann, bob) = harness.people("Ann", "Bob")
        val room = ann.shared(bob)
        harness.setOffline(true)
        ann.core.media.askForPhoto(photo(), room, ann.noteFor(bob, room))
        ann.stop()
        harness.setOffline(false)

        val again = harness.device("Ann", home = ann.home)

        val note = bob.awaitEntry(room) { it.content.note != null }
        val asked = checkNotNull(note.content.note)
        val opens = checkNotNull(asked.exchange?.photo)
        val answer = Answer(author = note.author.bytes, sticker = note.slot)
        bob.core.media.answerWithPhoto(photo(), room, answer, MediaId(opens.media_id), checkNotNull(asked.ends_at).toInstant())
        val answered = again.awaitEntry(room) { it.content.answer != null }

        assertEquals(asked.ends_at, answered.content.answer?.photo?.photo?.expires_at)
        assertEquals(asked.sticker?.made_at, opens.posted_at)
        again.awaitOutbox("the exchange gone from the outbox") { it.exchanges.isEmpty() && it.writes.isEmpty() }
    }

    @Test
    fun aLostReplyToTheLastChunkWritesTheNoteOnce() = scenario {
        val lost = MutableStateFlow(0)
        val ann = harness.device("Ann", wrapMediaHttp = { media ->
            media.newBuilder().addInterceptor { chain ->
                val answer = chain.proceed(chain.request())
                if (chain.request().method == "PATCH" && lost.value == 0) {
                    answer.close()
                    lost.value++
                    throw IOException("the answer is lost")
                }
                answer
            }.build()
        }).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val room = ann.shared(bob)

        ann.core.media.askForPhoto(photo(), room, ann.noteFor(bob, room))

        val note = bob.awaitEntry(room) { it.content.note != null }
        ann.awaitOutbox("the exchange gone from the outbox") { it.exchanges.isEmpty() && it.writes.isEmpty() }
        assertEquals(1, lost.value)
        assertEquals(note.firstSeq, note.seq)
        assertEquals(1, ann.model.value.feed[room].orEmpty().count { it.content.note != null })
    }

    @Test
    fun aServerThatNamesNoKeysOrRefusesTheAuthorGetsNoPhotoAndIsAskedOnce() = scenario {
        val methods = MutableStateFlow(emptyList<String>())
        val outsider = MutableStateFlow(false)
        val ann = harness.device("Ann", wrapMediaHttp = { media ->
            media.newBuilder().addInterceptor { chain ->
                methods.update { it + chain.request().method }
                val answer = chain.proceed(chain.request().asReadByAnOlderServer())
                if (outsider.value) answer.asNotMember() else answer
            }.build()
        }).also { it.createAccount("Ann") }
        val room = ann.createRoom("Home")

        val first = ann.core.media.askForPhoto(photo(), room, ann.noteFor(ann, room))

        val refused = ann.awaitOutbox("the refused exchange") { it.exchanges.singleOrNull()?.refused != null }.exchanges.single()
        assertEquals(REASON_EXCHANGE_UNSUPPORTED, refused.refused?.reason)
        assertEquals(listOf("POST", "DELETE"), methods.value)
        assertEquals("" to ByteString.EMPTY, refused.upload?.let { it.location to it.media_id })
        assertEquals(emptyList(), ann.core.stores.outbox.state.value.writes)

        outsider.value = true
        val second = ann.core.media.askForPhoto(photo(), room, ann.noteFor(ann, room, OTHER_STICKER_ID))
        val both = ann.awaitOutbox("both refused") { box -> box.exchanges.size == 2 && box.exchanges.all { it.refused != null } }
        assertEquals("media_not_member", both.exchanges.last().refused?.reason)
        assertEquals(listOf("POST", "DELETE", "POST"), methods.value)

        ann.core.media.cancel(first, orDelete = false)
        ann.core.media.cancel(second, orDelete = false)
        assertEquals(emptyList(), ann.core.stores.outbox.state.value.exchanges)
        assertEquals(emptyList(), File(ann.home.dir, UPLOAD_DIR).list().orEmpty().toList())
    }

    @Test
    fun aClosedPhotoIsNeverAskedForAndAnOpenedOneIsKeptUntilTheExchangeEnds() = scenario {
        val (annAsked, bobAsked) = List(2) { MutableStateFlow(emptyList<ByteString>()) }
        val ann = harness.device("Ann", wrapMediaService = { it.recording(annAsked) }).also { it.createAccount("Ann") }
        val bob = harness.device("Bob", wrapMediaService = { it.recording(bobAsked) }).also { it.createAccount("Bob") }
        val room = ann.shared(bob)
        harness.setOffline(true)
        ann.core.media.askForPhoto(photo(), room, ann.noteFor(bob, room))
        ann.awaitModel { m ->
            val waiting = m.feed[room].orEmpty().singleOrNull { it.pending }?.content?.note?.exchange?.photo
            waiting != null && MediaId(waiting.media_id) in m.media.files
        }
        harness.setOffline(false)

        val note = bob.awaitEntry(room) { it.content.note != null }
        val asked = checkNotNull(note.content.note)
        val senders = MediaId(checkNotNull(asked.exchange?.photo).media_id)
        ann.awaitModel { it.media.files.keys == setOf(senders) }
        val answer = Answer(author = note.author.bytes, sticker = note.slot)
        bob.core.media.answerWithPhoto(photo(), room, answer, senders, checkNotNull(asked.ends_at).toInstant())
        val friends = MediaId(checkNotNull(ann.awaitEntry(room) { it.content.answer != null }.content.answer?.photo?.photo).media_id)
        val both = setOf(senders, friends)
        ann.awaitModel { it.media.files.keys == both }
        bob.awaitModel { it.media.files.keys == both }
        assertEquals(listOf(friends.bytes) to listOf(senders.bytes), annAsked.value to bobAsked.value)
        assertEquals(emptyList(), bob.model.value.media.items.values.flatten())

        bob.stop()
        harness.setOffline(true)
        val cold = harness.device("Bob", home = bob.home)
        cold.awaitModel { it.media.files.keys == both }
        harness.setOffline(false)

        val ends = ann.core.serverClock.now() + 2.seconds
        ann.core.feed.put(room, Content(note = asked.copy(ends_at = ends.toWire())))
        for (device in listOf(ann, cold)) {
            device.awaitModel(30.seconds) { it.media.files.isEmpty() }
            assertEquals(emptyList(), device.home.mediaDir.list().orEmpty().toList())
        }
    }

    @Test
    fun aPeeledExchangeLeavesTheServerFromBothSides() = scenario {
        val (annDeleted, bobDeleted) = List(2) { MutableStateFlow(emptyList<ByteString>()) }
        val ann = harness.device("Ann", wrapMediaService = { it.recordingDeletes(annDeleted) }).also { it.createAccount("Ann") }
        val bob = harness.device("Bob", wrapMediaService = { it.recordingDeletes(bobDeleted) }).also { it.createAccount("Bob") }
        val room = ann.shared(bob)
        ann.core.media.askForPhoto(photo(), room, ann.noteFor(bob, room))
        val note = bob.awaitEntry(room) { it.content.note != null }
        val asked = checkNotNull(note.content.note)
        val senders = checkNotNull(asked.exchange?.photo).media_id
        val answer = Answer(author = note.author.bytes, sticker = note.slot)
        bob.core.media.answerWithPhoto(photo(), room, answer, MediaId(senders), checkNotNull(asked.ends_at).toInstant())
        val friends = checkNotNull(ann.awaitEntry(room) { it.content.answer != null }.content.answer?.photo?.photo).media_id

        bob.core.peel(room, StickerId(note.slot))

        for (device in listOf(ann, bob)) {
            device.awaitModel(30.seconds) { m -> m.feed[room].orEmpty().none { it.content.note != null || it.content.answer != null } }
            device.awaitOutbox("the removals sent") { it.media_ops.isEmpty() && it.writes.isEmpty() }
        }
        assertEquals(listOf(senders) to listOf(friends), annDeleted.value to bobDeleted.value)
    }

    @Test
    fun aNoteTornBeforeItsPhotoLeftIsNeverPublished() = scenario {
        val deleted = MutableStateFlow(emptyList<ByteString>())
        val ann = harness.device("Ann", wrapMediaService = { it.recordingDeletes(deleted) }).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val room = ann.shared(bob)
        harness.setOffline(true)
        ann.core.media.askForPhoto(photo(), room, ann.noteFor(bob, room))
        ann.awaitModel { m -> m.feed[room].orEmpty().any { it.pending && it.content.note != null } }

        ann.core.tear(room, checkNotNull(bob.model.value.me).account, StickerId(STICKER_ID))

        assertEquals(emptyList(), ann.core.stores.outbox.state.value.exchanges)
        assertEquals(emptyList(), ann.core.stores.outbox.state.value.media_ops)
        harness.setOffline(false)
        ann.core.media.askForPhoto(photo(), room, ann.noteFor(bob, room, OTHER_STICKER_ID))
        bob.awaitEntry(room) { it.slot == OTHER_STICKER_ID }
        assertEquals(listOf(OTHER_STICKER_ID), bob.model.value.feed[room].orEmpty().filter { it.content.note != null }.map { it.slot })
        assertEquals(emptyList(), deleted.value)
    }

    @Test
    fun theSenderDropsThePhotoOfAFriendWhoLeft() = scenario {
        val deleted = MutableStateFlow(emptyList<ByteString>())
        val ann = harness.device("Ann", wrapMediaService = { it.recordingDeletes(deleted) }).also { it.createAccount("Ann") }
        val bob = harness.device("Bob").also { it.createAccount("Bob") }
        val room = ann.shared(bob)
        ann.core.media.askForPhoto(photo(), room, ann.noteFor(bob, room))
        val senders = checkNotNull(bob.awaitEntry(room) { it.content.note != null }.content.note?.exchange?.photo).media_id

        bob.leave(room)

        ann.awaitOutbox("the removal sent") { deleted.value.isNotEmpty() && it.media_ops.isEmpty() && it.writes.isEmpty() }
        assertEquals(listOf(senders), deleted.value)
    }

    private fun MediaServiceClient.recordingDeletes(deleted: MutableStateFlow<List<ByteString>>): MediaServiceClient {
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

    private fun MediaServiceClient.recording(asked: MutableStateFlow<List<ByteString>>): MediaServiceClient {
        val real = this
        return object : MediaServiceClient by real {
            override fun GetMedia(): GrpcCall<GetMediaRequest, GetMediaResponse> {
                val call = real.GetMedia()
                return object : GrpcCall<GetMediaRequest, GetMediaResponse> by call {
                    override suspend fun execute(request: GetMediaRequest): GetMediaResponse {
                        asked.update { it + request.media_id }
                        return call.execute(request)
                    }
                }
            }
        }
    }

    private fun Request.asReadByAnOlderServer(): Request {
        val metadata = header("Upload-Metadata") ?: return this
        return newBuilder().header("Upload-Metadata", metadata.split(',').filterNot { it.startsWith("opens-for ") }.joinToString(",")).build()
    }

    private fun Response.asNotMember(): Response {
        close()
        return newBuilder().code(HTTP_NOT_FOUND).body("media_not_member".toResponseBody()).build()
    }

    private suspend fun TestDevice.shared(friend: TestDevice): RoomId {
        val room = createRoom("Home")
        friend.joinAndWait(invite(room, 1, 1.days))
        awaitModel { m -> m.rooms.firstOrNull { it.id == room }?.members.orEmpty().size == 2 }
        return room
    }

    private fun TestDevice.noteFor(friend: TestDevice, room: RoomId, id: ByteString = STICKER_ID): Note {
        val target: AccountId = checkNotNull(friend.model.value.me).account
        val member = core.rooms.state.value.rooms.getValue(room).policy?.members?.firstOrNull { it.account == target.bytes }
        val item = StickerItem(ink = Ink.INK_BLACK, text = StickerText("show me", 100, 400, 150))
        return Note(
            target = target.bytes,
            sticker = Sticker(id = id, paper = Paper.PAPER_YELLOW, items = listOf(item)),
            target_since_epoch = assertNotNull(member).sinceEpoch,
        )
    }

    private suspend fun TestDevice.awaitEntry(room: RoomId, wanted: (FeedEntry) -> Boolean): FeedEntry {
        fun List<FeedEntry>.found() = firstOrNull { !it.pending && wanted(it) }
        return checkNotNull(awaitModel(30.seconds) { it.feed[room].orEmpty().found() != null }.feed[room].orEmpty().found())
    }

    private fun TestDevice.awaitOutbox(what: String, done: (Outbox) -> Boolean): Outbox =
        harness.awaitOutside(what, 15.seconds, { core.stores.outbox.state.value }, done)

    private fun photo(): LocalFile {
        val head = byteArrayOf(
            0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xC0.toByte(), 0, 17, 8, 1, 0xE0.toByte(), 2, 0x80.toByte(), 3, 1, 0x22, 0, 2, 0x11, 1,
        )
        val file = File.createTempFile("fresence-exchange", ".jpg").apply { deleteOnExit() }
        file.writeBytes(head + ByteArray(20_000))
        return LocalFile(file.path)
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace())
    }
}
