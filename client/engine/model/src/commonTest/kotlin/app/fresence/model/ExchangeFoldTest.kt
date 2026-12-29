package app.fresence.model

import fresence.content.v1.Answer
import fresence.content.v1.Content
import fresence.content.v1.Exchange
import fresence.content.v1.Note
import fresence.content.v1.Photo
import fresence.content.v1.PhotoAnswer
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class ExchangeFoldTest {
    private val anna = AccountId("anna".encodeUtf8())
    private val boris = AccountId("boris".encodeUtf8())
    private val lesha = AccountId("lesha".encodeUtf8())
    private val members: Map<AccountId, Long> = mapOf(anna to 1, boris to 2, lesha to 3)
    private val start = Instant.parse("2027-02-01T12:00:00Z")

    private fun photo(id: String, key: ByteString = ByteArray(32) { 1 }.toByteString()) = Photo(media_id = id.encodeUtf8(), key = key)

    private fun entry(author: AccountId, slot: ByteString, seq: Long, content: Content) =
        FeedEntry(author, slot, seq, seq, start, start, content, pending = false)

    private fun note(id: Int, author: AccountId = anna, change: (Note) -> Note = { it }) = entry(
        author,
        sticker(id).id,
        id.toLong(),
        Content(note = change(Note(target = lesha.bytes, sticker = sticker(id), target_since_epoch = 3))),
    )

    private fun exchange(id: Int, photo: Photo = photo("sender"), endsAt: Instant? = start + 7.days) =
        note(id) { it.copy(exchange = Exchange(photo), ends_at = endsAt?.toWire()) }

    private fun answer(to: Int, photo: Photo = photo("friend"), by: AccountId = lesha, author: AccountId = anna) = entry(
        by,
        "answer/$to".encodeUtf8(),
        100L + to,
        Content(answer = Answer(author = author.bytes, sticker = sticker(to).id, photo = PhotoAnswer(photo))),
    )

    private fun stack(vararg entries: FeedEntry, of: Map<AccountId, Long> = members) = foldStickers(entries.toList(), of)[lesha] ?: StickerStack()

    private fun exchangeOf(vararg entries: FeedEntry) = stack(*entries).shown.single().exchange

    @Test
    fun `an exchange is closed until its target answers`() {
        assertEquals(StickerExchange(photo("sender")), exchangeOf(exchange(1)))
        assertEquals(false, exchangeOf(exchange(1))?.opened)

        val opened = exchangeOf(exchange(1), answer(1))
        assertEquals(StickerExchange(photo("sender"), ExchangeAnswer(photo("friend"), start, pending = false)), opened)
        assertEquals(true, opened?.opened)
    }

    @Test
    fun `an answer by another member or to another author's sticker opens nothing`() {
        assertEquals(false, exchangeOf(exchange(1), answer(1, by = boris), answer(1, by = anna), answer(1, author = boris))?.opened)
    }

    @Test
    fun `an answer that has not reached the room does not open the exchange`() {
        val waiting = exchangeOf(exchange(1), answer(1).copy(pending = true))

        assertEquals(true, waiting?.answer?.pending)
        assertEquals(false, waiting?.opened)
    }

    @Test
    fun `a closed photo is held by its sender alone until the answer is in the room`() {
        fun held(vararg entries: FeedEntry) =
            listOf(anna, lesha, boris).map { viewer -> stack(*entries).shown.single().photosFor(viewer).map { it.media_id.utf8() } }

        assertEquals(listOf(listOf("sender"), emptyList(), emptyList()), held(exchange(1)))
        assertEquals(listOf("friend"), held(exchange(1), answer(1).copy(pending = true))[1])
        assertEquals(List(3) { listOf("sender", "friend") }, held(exchange(1), answer(1)))
        assertEquals(List(3) { emptyList() }, held(note(1)))
    }

    @Test
    fun `an answer whose photo cannot be read opens nothing`() {
        val shortKey = photo("friend", key = "0102".decodeHex())

        assertEquals(listOf(false, false), listOf(shortKey, photo("")).map { exchangeOf(exchange(1), answer(1, it))?.opened })
    }

    @Test
    fun `an answer without its note shows nothing and an answer to a plain sticker leaves it plain`() {
        assertEquals(StickerStack(), stack(answer(1)))
        assertNull(exchangeOf(note(1), answer(1)))
    }

    @Test
    fun `an exchange and its answer go when the target joins again`() {
        assertEquals(StickerStack(), stack(exchange(1), answer(1), of = members + (lesha to 40L)))
    }

    @Test
    fun `an exchange without a readable photo is a plain sticker that still ends after seven days`() {
        val broken = exchange(1, photo = photo(""), endsAt = null)

        assertNull(exchangeOf(broken))
        assertEquals(start + 7.days, broken.noteEndsAt())
    }

    @Test
    fun `an exchange lasts seven days at most from the time the room received it`() {
        assertEquals(start + 7.days, exchange(1, endsAt = start + 30.days).noteEndsAt())
        assertEquals(start + 7.days, exchange(1, endsAt = null).noteEndsAt())
        assertEquals(start + 5.hours, exchange(1, endsAt = start + 5.hours).noteEndsAt())
    }

    @Test
    fun `a repeat or a forward of an exchange does not make it last longer`() {
        val made = sticker(1).made_at!!.toInstant()
        val late = exchange(1, endsAt = null).copy(firstReceivedAt = made + 3.days)

        assertEquals(listOf(made + 7.days, made + 7.days), listOf(late.copy(forwarded = true), late.copy(seq = 50)).map { it.noteEndsAt() })
    }

    @Test
    fun `a sticker of a later mechanic shows its text until its end`() {
        val later = note(1) { it.copy(ends_at = (start + 1.hours).toWire(), unknownFields = "aa0600".decodeHex()) }

        fun shown(at: Instant) = foldStickers(listOf(later, answer(1)).standingAt(at), members)[lesha]?.shown.orEmpty()

        val stuck = shown(start + 1.hours - 1.seconds).single()
        assertEquals("hi", stuck.sticker.items.single().text?.text)
        assertNull(stuck.exchange)
        assertEquals(emptyList(), shown(start + 1.hours))
    }

    @Test
    fun `a note with no ask or an unknown one ends at its own time alone`() {
        val month = start + 30.days
        val unknown = note(1) { it.copy(ends_at = month.toWire(), unknownFields = "aa0600".decodeHex()) }

        assertNull(note(1).noteEndsAt())
        assertEquals(listOf(month, month), listOf(note(1) { it.copy(ends_at = month.toWire()) }, unknown).map { it.noteEndsAt() })
    }

    @Test
    fun `the expiry of a photo ends nothing`() {
        val expired = photo("sender").copy(expires_at = (start - 1.days).toWire())
        val entries = listOf(exchange(1, photo = expired), answer(1, expired))

        assertEquals(entries, entries.standingAt(start))
        assertEquals(true, exchangeOf(*entries.toTypedArray())?.opened)
    }

    @Test
    fun `a note stands until the very moment it ends`() {
        val entries = listOf(exchange(1, endsAt = start + 1.hours))

        assertEquals(entries, entries.standingAt(start + 1.hours - 1.seconds))
        assertEquals(emptyList(), entries.standingAt(start + 1.hours))
    }

    @Test
    fun `an ended note takes none of the ten places of its author`() {
        val ended = exchange(1, endsAt = start + 1.hours)
        val entries = listOf(ended) + (2..11).map { note(it) }

        fun shown(at: Instant) = foldStickers(entries.standingAt(at), members).getValue(lesha).shown.map { it.sticker.id }

        assertEquals((1..10).map { sticker(it).id }, shown(start))
        assertEquals((2..11).map { sticker(it).id }, shown(start + 1.hours))
    }
}
