package app.fresence.client.media

import app.fresence.client.crypto.wireDuration
import app.fresence.client.crypto.wireOf
import app.fresence.client.delivery.publish.without
import app.fresence.client.pendingOf
import app.fresence.model.ClientError
import app.fresence.model.PendingState
import app.fresence.model.REASON_EXCHANGE_UNSUPPORTED
import com.squareup.wire.ProtoReader
import fresence.content.v1.Answer
import fresence.content.v1.Content
import fresence.content.v1.Element
import fresence.content.v1.Note
import fresence.content.v1.Photo
import fresence.content.v1.Sticker
import fresence.local.v1.Outbox
import fresence.local.v1.PendingExchange
import fresence.local.v1.PendingUpload
import fresence.local.v1.Refusal
import okio.Buffer
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val EXCHANGES_TAG = 9
private val ROOM = "home".encodeUtf8()
private val FINISHED = Instant.fromEpochSeconds(1_800_000_000)
private val PHOTO = Photo(key = "key".encodeUtf8(), width = 4, height = 3)
private val UPLOAD = PendingUpload(
    id = "a",
    rooms = listOf(ROOM),
    ttl = wireDuration(7.days),
    element = Element(photo = PHOTO),
    media_id = "media".encodeUtf8(),
)
private val ASKED = PendingExchange(
    upload = UPLOAD,
    content = Content(note = Note(target = "bob".encodeUtf8(), sticker = Sticker(id = "sticker".encodeUtf8()))),
)
private val ANSWERED = PendingExchange(
    upload = UPLOAD,
    content = Content(answer = Answer(author = "ann".encodeUtf8(), sticker = "sticker".encodeUtf8())),
    answers = "asked".encodeUtf8(),
    ends_at = wireOf(FINISHED + 5.hours),
)

class ExchangeUploadsTest {
    @Test
    fun anOlderBuildReadsNoPostInAQueuedExchange() {
        val written = Outbox.ADAPTER.encode(Outbox().queueing(ASKED))

        assertEquals(setOf(EXCHANGES_TAG), tagsOf(written))
    }

    @Test
    fun aStoredNoteIsStampedWithTheTimeItsUploadFinished() {
        val box = Outbox(exchanges = listOf(ASKED)).exchangeStored("a", FINISHED)

        val note = checkNotNull(Content.ADAPTER.decode(box.writes.single().content).note)
        val ends = wireOf(FINISHED + 7.days)
        assertEquals(wireOf(FINISHED), note.sticker?.made_at)
        assertEquals(ends, note.ends_at)
        assertEquals(PHOTO.copy(media_id = UPLOAD.media_id, posted_at = wireOf(FINISHED), expires_at = ends), note.exchange?.photo)
        assertEquals(emptyList(), box.exchanges)
    }

    @Test
    fun aStoredAnswerLivesUntilItsNoteEnds() {
        val box = Outbox(exchanges = listOf(ANSWERED)).exchangeStored("a", FINISHED)

        val photo = Content.ADAPTER.decode(box.writes.single().content).answer?.photo?.photo
        assertEquals(wireOf(FINISHED + 5.hours), photo?.expires_at)
        assertEquals(2.hours, ANSWERED.lifeFrom(FINISHED + 3.hours))
    }

    @Test
    fun anExchangeWithoutAKnownObjectIsNeverSentOpen() {
        assertFailsWith<ClientError.Failed> { ASKED.copy(content = Content()).serverKeys() }
    }

    @Test
    fun anExchangeOfALeftRoomWritesNothingAndIsShownAsFailed() {
        val left = Outbox(exchanges = listOf(ASKED)).without(ROOM, emptySet())

        assertEquals(left, left.exchangeStored("a", FINISHED))
        assertIs<PendingState.Failed>(stateOf(left))
    }

    @Test
    fun aRefusedExchangeWaitsForThePerson() {
        val box = Outbox(exchanges = listOf(ASKED.copy(refused = Refusal("failed", REASON_EXCHANGE_UNSUPPORTED))))

        assertEquals(emptyList(), box.standingExchanges())
        assertEquals(PendingState.Failed(ClientError.Failed(REASON_EXCHANGE_UNSUPPORTED)), stateOf(box))
        assertEquals(emptyList(), box.waitingContents(ROOM))
    }

    @Test
    fun aWaitingExchangeNamesItsPhotoByTheUploadInItsRoomAlone() {
        val id = "0123456789abcdef"
        val waiting = UPLOAD.copy(id = id, created_at = wireOf(FINISHED))
        val box = Outbox(exchanges = listOf(ASKED.copy(upload = waiting), ANSWERED.copy(upload = waiting)))

        val shown = box.waitingContents(ROOM)

        val photo = PHOTO.copy(media_id = id.decodeHex())
        assertEquals(listOf(photo, photo), listOf(shown.first().note?.exchange?.photo, shown.last().answer?.photo?.photo))
        assertEquals(wireOf(FINISHED), shown.first().note?.sticker?.made_at)
        assertEquals(emptyList(), box.waitingContents("work".encodeUtf8()))
    }

    @Test
    fun aSecondAnswerToTheSameNoteIsNotQueued() {
        val box = Outbox().queueing(ANSWERED)

        assertFailsWith<ClientError.Failed> { box.queueing(ANSWERED.copy(upload = UPLOAD.copy(id = "b"))) }
    }

    private fun stateOf(box: Outbox) = pendingOf(box, emptyList(), emptyList(), emptyList(), emptyList()).single().state

    private fun tagsOf(message: ByteArray): Set<Int> {
        val reader = ProtoReader(Buffer().write(message))
        val tags = mutableSetOf<Int>()
        reader.forEachTag { tag ->
            tags += tag
            reader.skip()
        }
        return tags
    }
}
