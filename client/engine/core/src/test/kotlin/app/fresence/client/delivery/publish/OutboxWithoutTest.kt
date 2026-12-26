package app.fresence.client.delivery.publish

import fresence.content.v1.Element
import fresence.local.v1.Outbox
import fresence.local.v1.WantedMedia
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals

class OutboxWithoutTest {
    private val room = "dinner".encodeUtf8()
    private val box = Outbox(media = listOf(WantedMedia("photo-aa", Element(id = "photo-aa"), listOf(room))))

    @Test
    fun aPostThatNeverReachedItsGoneRoomStaysToBeShownAsNotSent() {
        assertEquals(listOf("photo-aa" to emptyList<Any>()), box.without(room, emptySet()).uploads.map { it.id to it.rooms })
    }

    @Test
    fun aPostTheRoomAlreadyHasIsNotShownAsNotSent() {
        assertEquals(emptyList(), box.without(room, setOf("photo-aa")).uploads)
    }
}
