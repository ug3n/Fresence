package app.fresence.client.delivery

import app.fresence.client.RecordingLogger
import app.fresence.client.aesKey
import app.fresence.client.rooms.LogEvent
import app.fresence.client.store.AesGcmCipher
import app.fresence.client.store.MlsStore
import app.fresence.client.tempDir
import app.fresence.mls.Leaf
import app.fresence.mls.Processed
import app.fresence.model.ANSWER_MAX_BYTES
import app.fresence.model.AccountId
import com.squareup.wire.ProtoAdapter
import com.squareup.wire.ProtoWriter
import fresence.content.v1.AccountEntry
import fresence.content.v1.Answer
import fresence.content.v1.Avatar
import fresence.content.v1.Card
import fresence.content.v1.Content
import fresence.content.v1.Forwarded
import fresence.content.v1.Forwards
import fresence.content.v1.Hidden
import fresence.content.v1.Note
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SectionContent
import fresence.content.v1.Sticker
import fresence.content.v1.TileSnapshot
import fresence.content.v1.TileTouches
import fresence.content.v1.TileView
import fresence.content.v1.Tombstone
import okio.Buffer
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlin.time.toJavaInstant

private val NOW = Instant.fromEpochMilliseconds(1_700_000_000_000)
private const val FORWARD_SEQ = 100L

private fun id(byte: Int): ByteString = ByteArray(32) { byte.toByte() }.toByteString()

private val GROUP = id(1)
private val ME = id(2)
private val HOST = id(3)
private val FRIEND = id(4)
private val FRIEND_PHONE = id(5)
private val FRIEND_LAPTOP = id(6)
private val OTHER = id(7)

private fun leaf(account: ByteString, device: ByteString) = Leaf(1u, account.toByteArray(), device.toByteArray())

private val MEMBERS = listOf(leaf(ME, id(12)), leaf(HOST, id(13)), leaf(FRIEND, FRIEND_PHONE), leaf(OTHER, id(17)))

private fun card(name: String) = Content(card = Card(name = name))

private fun friends(
    content: Content?,
    seq: Long = 10,
    author: ByteString = FRIEND,
    device: ByteString = FRIEND_PHONE,
    at: Instant? = NOW - 1.hours,
    firstSeq: Long = seq,
    firstAt: Instant? = at,
) = Forwarded(
    author = author,
    device = device,
    seq = seq,
    received_at = at?.toJavaInstant(),
    first_seq = firstSeq,
    first_received_at = firstAt?.toJavaInstant(),
    content = content,
)

class ForwardIntakeTest {
    private val log = RecordingLogger()
    private val key = aesKey()
    private val mls = MlsStore(File(tempDir(), "mls.db"), AesGcmCipher("fresence/mls/v1".encodeToByteArray()) { key }, log)
    private val store = ContentStore(mls, log)
    private var addedBy: ByteString? = HOST

    private fun intake(accountGroup: Boolean = false) = ContentIntake(
        log,
        store,
        valid = { true },
        isAccountGroup = { accountGroup },
        forwardFacts = ForwardFacts({ AccountId(ME) }, { addedBy?.let(::AccountId) }, { MEMBERS }),
    )

    private fun receive(content: Content, from: ByteString, device: ByteString, seq: Long, accountGroup: Boolean = false) {
        val event = LogEvent(seq, NOW, Processed.Application(leaf(from, device), content.encode()))
        mls.writeRows(intake(accountGroup).rows(GROUP.toByteArray(), event))
    }

    private fun forward(vararg items: Forwarded, from: ByteString = HOST, seq: Long = FORWARD_SEQ, accountGroup: Boolean = false) =
        receive(Content(forwards = Forwards(items.toList())), from, id(13), seq, accountGroup)

    private fun friendWrites(content: Content, seq: Long) = receive(content, FRIEND, FRIEND_PHONE, seq)

    private fun held(): List<Written> = store.all(GROUP)

    private fun heldCard(): String? = held().single().content.card?.name

    private fun assertRefused(event: String) {
        assertEquals(emptyList(), held().map { it.key })
        assertEquals(listOf("warn:$event"), log.events)
    }

    private fun assertDropped(reason: String, times: Int = 1) {
        assertEquals(emptyList(), held().map { it.key })
        assertEquals(listOf<Any?>(mapOf(reason to times)), log.fields("warn:content_forward_dropped").map { it["dropped"] })
    }

    @Test
    fun `a message over the cap is refused before any of its items`() {
        forward(*Array(MAX_FORWARDS + 1) { friends(card("Nora"), seq = 10) })
        assertRefused("content_forward_over_cap")
    }

    @Test
    fun `a message at the cap is taken`() {
        forward(*Array(MAX_FORWARDS) { friends(card("Nora"), seq = 10) })
        assertEquals("Nora", heldCard())
    }

    @Test
    fun `a message is logged once with a count of each reason`() {
        forward(friends(null), friends(null), friends(card("gone"), author = id(40)), friends(card("Nora")))

        assertEquals("Nora", heldCard())
        val reasons = log.fields("warn:content_forward_dropped").map { it["dropped"] }
        assertEquals(listOf<Any?>(mapOf("kind" to 2, "not_member" to 1)), reasons)
    }

    @Test
    fun `the first place and time of an object are the forwarded ones`() {
        forward(friends(card("Nora"), seq = 50, at = NOW - 1.hours, firstSeq = 7, firstAt = NOW - 9.hours))

        val written = held().single()
        assertEquals(listOf(50L, 7L, 50L), listOf(written.seq, written.firstSeq, written.valueSeq))
        assertEquals(listOf(NOW - 1.hours, NOW - 9.hours), listOf(written.receivedAt, written.firstReceivedAt))
    }

    @Test
    fun `a first seq outside the bounds is dropped`() {
        forward(friends(card("a"), seq = 10, firstSeq = 11), friends(card("b"), seq = 10, firstSeq = 0))
        assertDropped("seq", times = 2)
    }

    @Test
    fun `a first time absent or later than the write is dropped`() {
        forward(friends(card("a"), firstAt = NOW), friends(card("b"), firstAt = null))
        assertDropped("time", times = 2)
    }

    @Test
    fun `an original time far in the past is stored and read`() {
        val longAgo = NOW - 3650.days
        forward(friends(card("Nora"), at = longAgo))

        val written = ContentStore(mls, log).all(GROUP).single()
        assertEquals(listOf(longAgo, longAgo), listOf(written.receivedAt, written.firstReceivedAt))
    }

    @Test
    fun `an equal seq keeps the held forward`() {
        forward(friends(card("held"), seq = 50))
        forward(friends(card("again"), seq = 50), seq = 101)
        assertEquals("held", heldCard())
    }

    @Test
    fun `forwarded objects do not move the newest time of the room`() {
        forward(friends(card("Nora")))
        assertEquals(null, store.newestTime(GROUP))

        receive(card("Host"), HOST, id(13), seq = 101)
        assertEquals(NOW, store.newestTime(GROUP))
    }

    @Test
    fun `the member who added this device brings the listed objects of a friend with their place and time`() {
        val note = Note(target = ME, sticker = Sticker(id = ByteString.of(9)))
        forward(
            friends(card("Nora"), seq = 10),
            friends(Content(section = SectionContent()), seq = 11),
            friends(Content(avatar = Avatar(image = ByteString.of(1))), seq = 12),
            friends(Content(note = note), seq = 13),
            friends(Content(hidden = Hidden()), seq = 14),
            friends(Content(answer = Answer(author = ByteString.of(8), sticker = ByteString.of(9))), seq = 15),
        )

        assertEquals(
            mapOf("card" to 10L, "section" to 11L, "avatar" to 12L, "note/09" to 13L, "hidden" to 14L, "answer/08/09" to 15L),
            held().associate { it.key to it.seq },
        )
        assertTrue(held().all { it.author.bytes == FRIEND && it.receivedAt == NOW - 1.hours && it.forwarded })
        assertEquals(emptyList(), log.events)
    }

    private fun answerOf(bytes: Int): Content {
        val empty = Answer(author = ByteString.of(8), sticker = ByteString.of(9))
        fun padded(padding: Int): Answer {
            val unknownArm = Buffer()
            ProtoAdapter.BYTES.encodeWithTag(ProtoWriter(unknownArm), 15, ByteArray(padding).toByteString())
            return empty.copy(unknownFields = unknownArm.readByteString())
        }
        return Content(answer = padded(bytes - (Answer.ADAPTER.encodedSize(padded(bytes / 2)) - bytes / 2)))
    }

    @Test
    fun `an answer over its bound is dropped, written or forwarded`() {
        friendWrites(answerOf(ANSWER_MAX_BYTES + 1), seq = 20)
        assertEquals(listOf("warn:content_over_bound"), log.events)

        forward(friends(answerOf(ANSWER_MAX_BYTES + 1)))
        assertDropped("bound")
    }

    @Test
    fun `an answer at its bound is kept with the body this build does not know`() {
        val answer = answerOf(ANSWER_MAX_BYTES)
        assertEquals(ANSWER_MAX_BYTES, Answer.ADAPTER.encodedSize(checkNotNull(answer.answer)))
        forward(friends(answer))
        assertEquals(answer, held().single().content)

        friendWrites(answer, seq = 101)
        assertEquals(answer, held().single().content)
    }

    @Test
    fun `another own device may forward`() {
        addedBy = null
        forward(friends(card("Nora")), from = ME)
        assertEquals("Nora", heldCard())
    }

    @Test
    fun `a forward from a member who did not add this device is dropped`() {
        forward(friends(card("forged")), from = OTHER)
        assertRefused("content_forward_sender")
    }

    @Test
    fun `a forward is dropped when nobody is known to have added this device`() {
        addedBy = null
        forward(friends(card("forged")))
        assertRefused("content_forward_sender")
    }

    @Test
    fun `a forward in the account group is dropped`() {
        forward(friends(card("forged")), from = ME, accountGroup = true)
        assertRefused("content_wrong_group")
    }

    @Test
    fun `a forward of an account that is no member is dropped`() {
        forward(friends(card("gone"), author = id(40)))
        assertDropped("not_member")
    }

    @Test
    fun `a forward attributed to this account is dropped`() {
        forward(friends(card("forged me"), author = ME, device = id(12)))
        assertDropped("own")
    }

    @Test
    fun `a section of a device its author does not have in the room is dropped`() {
        forward(friends(Content(section = SectionContent()), device = FRIEND_LAPTOP))
        assertDropped("device")
    }

    @Test
    fun `a section named after a device of another member is dropped`() {
        forward(friends(Content(section = SectionContent()), device = id(17)))
        assertDropped("device")
    }

    @Test
    fun `a card outlives the device that wrote it`() {
        forward(friends(card("Nora"), device = FRIEND_LAPTOP))
        assertEquals("Nora", heldCard())
    }

    @Test
    fun `a forward inside a forward is dropped`() {
        forward(friends(Content(forwards = Forwards(listOf(friends(card("nested")))))))
        assertDropped("kind")
    }

    @Test
    fun `a forwarded deletion marker is dropped`() {
        forward(friends(Content(tombstone = Tombstone(removed = card("Nora")))))
        assertDropped("kind")
    }

    @Test
    fun `bodies outside the listed kinds are dropped`() {
        val bodies = listOf(
            Content(account = AccountEntry(name = "main_card")),
            Content(scene = SceneDrawing(tile = "pet")),
            Content(tile_view = TileView(tile = "pet")),
            Content(tile_snapshot = TileSnapshot(tile = "pet")),
            Content(tile_touches = TileTouches(owner = ME, tile = "pet")),
            Content(),
            null,
        )
        forward(*bodies.map { friends(it) }.toTypedArray())

        assertEquals(emptyList(), held().map { it.key })
        assertDropped("kind", times = bodies.size)
    }

    @Test
    fun `an original time later than the message or absent is dropped, the same time is not`() {
        forward(friends(card("future"), at = NOW + 1.milliseconds), friends(card("timeless"), at = null))
        assertEquals(emptyList(), held().map { it.key })
        assertDropped("time", times = 2)

        forward(friends(card("now"), at = NOW))
        assertEquals("now", heldCard())
    }

    @Test
    fun `an original seq that is not before the message is dropped`() {
        forward(friends(card("a"), seq = FORWARD_SEQ), friends(card("b"), seq = Long.MAX_VALUE), friends(card("c"), seq = 0))
        assertEquals(emptyList(), held().map { it.key })
        assertDropped("seq", times = 3)
    }

    @Test
    fun `a forward of this device leaves nothing in its own store`() {
        val sent = Content(forwards = Forwards(listOf(friends(card("Nora")))))
        mls.writeRows(intake().rows(GROUP.toByteArray(), LogEvent(FORWARD_SEQ, NOW, Processed.OwnMessage(leaf(ME, id(13)), sent.encode()))))

        assertEquals(emptyList(), held().map { it.key })
        assertEquals(emptyList(), log.events)
    }

    @Test
    fun `a body this build does not know is dropped`() {
        val bodyOfField60 = ByteString.of(0xE2.toByte(), 0x03, 0x00)
        receive(Content.ADAPTER.decode(bodyOfField60), HOST, id(13), FORWARD_SEQ)
        assertRefused("content_unknown_body")
    }

    @Test
    fun `a dropped item leaves the rest of the message`() {
        forward(friends(card("gone"), author = id(40)), friends(card("Nora")))
        assertEquals("Nora", heldCard())
    }

    @Test
    fun `a forward never replaces what the author wrote`() {
        friendWrites(card("own words"), seq = 5)
        forward(friends(card("forged"), seq = 50))
        assertEquals("own words", heldCard())
    }

    @Test
    fun `a forward does not bring back what the author deleted`() {
        friendWrites(Content(tombstone = Tombstone(removed = card("Nora"))), seq = 5)
        forward(friends(card("Nora"), seq = 50))
        assertEquals("card", held().single().content.tombstone?.removed?.let(::objectKey))
    }

    @Test
    fun `a write of the author replaces a forward and keeps nothing of it`() {
        forward(friends(card("forged"), seq = 50))
        friendWrites(card("own words"), seq = 101)

        val written = held().single()
        assertEquals("own words", written.content.card?.name)
        assertEquals(listOf(101L, 101L), listOf(written.seq, written.firstSeq))
        assertEquals(NOW, written.firstReceivedAt)
        assertEquals(false, written.forwarded)
    }

    @Test
    fun `a repeat of the author replaces a forward with a higher seq`() {
        forward(friends(card("forged"), seq = 50))
        friendWrites(card("own words").copy(repeats_seq = 20), seq = 101)
        assertEquals("own words", heldCard())
    }

    @Test
    fun `between two forwards the higher original seq wins in either order`() {
        forward(friends(card("newer"), seq = 50))
        forward(friends(card("older"), seq = 40), seq = 101)
        assertEquals("newer", heldCard())
        forward(friends(card("newest"), seq = 60), seq = 102)
        assertEquals("newest", heldCard())
    }

    @Test
    fun `two items for one object in one message leave the one with the higher original seq`() {
        forward(friends(card("newer"), seq = 50), friends(card("older"), seq = 40, device = FRIEND_LAPTOP))
        assertEquals("newer", heldCard())
    }
}
