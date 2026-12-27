package app.fresence.model

import fresence.content.v1.Content
import fresence.content.v1.Ink
import fresence.content.v1.Note
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import fresence.local.v1.Config
import okio.Buffer
import okio.ByteString.Companion.encodeUtf8
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

internal fun sticker(id: Int, items: List<StickerItem> = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText("hi", 500, 500, 120)))) = Sticker(
    id = ByteArray(STICKER_ID_BYTES) { id.toByte() }.toByteString(),
    made_at = com.squareup.wire.Instant.ofEpochSecond(1_800_000_000, 0),
    paper = Paper.PAPER_YELLOW,
    items = items,
)

class StickersTest {
    private fun AppModel.canTearSticker(room: RoomId, owner: AccountId): Boolean = me?.let { stickerStacks(room)[owner]?.canTear(it.account, owner) } == true

    @Test
    fun `only the owner or author of the top sticker may tear it`() {
        val room = RoomId("room".encodeUtf8())
        val author = AccountId("author".encodeUtf8())
        val owner = AccountId("owner".encodeUtf8())
        val stranger = AccountId("stranger".encodeUtf8())
        val members = listOf(author, owner, stranger).map { MemberView(it, false, 0) }
        val own = Me(author, DeviceId("device".encodeUtf8()), emptyList(), AccountContent(), 1, null)
        val base = AppModel.initial(Config()).copy(
            me = own,
            rooms = listOf(
                RoomView(room, RoomName("Room"), members, emptyList(), false, false),
            ),
        )
        var seq = 0L
        fun note(by: AccountId, id: Int, pending: Boolean = false): FeedEntry {
            val made = sticker(id)
            val at = Instant.fromEpochSeconds(1_800_000_000 + ++seq)
            val content = Content(note = Note(target = owner.bytes, sticker = made))
            return FeedEntry(by, made.id, seq, if (pending) 0 else seq, at, at, content, pending)
        }
        fun stack(vararg notes: FeedEntry) = base.copy(feed = mapOf(room to notes.toList()))
        val buried = note(author, 4)
        val theirs = note(stranger, 2)
        val mine = note(author, 1)

        assertTrue(stack(theirs, mine).canTearSticker(room, owner))
        assertFalse(stack(buried, theirs).canTearSticker(room, owner))
        assertTrue(stack(theirs).copy(me = own.copy(account = owner)).canTearSticker(room, owner))
        assertFalse(base.copy(me = own.copy(account = owner)).canTearSticker(room, owner))
        assertFalse(stack().canTearSticker(room, owner))
        assertFalse(stack(theirs).canTearSticker(room, owner))
        assertFalse(stack(mine).copy(me = null).canTearSticker(room, owner))
        assertFalse(stack(mine).copy(rooms = emptyList()).canTearSticker(room, owner))
        assertTrue(stack(theirs, note(author, 3, pending = true)).canTearSticker(room, owner))
        val full = (10..19).map { note(stranger, it) }
        assertTrue(stack(*full.toTypedArray(), note(author, 3)).canTearSticker(room, owner))
    }

    private val drawing = listOf(
        Stroke(8, listOf(GridPoint(100, 100), GridPoint(400, 120), GridPoint(900, 900))),
        Stroke(3, listOf(GridPoint(0, 1000), GridPoint(1000, 0))),
        Stroke(5, listOf(GridPoint(500, 500))),
    )

    @Test
    fun `a drawing survives packing`() {
        val packed = packStrokes(drawing)

        assertEquals(drawing, unpackStrokes(packed))
        val made = sticker(1, listOf(StickerItem(ink = Ink.INK_RED, strokes = packed)))
        assertEquals(made, stickerOf(Sticker.ADAPTER.encodeByteString(made)))
    }

    @Test
    fun `points on a straight line within one grid unit collapse to its ends`() {
        val line = Stroke(4, (0..200).map { GridPoint(it * 5, 300 + it % 2) } + GridPoint(1000, 300))

        assertEquals(listOf(Stroke(4, listOf(GridPoint(0, 300), GridPoint(1000, 300)))), unpackStrokes(packStrokes(listOf(line))))
    }

    @Test
    fun `a corner is kept`() {
        val corner = Stroke(4, listOf(GridPoint(0, 0), GridPoint(250, 0), GridPoint(500, 0), GridPoint(500, 250), GridPoint(500, 500)))

        assertEquals(listOf(Stroke(4, listOf(GridPoint(0, 0), GridPoint(500, 0), GridPoint(500, 500)))), unpackStrokes(packStrokes(listOf(corner))))
    }

    @Test
    fun `a sticker over 4 KiB is refused`() {
        val text = "x".repeat(5 * 1024)
        val big = sticker(1, listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText(text, 10, 10, 50))))

        assertNull(stickerOf(Sticker.ADAPTER.encodeByteString(big)))
        assertEquals(false, big.isValid())
    }

    @Test
    fun `a sticker at 4 KiB passes and one byte over is refused`() {
        val base = sticker(1, listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText("x", 10, 10, 50))))
        val filler = "x".repeat(STICKER_MAX_BYTES - stickerSize(base) + 1)
        val full = base.copy(items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText(filler, 10, 10, 50))))
        val atLimit = full.copy(items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText(filler.drop(4), 10, 10, 50))))

        assertTrue(stickerSize(atLimit) <= STICKER_MAX_BYTES)
        assertTrue(atLimit.isValid())
        assertEquals(false, full.isValid())
    }

    @Test
    fun `a stroke reaches the edges of the sticker square past the grid`() {
        val edge = Stroke(4, listOf(GridPoint(-STICKER_BLEED, -STICKER_BLEED), GridPoint(STICKER_GRID + STICKER_BLEED, STICKER_GRID + STICKER_BLEED)))

        assertEquals(listOf(edge), unpackStrokes(packStrokes(listOf(edge))))
    }

    @Test
    fun `a point off the grid is refused`() {
        val off = Buffer().writeByte(4).writeByte(1).writeByte(0xb2).writeByte(0x12).writeByte(0).readByteString()

        assertNull(unpackStrokes(off))
        assertNull(stickerOf(Sticker.ADAPTER.encodeByteString(sticker(1, listOf(StickerItem(ink = Ink.INK_BLUE, strokes = off))))))
    }

    @Test
    fun `garbage bytes are refused`() {
        assertNull(stickerOf("not a sticker at all".encodeUtf8()))
        assertNull(stickerOf(ByteArray(64) { 0xff.toByte() }.toByteString()))
        assertNull(unpackStrokes(ByteArray(3) { 0xff.toByte() }.toByteString()))
    }

    @Test
    fun `unknown paper and ink are refused`() {
        assertNull(stickerOf(Sticker.ADAPTER.encodeByteString(sticker(1).copy(paper = Paper.PAPER_UNSPECIFIED))))
        val noInk = sticker(1, listOf(StickerItem(ink = Ink.INK_UNSPECIFIED, text = StickerText("hi", 1, 1, 10))))
        assertNull(stickerOf(Sticker.ADAPTER.encodeByteString(noInk)))
    }

    @Test
    fun `a sticker without items or with a short id is refused`() {
        assertNull(stickerOf(Sticker.ADAPTER.encodeByteString(sticker(1, emptyList()))))
        assertNull(stickerOf(Sticker.ADAPTER.encodeByteString(sticker(1).copy(id = "short".encodeUtf8()))))
        assertNotNull(stickerOf(Sticker.ADAPTER.encodeByteString(sticker(1))))
    }

    @Test
    fun `a sticker that claims nothing was drawn over the owners marks is refused`() {
        assertNotNull(stickerOf(Sticker.ADAPTER.encodeByteString(sticker(1).copy(owner_items = 0))))
        assertNull(stickerOf(Sticker.ADAPTER.encodeByteString(sticker(1).copy(owner_items = 1))))
        assertNull(stickerOf(Sticker.ADAPTER.encodeByteString(sticker(1).copy(owner_items = -1))))
    }
}
