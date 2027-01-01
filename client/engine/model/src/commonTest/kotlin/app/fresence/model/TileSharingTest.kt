package app.fresence.model

import app.fresence.protocol.OFF_CARD_TILES_MAX
import com.squareup.wire.Instant
import fresence.content.v1.AccountEntry
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.ChessTile
import fresence.content.v1.CustomTile
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.OpenTile
import fresence.content.v1.PlacedTile
import fresence.content.v1.ProgramTile
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import fresence.local.v1.Config
import okio.ByteString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant as Time

class TileSharingTest {
    private val sasha = ByteString.of(1)
    private val phone = ByteString.of(2)
    private val laptop = ByteString.of(3)
    private val home = ByteString.of(4)
    private val work = ByteString.of(5)
    private val chess = Widget(id = "chess", chess = ChessTile(ref = ElementRef("chess", phone)))
    private val water = Widget(id = "w", program = ProgramTile(tile = "water"))
    private val open = OpenTile(widget = chess, rooms = listOf(home, work), opened_at = Instant.ofEpochSecond(5, 0))
    private val account = AccountContent(open_tiles = mapOf("chess" to open))
    private val rooms = setOf(RoomId(home), RoomId(work))
    private val now = Time.parse("2027-01-01T12:00:00Z")

    @Test
    fun `a tile open without the card is an object of its own and reads back`() {
        val read = assembleEntries(account.entries.values.map { AccountEntry.ADAPTER.decode(AccountEntry.ADAPTER.encode(it)) })

        assertEquals(setOf("account/open_tiles/chess"), account.entries.keys)
        assertEquals(account, read)
        assertEquals(account, account.withContent(account.contentBlob))
    }

    @Test
    fun `a removed custom tile is open no more`() {
        val before = account.copy(custom_tiles = mapOf("water" to CustomTile()), open_tiles = account.open_tiles + ("w" to OpenTile(widget = water)))

        assertEquals(account, before.copy(custom_tiles = emptyMap()).withoutLeftovers(before))
    }

    @Test
    fun `a tile open to one room goes to that room only`() {
        val content = AccountContent(main_card = Card(layout = Layout(row = listOf(water)))).openedTo(listOf(RoomId(home)), chess, now)
        val card = cardFor(content, RoomId(home))

        assertEquals(listOf(chess), card.layout?.off_card)
        assertEquals(listOf(water), card.layout?.row)
        assertEquals(mapOf("chess" to setOf(RoomId(home)), "tile_water" to rooms), audience(content, rooms, DeviceId(phone), Config()) - "dnd")
        assertEquals(emptyList(), cardFor(content, RoomId(work)).layout?.off_card)
    }

    @Test
    fun `with no open tiles a room gets the layout as it is kept`() {
        val layout = Layout(row = listOf(water), detail = listOf(chess), style = "material@1")

        assertEquals(layout, cardFor(AccountContent(main_card = Card(layout = layout)), RoomId(home)).layout)
        assertEquals(null, cardFor(AccountContent(main_card = Card(name = "Ann")), RoomId(home)).layout)
    }

    @Test
    fun `another set leaves the open tiles and their programs alone`() {
        val program = TileProgram(name = "Water", code = "water")
        val worn = Layout(row = listOf(water))
        val set = SavedCard(name = "Water", layout = worn, tiles = mapOf("water" to program))
        val other = SavedCard(name = "Empty", layout = Layout(row = listOf(Widget(id = "t", text = TextTile(text = "hi")))))
        val before = AccountContent(main_card = Card(layout = worn), tiles = mapOf("water" to program), saved_cards = mapOf("a" to set, "b" to other))
            .openedTo(listOf(RoomId(home)), water, now)

        val brought = before.bringing("b", null, worn, KeptCard("kept", "Kept"), now)
        val after = brought.content.copy(main_card = Card(layout = brought.layout))

        assertEquals(before.open_tiles, after.open_tiles)
        assertEquals(before.tiles, after.tiles)
        assertEquals(listOf(water), cardFor(after, RoomId(home)).layout?.off_card)
    }

    @Test
    fun `the cards an account keeps never hold the open tiles`() {
        val projected = Layout(row = listOf(water), off_card = listOf(chess))
        val content = AccountContent(
            main_card = Card(layout = projected),
            room_cards = mapOf("aa" to Card(layout = projected)),
            saved_cards = mapOf("a" to SavedCard(layout = projected, used = projected)),
        )

        val kept = assembleEntries(content.entries.values)

        val layouts = listOf(kept.main_card?.layout, kept.room_cards["aa"]?.layout, kept.saved_cards["a"]?.layout, kept.saved_cards["a"]?.used)
        assertEquals(List(4) { Layout(row = listOf(water)) }, layouts)
    }

    @Test
    fun `a tile opened again keeps its place and one open to no room is closed`() {
        val later = now + 1.hours
        val first = AccountContent().openedTo(listOf(RoomId(home)), water, now)
        val wider = first.openedTo(rooms, water.copy(id = "again"), later)

        assertEquals(mapOf("again" to OpenTile(water.copy(id = "again"), listOf(home, work), now.toWire())), wider.open_tiles)
        assertEquals(emptyMap(), wider.openedTo(emptyList(), water, later).open_tiles)
    }

    @Test
    fun `a viewer reads the first twelve open tiles with their texts cut`() {
        val sent = List(OFF_CARD_TILES_MAX + 3) { Widget(id = "$it", label = "x".repeat(5_000)) }

        val read = checkNotNull(boundCard(Card(layout = Layout(off_card = sent))).layout).off_card

        assertEquals(sent.take(OFF_CARD_TILES_MAX).map { it.id }, read.map { it.id })
        assertTrue(read.all { it.label.length < 5_000 })
    }

    @Test
    fun `an open tile follows its program to another kind of widget`() {
        val scene = Widget(id = "s", scene = SceneTile(ref = ElementRef("tile_water", phone)))
        val program = TileProgram(name = "Water", code = "new")
        val content = AccountContent(tiles = mapOf("water" to program)).openedTo(rooms, scene, now)

        val moved = TileRebinding("water", StoredTile.Old(program), TileReads.ANY, phone, null, programName = "Water").onEveryCard(content)

        assertEquals(ProgramTile(tile = "water"), moved.open_tiles.values.single().widget?.program)
    }

    @Test
    fun `chess placed from one phone is the chess another device reads in another set`() {
        val placed = checkNotNull(chess.placedOf(sasha))
        val elsewhere = chess.copy(id = "other", chess = ChessTile(ref = ElementRef("chess", laptop)))

        assertEquals(PlacedTile(owner = sasha, kind = 16, from = listOf(ElementRef("chess")), widget = "chess"), placed)
        assertEquals(elsewhere, Layout(row = listOf(water), detail = listOf(elsewhere)).tileOf(placed))
        assertEquals(elsewhere, Layout(row = listOf(water), off_card = listOf(elsewhere)).tileOf(placed))
        assertEquals(null, Layout(row = listOf(water)).tileOf(placed))
    }

    @Test
    fun `a tile is placed by the readings of its devices`() {
        val battery = Widget(id = "b", battery = BatteryTile(listOf(phone), listOf(ElementRef("accessory:buds:battery", phone))))
        val cpu = Widget(id = "c", measure = MeasureTile(ref = ElementRef("cpu", laptop)))

        assertEquals(listOf(ElementRef("battery", phone), ElementRef("accessory:buds:battery")), battery.placedOf(sasha)?.from)
        assertEquals(listOf(ElementRef("cpu", laptop)), cpu.placedOf(sasha)?.from)
        assertEquals(PlacedTile(owner = sasha, kind = 21, widget = "t"), Widget(id = "t", text = TextTile(text = "hi")).placedOf(sasha))
        assertEquals(PlacedTile(owner = sasha, tile = "water"), water.placedOf(sasha))
        assertEquals(null, Widget(id = "later").placedOf(sasha))
    }
}
