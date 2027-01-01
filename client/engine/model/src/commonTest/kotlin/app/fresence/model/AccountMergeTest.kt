package app.fresence.model

import com.squareup.wire.Instant
import fresence.content.v1.Card
import fresence.content.v1.ClockTile
import fresence.content.v1.Color
import fresence.content.v1.Device
import fresence.content.v1.ElementRef
import fresence.content.v1.Incognito
import fresence.content.v1.IntegrationKey
import fresence.content.v1.Layout
import fresence.content.v1.PersonSettings
import fresence.content.v1.Place
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.toByteString
import kotlin.test.Test
import kotlin.test.assertEquals

class AccountMergeTest {
    private val base = AccountContent(
        main_card = Card(name = "Ann"),
        room_cards = mapOf("aa" to Card(name = "Work"), "bb" to Card(name = "Home")),
        feedback_devices = mapOf("f1" to "phone"),
    )

    @Test
    fun `edits of different fields both survive`() {
        val mine = base.copy(packs_hidden = listOf("lunch"))
        val theirs = base.copy(settings = PersonSettings(chess_user = "ann"))

        val merged = mergeContent(base, mine, theirs)

        assertEquals(listOf("lunch"), merged.packs_hidden)
        assertEquals(PersonSettings(chess_user = "ann"), merged.settings)
        assertEquals(base.main_card, merged.main_card)
    }

    @Test
    fun `each room card is its own field`() {
        val mine = base.copy(room_cards = base.room_cards + ("aa" to Card(name = "Work 2")))
        val theirs = base.copy(room_cards = base.room_cards + ("bb" to Card(name = "Home 2")) + ("cc" to Card(name = "New")))

        val merged = mergeContent(base, mine, theirs)

        assertEquals(mapOf("aa" to Card(name = "Work 2"), "bb" to Card(name = "Home 2"), "cc" to Card(name = "New")), merged.room_cards)
    }

    @Test
    fun `a card removed on one side stays removed and a card edited on the other side is kept`() {
        val mine = base.copy(room_cards = base.room_cards - "aa")
        val theirs = base.copy(room_cards = base.room_cards + ("bb" to Card(name = "Home 2")))

        assertEquals(mapOf("bb" to Card(name = "Home 2")), mergeContent(base, mine, theirs).room_cards)
    }

    @Test
    fun `when both change one field the saving edit wins`() {
        val mine = base.copy(packs_hidden = listOf("mine"))
        val theirs = base.copy(packs_hidden = listOf("theirs"))

        assertEquals(listOf("mine"), mergeContent(base, mine, theirs).packs_hidden)
    }

    private fun account(id: Int) = ByteArray(32) { id.toByte() }.toByteString()

    private fun own(key: String = "k") = IntegrationKey(provider = "iqair", key = key, added_at = Instant.ofEpochSecond(1_800_000_000, 0))

    @Test
    fun `a key removed on one device stays removed while another device edits it`() {
        val start = base.copy(keys = listOf(own("a")))
        val phone = start.copy(keys = emptyList())
        val laptop = start.copy(keys = listOf(own("b")))

        assertEquals(emptyList(), mergeContent(start, phone, laptop).keys)
        assertEquals(emptyList(), mergeContent(start, laptop, phone).keys)
    }

    @Test
    fun `a key added on one device survives an unrelated edit on another`() {
        val mine = base.copy(packs_hidden = listOf("lunch"))
        val theirs = base.copy(keys = listOf(own()))

        val merged = mergeContent(base, mine, theirs)

        assertEquals(theirs.keys, merged.keys)
        assertEquals(listOf("lunch"), merged.packs_hidden)
    }

    @Test
    fun `two slot secrets created at once settle on the stored one and an edit elsewhere keeps it`() {
        val stored = ByteArray(32) { 1 }.toByteString()
        val created = ByteArray(32) { 2 }.toByteString()

        val merged = mergeContent(base, base.copy(slot_secret = created), base.copy(slot_secret = stored))

        assertEquals(stored, merged.slot_secret)
        assertEquals(stored, mergeContent(base, base.copy(packs_hidden = listOf("x")), base.copy(slot_secret = stored)).slot_secret)
        assertEquals(created, mergeContent(base, base.copy(slot_secret = created), base).slot_secret)
    }

    @Test
    fun `an untouched side adopts the other side`() {
        val theirs = base.copy(main_card = Card(name = "Anna"), feedback_devices = base.feedback_devices + ("f2" to "desktop"))

        assertEquals(theirs, mergeContent(base, base, theirs))
    }

    private fun tile(id: String, col: Int, row: Int = 0, cols: Int = 1, rows: Int = 1, label: String = id, color: Color = Color.COLOR_UNSPECIFIED) =
        Widget(id = id, label = label, color = color, place = Place(col = col, row = row, cols = cols, rows = rows))

    private fun card(vararg row: Widget, detail: List<Widget> = emptyList()) = Card(name = "Ann", layout = Layout(row = row.toList(), detail = detail))

    private fun Card.row() = layout?.row.orEmpty()

    @Test
    fun `a style put on the card survives a tile added elsewhere`() {
        val start = card(tile("clock", 0))
        val mine = start.copy(layout = start.layout!!.copy(style = "material@1"))
        val newest = card(tile("clock", 0), tile("new", 1))

        assertEquals("material@1", mergeCard(start, mine, newest)?.layout?.style)
        assertEquals("material@1", mergeCard(start, newest, mine)?.layout?.style)
    }

    private fun Card.detail() = layout?.detail.orEmpty()

    private fun Card.cols() = row().associate { it.id to it.place?.col }

    @Test
    fun `name, incognito, devices and clock look changed elsewhere survive an added tile`() {
        val clock = tile("clock", 0).copy(clock = ClockTile())
        val start = card(clock)
        val mine = card(clock, tile("new", 1))
        val look = clock.copy(color = Color.COLOR_TERTIARY)
        val newest = card(look).copy(
            name = "Anna",
            incognito = Incognito(note = "away"),
            devices = listOf(Device(name = "Pixel")),
            unknownFields = byteArrayOf(-6, 1, 1, 7).toByteString(),
        )

        val merged = mergeCard(start, mine, newest)

        assertEquals(newest.copy(layout = Layout(row = listOf(look, tile("new", 1)))), merged)
    }

    @Test
    fun `name, incognito and devices changed on this device are applied over the newest card`() {
        val start = card(tile("a", 0))
        val mine = start.copy(name = "Mine", incognito = Incognito(note = "busy"), devices = listOf(Device(name = "Mac")))
        val newest = start.copy(name = "Theirs")

        assertEquals(mine, mergeCard(start, mine, newest))
    }

    @Test
    fun `an untouched card takes the newest one whole`() {
        val start = card(tile("a", 0), detail = listOf(tile("b", 0)))
        val newest = card(tile("b", 2), detail = listOf(tile("a", 1, 1), tile("c", 0)))

        assertEquals(newest, mergeCard(start, start, newest))
    }

    @Test
    fun `a tile changed on both sides takes mine`() {
        val start = card(tile("a", 0))
        val mine = card(tile("a", 1, label = "mine"))
        val newest = card(tile("a", 2, label = "theirs"))

        assertEquals(mine, mergeCard(start, mine, newest))
    }

    @Test
    fun `a removal beats an edit of the other side`() {
        val start = card(tile("a", 0), tile("b", 1))
        val mine = card(tile("b", 1, label = "mine"))
        val newest = card(tile("a", 0, label = "theirs"))

        assertEquals(card(), mergeCard(start, mine, newest))
    }

    @Test
    fun `a move here and a new look elsewhere both apply to one tile`() {
        val start = card(tile("a", 0))
        val moved = card(tile("a", 2))
        val painted = card(tile("a", 0, color = Color.COLOR_TERTIARY))

        val both = card(tile("a", 2, color = Color.COLOR_TERTIARY))
        assertEquals(both, mergeCard(start, moved, painted))
        assertEquals(both, mergeCard(start, painted, moved))
    }

    private fun Widget.reading(element: String, device: Int) = copy(scene = SceneTile(ref = ElementRef(element = element, device = account(device))))

    @Test
    fun `a restyle here keeps the device a tile was moved to elsewhere`() {
        val start = card(tile("a", 0).reading("tile:x", 1))
        val restyled = card(tile("a", 0, label = "mine").reading("tile:x", 1))
        val moved = card(tile("a", 0).reading("tile:x", 2))

        val both = card(tile("a", 0, label = "mine").reading("tile:x", 2))
        assertEquals(both, mergeCard(start, restyled, moved))
        assertEquals(both, mergeCard(start, moved, restyled))
    }

    @Test
    fun `a device goes with its element when the other side picked another one`() {
        val start = card(tile("a", 0).reading("tile:x", 1))
        val moved = card(tile("a", 0).reading("tile:x", 2))
        val replaced = card(tile("a", 0).reading("tile:y", 3))

        assertEquals(replaced, mergeCard(start, replaced, moved))
        assertEquals(moved, mergeCard(start, moved, replaced))
    }

    @Test
    fun `a swap of two tiles applies`() {
        val start = card(tile("a", 0), tile("b", 1))
        val mine = card(tile("a", 1), tile("b", 0))
        val newest = card(tile("a", 0, label = "theirs"), tile("b", 1))

        val merged = mergeCard(start, mine, newest)

        assertEquals(mapOf<String, Int?>("a" to 1, "b" to 0), merged.cols())
        assertEquals("theirs", merged.row().first { it.id == "a" }.label)
    }

    @Test
    fun `a move onto a taken cell is not applied and the rest of the edit is`() {
        val start = card(tile("a", 0))
        val mine = card(tile("a", 3, label = "mine"))
        val newest = card(tile("a", 0), tile("c", 3))

        assertEquals(card(tile("a", 0, label = "mine"), tile("c", 3)), mergeCard(start, mine, newest))
    }

    @Test
    fun `a blocked move also blocks the move into the cell it left`() {
        val start = card(tile("a", 0), tile("b", 1))
        val mine = card(tile("a", 1), tile("b", 2))
        val newest = card(tile("a", 0), tile("b", 1), tile("c", 2))

        assertEquals(newest, mergeCard(start, mine, newest))
    }

    @Test
    fun `a move between the grids applies`() {
        val start = card(tile("a", 0), tile("b", 1))
        val mine = card(tile("b", 1), detail = listOf(tile("a", 2, 3)))
        val newest = card(tile("a", 0, label = "theirs"), tile("b", 1))

        val merged = mergeCard(start, mine, newest)

        assertEquals(listOf(tile("b", 1)), merged.row())
        assertEquals(listOf(tile("a", 2, 3, label = "theirs")), merged.detail())
    }

    @Test
    fun `an added tile takes the first free cell when its own is taken`() {
        val start = card()
        val mine = card(tile("new", 0), detail = listOf(tile("wide", 0, cols = 2, rows = 2)))
        val newest = card(tile("c", 0), tile("d", 1), detail = listOf(tile("e", 0)))

        val merged = mergeCard(start, mine, newest)

        assertEquals(listOf(tile("c", 0), tile("d", 1), tile("new", 2)), merged.row())
        assertEquals(listOf(tile("e", 0), tile("wide", 1, cols = 2, rows = 2)), merged.detail())
    }

    @Test
    fun `an added tile with a free cell of its own keeps it when another is displaced`() {
        val start = card()
        val mine = card(tile("first", 0), tile("second", 1))
        val newest = card(tile("c", 0))

        assertEquals(mapOf<String, Int?>("c" to 0, "first" to 2, "second" to 1), mergeCard(start, mine, newest).cols())
    }

    @Test
    fun `an added tile with no free cell is left out`() {
        val start = card()
        val newest = card(tile("c", 0, cols = 4))

        assertEquals(newest, mergeCard(start, card(tile("new", 0)), newest))
    }

    @Test
    fun `a layout with an empty or repeated tile id is taken whole from the side that changed it`() {
        for (bad in listOf(card(tile("", 0)), card(tile("a", 0), detail = listOf(tile("a", 0))))) {
            val newest = card(tile("b", 1)).copy(name = "Anna")
            val edited = card(tile("c", 2))

            assertEquals(newest, mergeCard(bad, bad, newest))
            assertEquals(newest.copy(layout = edited.layout), mergeCard(bad, edited, newest))
            assertEquals(newest.copy(layout = bad.layout), mergeCard(card(), bad, newest))
        }
    }
}
