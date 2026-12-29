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
import app.fresence.model.toWire
import fresence.content.v1.Answer
import fresence.content.v1.Content
import fresence.content.v1.Forwarded
import fresence.content.v1.Forwards
import fresence.content.v1.Ink
import fresence.content.v1.Note
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.toByteString
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private val START = Instant.fromEpochMilliseconds(1_700_000_000_000)
private val LATER_ARM = "e203020801".decodeHex()

private fun account(byte: Int): ByteString = ByteArray(32) { byte.toByte() }.toByteString()

private val ROOM = account(1)
private val READER = account(2)
private val ANNA = account(3)
private val THEO = account(4)
private val STICKER = ByteArray(16) { 7 }.toByteString()

private val question = Sticker(
    id = STICKER,
    made_at = START.toWire(),
    paper = Paper.PAPER_YELLOW,
    items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText("Guess where I am", 500, 500, 120))),
)
private val note = Content(
    note = Note(target = THEO, sticker = question, target_since_epoch = 1, ends_at = (START + 7.days).toWire(), unknownFields = LATER_ARM),
)
private val answer = Content(answer = Answer(author = ANNA, sticker = STICKER, unknownFields = LATER_ARM))

class UnknownMechanicTest {
    private class Member {
        private val log = RecordingLogger()
        private val key = aesKey()
        private val mls = MlsStore(File(tempDir(), "mls.db"), AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }, log)
        private val store = ContentStore(mls, log)
        private val intake = ContentIntake(
            log,
            store,
            valid = { true },
            isAccountGroup = { false },
            forwardFacts = ForwardFacts({ AccountId(READER) }, { AccountId(ANNA) }, { listOf(READER, ANNA, THEO).map(::leaf) }),
        )

        private fun leaf(account: ByteString) = Leaf(1u, account.toByteArray(), account.toByteArray())

        fun reads(seq: Long, from: ByteString, content: Content) {
            val event = LogEvent(seq, START + seq.seconds, Processed.Application(leaf(from), content.encode()))
            mls.writeRows(intake.rows(ROOM.toByteArray(), event))
        }

        val held: Map<AccountId, Written> get() = store.all(ROOM).associateBy { it.author }
        val contents: Map<AccountId, Content> get() = held.mapValues { (_, written) -> written.content }
    }

    private val sent = mapOf(AccountId(ANNA) to note, AccountId(THEO) to answer)

    private fun Member.readsBoth() = apply {
        reads(5, ANNA, note)
        reads(6, THEO, answer)
    }

    @Test
    fun `a mechanic and an answer of a later version stay whole in the store`() {
        assertEquals(sent, Member().readsBoth().contents)
    }

    @Test
    fun `a repeat of what the store holds brings both to a device added later`() {
        val added = Member()
        Member().readsBoth().held.values.forEach { added.reads(it.seq + 10, it.author.bytes, it.content.copy(repeats_seq = it.valueSeq)) }

        assertEquals(sent, added.contents)
    }

    @Test
    fun `a forward of what the store holds brings both to a member added later`() {
        val added = Member()
        val items = Member().readsBoth().held.values.map {
            Forwarded(
                author = it.author.bytes,
                device = it.device.bytes,
                seq = it.valueSeq,
                received_at = it.receivedAt.toJavaInstant(),
                first_seq = it.firstSeq,
                first_received_at = it.firstReceivedAt.toJavaInstant(),
                content = it.content,
            )
        }
        added.reads(20, ANNA, Content(forwards = Forwards(items)))

        assertEquals(sent, added.contents)
    }
}
