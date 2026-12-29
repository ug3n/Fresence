package app.fresence.client.delivery.feed

import app.fresence.client.delivery.Written
import app.fresence.client.delivery.objectKey
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.FeedEntry
import app.fresence.model.RoomId
import app.fresence.model.toWire
import fresence.content.v1.Answer
import fresence.content.v1.Avatar
import fresence.content.v1.Content
import fresence.content.v1.Note
import fresence.content.v1.Photo
import fresence.content.v1.PhotoAnswer
import fresence.content.v1.Tombstone
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private val me = AccountId("me".encodeUtf8())
private val someoneElse = AccountId("them".encodeUtf8())

private fun avatar(image: String) = Content(avatar = Avatar(image = image.encodeUtf8()))

private fun written(author: AccountId, seq: Long, content: Content, key: String = "avatar") =
    Written(ByteString.EMPTY, author, DeviceId(ByteString.EMPTY), key, seq, Instant.fromEpochSeconds(seq), content)

private fun answer(photo: String) =
    Content(answer = Answer(author = someoneElse.bytes, sticker = "id".encodeUtf8(), photo = PhotoAnswer(Photo(media_id = photo.encodeUtf8()))))

private fun answered(author: AccountId, photo: String) = answer(photo).let { written(author, 5, it, checkNotNull(objectKey(it))) }

class FeedTest {
    private fun shown(queued: Content, vararg stored: Written) = shownQueued(listOf(queued), stored.toList(), me).map { it.second }

    @Test
    fun aQueuedSecondPhotoAnswerDoesNotCoverTheOneTheRoomHas() {
        assertEquals(emptyList(), shown(answer("second"), answered(me, "first")))
    }

    @Test
    fun aQueuedPhotoAnswerIsShownWhileTheRoomHasNoneOfThisAccount() {
        assertEquals(listOf(answer("mine")), shown(answer("mine")))
        assertEquals(listOf(answer("mine")), shown(answer("mine"), answered(someoneElse, "theirs")))
    }

    @Test
    fun aQueuedRemovalCoversThePhotoAnswerTheRoomHas() {
        val removal = Content(tombstone = Tombstone(removed = answer("first")))

        assertEquals(listOf(removal), shown(removal, answered(me, "first")))
    }

    @Test
    fun aRoomWhoseOnlyNoteEndedIsNotInTheFeed() {
        val end = Instant.fromEpochSeconds(100)
        val note = Content(note = Note(ends_at = end.toWire()))
        val entry = FeedEntry(me, ByteString.EMPTY, 1, 1, end, end, note, pending = false)
        val feed = mapOf(RoomId("room".encodeUtf8()) to listOf(entry))

        assertEquals(feed, feed.standingAt(end - 1.seconds))
        assertEquals(emptyMap(), feed.standingAt(end))
    }

    @Test
    fun aQueuedWriteIsNewerThanTheStoredOne() {
        val stored = listOf(written(me, 5, avatar("stored")))

        assertEquals(avatar("queued"), newestOwn(listOf(avatar("queued")), stored, me, "avatar"))
    }

    @Test
    fun theLastOfTwoQueuedWritesWins() {
        assertEquals(avatar("second"), newestOwn(listOf(avatar("first"), avatar("second")), emptyList(), me, "avatar"))
    }

    @Test
    fun aQueuedDeletionHidesTheStoredObject() {
        val stored = listOf(written(me, 5, avatar("stored")))
        val removal = Content(tombstone = Tombstone(removed = avatar("stored")))

        assertNull(newestOwn(listOf(removal), stored, me, "avatar"))
    }

    @Test
    fun withNothingQueuedTheNewestStoredWriteOfTheAuthorIsHeld() {
        val stored = listOf(written(me, 2, avatar("old")), written(me, 7, avatar("new")), written(someoneElse, 9, avatar("theirs")))

        assertEquals(avatar("new"), newestOwn(emptyList(), stored, me, "avatar"))
    }
}
