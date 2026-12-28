package app.fresence.model

import fresence.content.v1.Content
import fresence.content.v1.Hidden
import fresence.content.v1.HiddenOf
import fresence.content.v1.Note
import fresence.content.v1.Paper
import okio.ByteString
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class StickerFoldTest {
    private val anna = AccountId("anna".encodeUtf8())
    private val boris = AccountId("boris".encodeUtf8())
    private val lesha = AccountId("lesha".encodeUtf8())
    private val stranger = AccountId("stranger".encodeUtf8())
    private val members: Map<AccountId, Long> = mapOf(anna to 1, boris to 2, lesha to 3)
    private val start = Instant.parse("2026-11-13T12:00:00Z")
    private var seq = 0L

    private fun note(author: AccountId, id: Int, target: AccountId = lesha, pending: Boolean = false, slot: ByteString? = null): FeedEntry {
        val made = sticker(id)
        val at = if (pending) Long.MAX_VALUE else ++seq
        return FeedEntry(
            author = author,
            slot = slot ?: made.id,
            seq = if (pending) 0 else at,
            firstSeq = if (pending) 0 else at,
            receivedAt = start,
            firstReceivedAt = if (pending) start else start.plusSeconds(at),
            content = Content(note = Note(target = target.bytes, sticker = made, target_since_epoch = members[target] ?: 0)),
            pending = pending,
        )
    }

    private fun hidden(owner: AccountId, author: AccountId, vararg ids: Int) = FeedEntry(
        author = owner,
        slot = "hidden".encodeUtf8(),
        seq = ++seq,
        firstSeq = seq,
        receivedAt = start,
        firstReceivedAt = start,
        content = Content(hidden = Hidden(authors = listOf(HiddenOf(author = author.bytes, ids = ids.map { sticker(it).id })))),
        pending = false,
    )

    private fun Instant.plusSeconds(n: Long) = this + n.seconds

    private fun shown(entries: List<FeedEntry>, target: AccountId = lesha, of: Map<AccountId, Long> = members) =
        foldStickers(entries, of)[target]?.shown.orEmpty().map { it.sticker.id[0].toInt() and 0xff }

    private fun waiting(entries: List<FeedEntry>, target: AccountId = lesha) =
        foldStickers(entries, members)[target]?.waiting.orEmpty().map { it.sticker.id[0].toInt() and 0xff }

    @Test
    fun `a sticker by or on someone who is not a member is not shown`() {
        val entries = listOf(note(stranger, 1), note(anna, 2, target = stranger), note(anna, 3))

        assertEquals(listOf(3), shown(entries))
        assertEquals(emptyList(), shown(entries, target = stranger))
    }

    @Test
    fun `a sticker on its own author is not shown`() {
        assertEquals(emptyList(), shown(listOf(note(lesha, 1))))
    }

    @Test
    fun `a sticker that breaks the format or names another slot is not shown`() {
        val unpapered = sticker(1).copy(paper = Paper.PAPER_UNSPECIFIED)
        val broken = note(anna, 1).let { it.copy(content = Content(note = it.content.note!!.copy(sticker = unpapered))) }
        val elsewhere = note(anna, 2, slot = sticker(9).id)

        assertEquals(listOf(3), shown(listOf(broken, elsewhere, note(anna, 3))))
    }

    @Test
    fun `the stack is the first ten in server order and the rest wait`() {
        val entries = (1..12).map { note(if (it % 2 == 0) anna else boris, it) }

        assertEquals((1..10).toList(), shown(entries))
        assertEquals(listOf(11, 12), waiting(entries))
    }

    @Test
    fun `an edit keeps the place of the first put`() {
        val first = note(anna, 1)
        val second = note(boris, 2)
        val edited = first.copy(seq = ++seq)

        assertEquals(listOf(1, 2), shown(listOf(second, edited)))
    }

    @Test
    fun `one author fills the stack`() {
        assertEquals((1..10).toList(), shown((1..10).map { note(anna, it) }))
    }

    @Test
    fun `a flood counts the first ten of its author and never enters after a peel`() {
        val flood = (1..200).map { note(anna, it) }
        val later = note(boris, 201)

        assertEquals((1..10).toList(), shown(flood + later))
        assertEquals(listOf(201), waiting(flood + later))
        assertEquals(listOf(1) + (3..10) + 201, shown(flood + later + hidden(lesha, anna, 2)))
    }

    @Test
    fun `a forwarded repeat shows the time the sticker was made`() {
        val made = sticker(1).made_at!!.toInstant()
        val forwarded = note(anna, 1).copy(firstReceivedAt = made + 60.seconds, forwarded = true)

        assertEquals(listOf(made), foldStickers(listOf(forwarded), members).getValue(lesha).shown.map { it.at })
    }

    @Test
    fun `forwarded notes with low places do not push out what their author wrote`() {
        val forwarded = (1..10).map { note(anna, it).copy(forwarded = true) }
        val written = (11..18).map { note(anna, it) }

        assertEquals(listOf(1, 2) + (11..18), shown(forwarded + written))
        assertEquals(emptyList(), waiting(forwarded + written))
    }

    @Test
    fun `the owner's hidden ids leave the stack and only the owner's count`() {
        val entries = listOf(note(anna, 1), note(boris, 2), hidden(anna, boris, 2))

        assertEquals(listOf(1, 2), shown(entries))
        assertEquals(listOf(2), shown(entries + hidden(lesha, anna, 1)))
    }

    @Test
    fun `every hidden op of the owner counts`() {
        val other = hidden(lesha, anna, 2).copy(slot = "other".encodeUtf8())

        assertEquals(listOf(3), shown(listOf(note(anna, 1), note(anna, 2), note(boris, 3), hidden(lesha, anna, 1), other)))
    }

    @Test
    fun `two authors racing for the last place see the lower first seq win and the other enter after a peel`() {
        val nine = (1..9).map { note(boris, it) }
        val annas = note(anna, 10)
        val boriss = note(boris, 11)
        val race = nine + boriss + annas

        assertEquals((1..10).toList(), shown(race))
        assertEquals(listOf(11), waiting(race))
        assertEquals((2..11).toList(), shown(race + hidden(lesha, boris, 1)))
    }

    @Test
    fun `an own pending sticker goes after everything the server ordered`() {
        val pending = note(anna, 1, pending = true)

        assertEquals(listOf(2, 1), shown(listOf(pending, note(boris, 2))))
        assertTrue(foldStickers(listOf(pending), members)[lesha]!!.shown.single().pending)
    }

    @Test
    fun `a sticker naming an earlier join of its target is not shown`() {
        val old = note(anna, 1)
        val rejoined = members + (lesha to 40L)
        val fresh = note(anna, 2).let { it.copy(content = Content(note = it.content.note!!.copy(target_since_epoch = 40))) }

        assertEquals(listOf(2), shown(listOf(old, fresh), of = rejoined))
    }

    @Test
    fun `an id hidden under another author hides nothing`() {
        assertEquals(listOf(1), shown(listOf(note(anna, 1), hidden(lesha, boris, 1))))
    }

    @Test
    fun `a hidden op takes an id under its author once and refuses past the cap`() {
        val other = HiddenOf(author = boris.bytes, ids = listOf("other".encodeUtf8()))
        val one = Hidden(authors = listOf(other)).with(anna, sticker(1).id)!!

        assertEquals(listOf(other, HiddenOf(author = anna.bytes, ids = listOf(sticker(1).id))), one.authors)
        assertEquals(one, one.with(anna, sticker(1).id))
        val full = Hidden(authors = listOf(HiddenOf(author = anna.bytes, ids = (1..HIDDEN_MAX_IDS).map { sticker(it).id })))
        assertNull(full.with(boris, sticker(2000).id))
    }

    @Test
    fun `pruning drops ids their author tombstoned and the groups of departed authors`() {
        val hidden = Hidden(
            authors = listOf(
                HiddenOf(author = anna.bytes, ids = listOf(sticker(1).id, sticker(2).id)),
                HiddenOf(author = stranger.bytes, ids = listOf(sticker(3).id)),
            ),
        )
        val tombstones = setOf(anna to sticker(1).id, boris to sticker(2).id)

        val pruned = hidden.pruned(members.keys) { author, id -> (author to id) in tombstones }

        assertEquals(listOf(HiddenOf(author = anna.bytes, ids = listOf(sticker(2).id))), pruned.authors)
    }

    @Test
    fun `a full stack refuses a new sticker`() {
        val stacks = foldStickers((1..10).map { note(anna, it) }, members)

        assertTrue(stacks.getValue(lesha).full)
        assertEquals(false, foldStickers((1..9).map { note(anna, it) }, members).getValue(lesha).full)
    }
}
