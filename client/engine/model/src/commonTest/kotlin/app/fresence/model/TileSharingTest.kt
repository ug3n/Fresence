package app.fresence.model

import com.squareup.wire.Instant
import fresence.content.v1.AccountEntry
import fresence.content.v1.BatteryTile
import fresence.content.v1.ChessTile
import fresence.content.v1.CustomTile
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.OpenTile
import fresence.content.v1.PlacedTile
import fresence.content.v1.ProgramTile
import fresence.content.v1.TextTile
import fresence.content.v1.Widget
import okio.ByteString
import kotlin.test.Test
import kotlin.test.assertEquals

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
