package app.fresence.client.delivery

import app.fresence.client.rooms.MAX_ACCOUNTS
import app.fresence.model.STICKERS_PER_ROOM
import fresence.content.v1.Avatar
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.Forwarded
import fresence.content.v1.Forwards
import fresence.content.v1.Note
import okio.ByteString
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// MaxMessageBytes of the server.
internal const val SERVER_MESSAGE_MAX_BYTES = 320 * 1024

private const val AVATAR_BYTES = 60_000
private const val NOTES_PER_MEMBER = 4 * STICKERS_PER_ROOM

private fun bytes(size: Int, fill: Int): ByteString = ByteArray(size) { fill.toByte() }.toByteString()

private fun item(author: Int, seq: Long, content: Content) = Forwarded(author = bytes(32, author), seq = seq, first_seq = seq, content = content)

internal fun largestRoom(): List<Forwarded> = (1..MAX_ACCOUNTS).flatMap { member ->
    val account = listOf(Content(card = Card(name = "Member $member")), Content(avatar = Avatar(image = bytes(AVATAR_BYTES, member))))
    val notes = List(NOTES_PER_MEMBER) { Content(note = Note(target = bytes(32, member))) }
    (account + notes).mapIndexed { i, content -> item(member, member * 1000L + i, content) }
}

class ForwardBatchesTest {
    @Test
    fun `a room of the largest size is split under both limits and loses nothing`() {
        val room = largestRoom().sortedBy { repeatRank(checkNotNull(it.content)) }

        val batches = batched(room)

        assertEquals(room, batches.messages.flatMap { it.items })
        assertEquals(emptyList(), batches.tooBig)
        assertTrue(batches.messages.all { it.items.size <= MAX_FORWARDS && Forwards.ADAPTER.encodedSize(it) <= FORWARD_BYTES })
        assertTrue(batches.messages.any { it.items.size == MAX_FORWARDS }, "the count limit is reached")
        assertTrue(batches.messages.any { Forwards.ADAPTER.encodedSize(it) > FORWARD_BYTES - AVATAR_BYTES * 2 }, "the size limit is reached")
    }

    @Test
    fun `an object too big alone is left out and the rest goes`() {
        val big = item(1, 10, Content(avatar = Avatar(image = bytes(FORWARD_BYTES, 1))))
        val card = item(2, 11, Content(card = Card(name = "Nora")))

        val batches = batched(listOf(big, card))

        assertEquals(listOf(Forwards(listOf(card))), batches.messages)
        assertEquals(listOf(big), batches.tooBig)
    }

    @Test
    fun `nothing to send makes no message`() {
        assertEquals(emptyList(), batched(emptyList()).messages)
    }
}
