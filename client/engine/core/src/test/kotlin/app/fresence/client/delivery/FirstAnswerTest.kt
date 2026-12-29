package app.fresence.client.delivery

import app.fresence.client.RecordingLogger
import app.fresence.client.aesKey
import app.fresence.client.rooms.LogEvent
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.MlsStore
import app.fresence.client.tempDir
import app.fresence.mls.Leaf
import app.fresence.mls.Processed
import app.fresence.model.AccountId
import fresence.content.v1.Answer
import fresence.content.v1.Content
import fresence.content.v1.Forwarded
import fresence.content.v1.Forwards
import fresence.content.v1.Photo
import fresence.content.v1.PhotoAnswer
import fresence.content.v1.Tombstone
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private val START = Instant.fromEpochMilliseconds(1_700_000_000_000)

private fun account(byte: Int): ByteString = ByteArray(32) { byte.toByte() }.toByteString()

private val ROOM = account(1)
private val READER = account(2)
private val ANNA = account(3)
private val THEO = account(4)
private val PHONE = account(5)
private val TABLET = account(6)
private val STICKER = ByteArray(16) { 7 }.toByteString()

private fun answer(photo: String) = Content(answer = Answer(author = ANNA, sticker = STICKER, photo = PhotoAnswer(Photo(media_id = photo.encodeUtf8()))))

private val unknownArm = Content(
    answer = Answer(author = ANNA, sticker = STICKER, unknownFields = "aa0600".decodeHex()),
)

private fun at(seq: Long) = START + seq.seconds

class FirstAnswerTest {
    private class Member {
        private val log = RecordingLogger()
        private val key = aesKey()
        private val mls = MlsStore(File(tempDir(), "mls.db"), AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }, log)
        private val store = ContentStore(mls, log)
        private val leaves = listOf(READER to account(12), ANNA to account(13), THEO to PHONE, THEO to TABLET)
            .map { (account, device) -> Leaf(1u, account.toByteArray(), device.toByteArray()) }
        private val intake = ContentIntake(
            log,
            store,
            valid = { true },
            isAccountGroup = { false },
            forwardFacts = ForwardFacts({ AccountId(READER) }, { AccountId(ANNA) }, { leaves }),
        )

        fun reads(seq: Long, content: Content, device: ByteString = PHONE) = receive(seq, content, THEO, device)

        fun repeated(seq: Long, content: Content, of: Long) = reads(seq, content.copy(repeats_seq = of))

        fun forwarded(seq: Long, vararg items: Pair<Long, Content>) = receive(
            seq,
            Content(forwards = Forwards(items.map { (of, content) -> item(of, content) })),
            ANNA,
            account(13),
        )

        private fun item(of: Long, content: Content) = Forwarded(
            author = THEO,
            device = PHONE,
            seq = of,
            received_at = at(of).toJavaInstant(),
            first_seq = of,
            first_received_at = at(of).toJavaInstant(),
            content = content,
        )

        private fun receive(seq: Long, content: Content, from: ByteString, device: ByteString) {
            val sender = Leaf(1u, from.toByteArray(), device.toByteArray())
            mls.writeRows(intake.rows(ROOM.toByteArray(), LogEvent(seq, at(seq), Processed.Application(sender, content.encode()))))
        }

        val held: Written get() = store.all(ROOM).single()
        val photo: String? get() = held.content.answer?.photo?.photo?.media_id?.utf8()
    }

    private val first = answer("first")
    private val second = answer("second")

    @Test
    fun `the second device of a member does not replace the photo the room has seen`() {
        val member = Member()
        member.reads(5, first)
        member.reads(10, second, TABLET)

        assertEquals("first", member.photo)
        assertEquals(listOf(5L, 5L, 5L), with(member.held) { listOf(seq, firstSeq, valueSeq) })
    }

    @Test
    fun `a member who joined between two answers ends on the first by a repeat of it`() {
        val joiner = Member()
        joiner.reads(10, second, TABLET)
        joiner.repeated(12, first, of = 5)

        assertEquals("first", joiner.photo)
        assertEquals(listOf(12L, 5L, 5L), with(joiner.held) { listOf(seq, firstSeq, valueSeq) })
        assertEquals(at(12), joiner.held.firstReceivedAt)
    }

    @Test
    fun `a member who joined between two answers ends on the first by a forward of it`() {
        val joiner = Member()
        joiner.reads(10, second, TABLET)
        joiner.forwarded(12, 5L to first)

        assertEquals("first", joiner.photo)
        assertEquals(listOf(5L, 5L, 5L), with(joiner.held) { listOf(seq, firstSeq, valueSeq) })
        assertEquals(true, joiner.held.forwarded)
    }

    @Test
    fun `a forwarded first answer holds against a second one of its author`() {
        val joiner = Member()
        joiner.forwarded(8, 5L to first)
        joiner.reads(10, second, TABLET)
        assertEquals("first", joiner.photo)

        joiner.repeated(12, first, of = 5)
        assertEquals("first", joiner.photo)
        assertEquals(false, joiner.held.forwarded)
        assertEquals(12L, joiner.held.seq)
    }

    @Test
    fun `the first of two forwarded answers stays in either order and in one message`() {
        val apart = listOf(listOf(5L to first, 10L to second), listOf(10L to second, 5L to first)).map { items ->
            Member().apply { items.forEachIndexed { n, item -> forwarded(20L + n, item) } }
        }
        val together = Member().apply { forwarded(20, 10L to second, 5L to first) }
        assertEquals(listOf<String?>("first", "first", "first"), (apart + together).map { it.photo })
    }

    @Test
    fun `a repeat of the first answer moves its place and a repeat of the second changes nothing`() {
        val member = Member()
        member.reads(5, first)
        member.reads(10, second, TABLET)
        member.repeated(12, first, of = 5)
        member.repeated(14, second, of = 10)

        assertEquals("first", member.photo)
        assertEquals(listOf(12L, 5L, 5L), with(member.held) { listOf(seq, firstSeq, valueSeq) })
        assertEquals(at(5), member.held.firstReceivedAt)
    }

    @Test
    fun `an entry read twice changes nothing`() {
        val member = Member()
        member.reads(5, first)
        member.repeated(12, first, of = 5)
        member.reads(5, first)
        assertEquals(12L, member.held.seq)
    }

    @Test
    fun `an answer without a readable photo counts as the first all the same`() {
        val member = Member()
        member.reads(5, answer(""))
        member.reads(10, second)
        assertEquals("", member.photo)
    }

    @Test
    fun `an answer of an arm this build does not know follows the last write`() {
        val member = Member()
        member.reads(5, first)
        member.reads(10, unknownArm)
        assertEquals(unknownArm, member.held.content)
        member.reads(12, second)
        assertEquals("second", member.photo)
    }

    @Test
    fun `a deleted answer does not come back by a repeat or a forward`() {
        val member = Member()
        member.reads(5, first)
        member.reads(10, Content(tombstone = Tombstone(removed = first)))
        member.repeated(12, first, of = 5)
        member.forwarded(14, 5L to first)
        assertEquals(first, member.held.content.tombstone?.removed)
    }
}
