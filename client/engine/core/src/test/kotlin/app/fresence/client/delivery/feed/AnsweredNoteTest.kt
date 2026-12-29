package app.fresence.client.delivery.feed

import app.fresence.client.delivery.Written
import app.fresence.client.delivery.objectKey
import app.fresence.client.rooms.InvitePolicy
import app.fresence.client.rooms.PolicyMember
import app.fresence.client.rooms.Role
import app.fresence.client.rooms.RoomPolicy
import app.fresence.model.AccountId
import app.fresence.model.DeviceId
import app.fresence.model.toWire
import fresence.content.v1.Answer
import fresence.content.v1.Content
import fresence.content.v1.Exchange
import fresence.content.v1.Hidden
import fresence.content.v1.HiddenOf
import fresence.content.v1.Note
import fresence.content.v1.Photo
import fresence.content.v1.PhotoAnswer
import fresence.content.v1.Sticker
import fresence.content.v1.Tombstone
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val THEO_SINCE = 5L
private val anna = AccountId("anna".encodeUtf8())
private val theo = AccountId("theo".encodeUtf8())
private val boris = AccountId("boris".encodeUtf8())
private val sticker = "0a0b".decodeHex()
private val laterArm = "e203020801".decodeHex()
private val start = Instant.fromEpochSeconds(1_700_000_000)

private val photoAnswer = Answer(author = anna.bytes, sticker = sticker, photo = PhotoAnswer(Photo(media_id = "theirs".encodeUtf8())))
private val laterAnswer = Answer(author = anna.bytes, sticker = sticker, unknownFields = laterArm)

class AnsweredNoteTest {
    private fun written(author: AccountId, content: Content) =
        Written(ByteString.EMPTY, author, DeviceId(ByteString.EMPTY), checkNotNull(objectKey(content)), 10, start, content)

    private fun note(id: ByteString = sticker, change: (Note) -> Note = { it }) =
        Content(note = change(Note(target = theo.bytes, sticker = Sticker(id = id), target_since_epoch = THEO_SINCE)))

    private fun hides(author: AccountId, id: ByteString) = Content(hidden = Hidden(listOf(HiddenOf(author.bytes, listOf(id)))))

    private fun room(vararg members: Pair<AccountId, Long>) =
        RoomPolicy("Home", members.map { (account, since) -> PolicyMember(account.bytes, Role.MEMBER, since) }, InvitePolicy.MEMBERS, emptyList())

    private val everyone = room(anna to 1, theo to THEO_SINCE, boris to 7)

    private fun over(vararg held: Written, policy: RoomPolicy = everyone, now: Instant? = start, answer: Answer = photoAnswer): Boolean =
        answeredNoteIsOver(answer, theo, held.toList() + written(theo, Content(answer = answer)), policy, now)

    @Test
    fun `an answer that arrived before its note is kept`() {
        assertEquals(false, over(now = start + 30.days))
        assertEquals(false, over(written(anna, note(id = "0c".decodeHex())), now = start + 30.days))
    }

    @Test
    fun `an answer to a standing note is kept`() {
        assertEquals(false, over(written(anna, note())))
    }

    @Test
    fun `a note its author took down is over and the same id of another author says nothing`() {
        val removal = Content(tombstone = Tombstone(removed = note()))

        assertEquals(true, over(written(anna, removal)))
        assertEquals(false, over(written(boris, removal)))
    }

    @Test
    fun `a note peeled by this account is over even before the note itself arrives`() {
        assertEquals(true, over(written(theo, hides(anna, sticker))))
        assertEquals(true, over(written(anna, note()), written(theo, hides(anna, sticker))))
    }

    @Test
    fun `a hidden list of another member or of another sticker says nothing`() {
        val held = written(anna, note())

        assertEquals(false, over(held, written(boris, hides(anna, sticker))))
        assertEquals(false, over(held, written(theo, hides(boris, sticker))))
        assertEquals(false, over(held, written(theo, hides(anna, "0c".decodeHex()))))
    }

    @Test
    fun `a note is over from its end on whatever it asks for`() {
        val end = start + 5.hours
        val asks = listOf(
            photoAnswer to note { it.copy(ends_at = end.toWire(), exchange = Exchange(Photo())) },
            laterAnswer to note { it.copy(ends_at = end.toWire(), unknownFields = laterArm) },
        )

        for ((answer, note) in asks) {
            assertEquals(false, over(written(anna, note), now = end - 1.seconds, answer = answer))
            assertEquals(true, over(written(anna, note), now = end, answer = answer))
        }
    }

    @Test
    fun `an exchange is over after seven days whatever end it names`() {
        val month = written(anna, note { it.copy(ends_at = (start + 30.days).toWire(), exchange = Exchange(Photo())) })

        assertEquals(false, over(month, now = start + 7.days - 1.seconds))
        assertEquals(true, over(month, now = start + 7.days))
    }

    @Test
    fun `no note ends before the time of the server is heard`() {
        assertEquals(false, over(written(anna, note { it.copy(ends_at = (start - 1.days).toWire()) }), now = null))
    }

    @Test
    fun `a note of an author who left is over`() {
        assertEquals(true, over(policy = room(theo to THEO_SINCE), now = null))
    }

    @Test
    fun `a note to an earlier membership of this account is over`() {
        assertEquals(true, over(written(anna, note()), policy = room(anna to 1, theo to 40), now = null))
    }

    @Test
    fun `a note the policy has not caught up with is kept`() {
        val rejoined = written(anna, note { it.copy(target_since_epoch = 40) })

        assertEquals(false, over(rejoined))
        assertEquals(false, over(rejoined, policy = room(theo to THEO_SINCE)))
    }
}
