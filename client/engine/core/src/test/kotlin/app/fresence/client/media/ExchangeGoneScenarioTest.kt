package app.fresence.client.media

import app.fresence.client.NextHarness
import app.fresence.client.TestDevice
import app.fresence.client.TestPace
import app.fresence.client.awaitModel
import app.fresence.client.scenario
import app.fresence.model.ClientError
import app.fresence.model.FeedEntry
import app.fresence.model.MediaId
import app.fresence.model.PendingKind
import app.fresence.model.PendingState
import app.fresence.model.PendingTarget
import app.fresence.model.REASON_EXCHANGE_GONE
import app.fresence.model.RoomId
import app.fresence.model.StickerId
import app.fresence.model.UploadId
import app.fresence.model.toInstant
import app.fresence.model.toWire
import fresence.content.v1.Answer
import fresence.content.v1.Content
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import okhttp3.OkHttpClient
import org.junit.ClassRule
import java.io.IOException
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds

class ExchangeGoneScenarioTest {
    @Test
    fun aQueuedAnswerToANoteTakenBackSaysTheStickerIsGoneAndIsNeverSent() = scenario {
        val link = MediaLink()
        val (ann, bob) = pair(link)
        val room = ann.shared(bob)
        val note = asked(ann, bob, room)
        link.down.value = true
        val id = bob.answers(room, note)

        ann.core.tear(room, checkNotNull(bob.model.value.me).account, StickerId(note.slot))

        bob.awaitGone(id)
        bob.core.media.retry(id)
        link.down.value = false
        bob.awaitGone(id)
        assertEquals(emptyList(), link.created())
        bob.core.media.cancel(id, orDelete = false)
        assertEquals(emptyList(), bob.core.stores.outbox.state.value.exchanges)
    }

    @Test
    fun anAnswerTheServerRefusesForADeletedPhotoSaysTheStickerIsGone() = scenario {
        val link = MediaLink()
        val (ann, bob) = pair(link)
        val room = ann.shared(bob)
        val note = asked(ann, bob, room)
        val answer = Answer(author = note.author.bytes, sticker = note.slot)
        val asked = checkNotNull(note.content.note)
        ann.core.media.release(checkNotNull(asked.exchange?.photo).media_id)
        ann.awaitOutside("the photo deleted") { ann.core.stores.outbox.state.value.media_ops.isEmpty() }

        val id = bob.core.media.answerWithPhoto(
            exchangePhoto(),
            room,
            answer,
            MediaId(checkNotNull(asked.exchange?.photo).media_id),
            checkNotNull(asked.ends_at).toInstant(),
        )

        bob.awaitGone(id)
        assertEquals(1, link.created().size)
        assertEquals(null, ann.model.value.feed[room].orEmpty().firstNotNullOfOrNull { it.content.answer })
    }

    @Test
    fun anAnswerStillQueuedAtTheEndSaysTheStickerIsGoneAndTheSenderTakesTheNoteDown() = scenario {
        val link = MediaLink()
        val (ann, bob) = pair(link)
        val room = ann.shared(bob)
        val note = asked(ann, bob, room)
        link.down.value = true
        val id = bob.answers(room, note)

        val ends = ann.core.serverClock.now() + 3.seconds
        ann.core.feed.put(room, Content(note = checkNotNull(note.content.note).copy(ends_at = ends.toWire())))

        bob.awaitGone(id)
        link.down.value = false
        ann.awaitModel(30.seconds) { m -> m.feed[room].orEmpty().none { it.content.note != null } && m.media.files.isEmpty() }
        ann.awaitOutside("the note taken down") { ann.core.feed.own(room, "note/${note.slot.hex()}") == null }
        assertEquals(emptyList(), link.created())
    }

    @Test
    fun aNotePeeledByThisAccountDropsTheQueuedAnswerWithoutAWord() = scenario {
        val link = MediaLink()
        val (ann, bob) = pair(link)
        val room = ann.shared(bob)
        val note = asked(ann, bob, room)
        link.down.value = true
        bob.answers(room, note)

        bob.core.peel(room, StickerId(note.slot))

        bob.awaitOutside("the answer dropped") { bob.core.stores.outbox.state.value.exchanges.isEmpty() }
        link.down.value = false
        assertEquals(emptyList(), link.created())
    }

    private class MediaLink {
        val down = MutableStateFlow(false)
        private val methods = MutableStateFlow(emptyList<String>())

        fun created(): List<String> = methods.value.filter { it == "POST" }

        fun wrap(http: OkHttpClient): OkHttpClient = http.newBuilder().addInterceptor { chain ->
            if (down.value) throw IOException("the media link is down")
            methods.update { it + chain.request().method }
            chain.proceed(chain.request())
        }.build()
    }

    private suspend fun pair(bobs: MediaLink): Pair<TestDevice, TestDevice> {
        val ann = harness.device("Ann").also { it.createAccount("Ann") }
        val bob = harness.device("Bob", wrapMediaHttp = bobs::wrap).also { it.createAccount("Bob") }
        return ann to bob
    }

    private suspend fun asked(ann: TestDevice, bob: TestDevice, room: RoomId): FeedEntry {
        ann.core.media.askForPhoto(exchangePhoto(), room, ann.noteFor(bob, room))
        return bob.awaitEntry(room) { it.content.note != null }
    }

    private suspend fun TestDevice.answers(room: RoomId, note: FeedEntry): UploadId = core.media.answerWithPhoto(
        exchangePhoto(),
        room,
        Answer(author = note.author.bytes, sticker = note.slot),
        MediaId(checkNotNull(note.content.note?.exchange?.photo).media_id),
        checkNotNull(note.content.note?.ends_at).toInstant(),
    )

    private suspend fun TestDevice.awaitGone(id: UploadId) {
        awaitModel(30.seconds) { m ->
            m.pending.any {
                it.kind == PendingKind.Sticker && (it.target as? PendingTarget.Upload)?.id == id &&
                    it.state == PendingState.Failed(ClientError.Failed(REASON_EXCHANGE_GONE))
            }
        }
    }

    private fun TestDevice.awaitOutside(what: String, done: () -> Boolean) {
        harness.awaitOutside(what, 15.seconds, done) { it }
    }

    companion object {
        @get:ClassRule
        @JvmStatic
        val harness = NextHarness(pace = TestPace(), quick = true)
    }
}
