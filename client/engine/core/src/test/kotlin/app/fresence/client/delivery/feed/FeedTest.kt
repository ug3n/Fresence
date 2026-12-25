package app.fresence.client.delivery.feed

import app.fresence.client.delivery.Written
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import fresence.content.v1.Avatar
import fresence.content.v1.Content
import fresence.content.v1.Tombstone
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant

private val me = AccountId("me".encodeUtf8())
private val someoneElse = AccountId("them".encodeUtf8())

private fun avatar(image: String) = Content(avatar = Avatar(image = image.encodeUtf8()))

private fun written(author: AccountId, seq: Long, content: Content) =
    Written(ByteString.EMPTY, author, DeviceId(ByteString.EMPTY), "avatar", seq, Instant.fromEpochSeconds(seq), content)

class FeedTest {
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
