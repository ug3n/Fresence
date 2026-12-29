package app.fresence.model

import app.fresence.model.scene.programTile
import fresence.content.v1.BatteryTile
import fresence.content.v1.Card
import fresence.content.v1.Device
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import fresence.content.v1.TileProgram
import fresence.content.v1.Widget
import fresence.local.v1.Config
import okio.ByteString
import okio.ByteString.Companion.decodeHex
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.time.Instant

class TileLookTest {
    private val now = Instant.parse("2026-12-30T12:00:00Z")
    private val kept = KeptCard("mine", "My card")
    private val room = RoomId(ByteString.of(0xaa.toByte()))
    private val laptop = "laptop".encodeUtf8()
    private val phone = "phone".encodeUtf8()
    private val newerField = "980607".decodeHex()

    private val rows = TileProgram(name = "Rows", code = "rows")
    private val bars = TileProgram(name = "Bars", code = "bars")

    private fun look(tile: String = "rows", device: ByteString = laptop) = SceneTile(ref = ElementRef(element = "tile_$tile", device = device))

    private val battery = Widget(id = "b", place = Place(cols = 2, rows = 2), battery = BatteryTile(devices = listOf(laptop, phone)))
    private val looked = battery.copy(drawn = look())

    private fun shows(widget: Widget) = Layout(row = listOf(Widget(id = "r", text = TextTile(text = "hi"))), detail = listOf(widget))

    private val plain = SavedCard(name = "Plain", layout = Layout(row = listOf(Widget(id = "p", text = TextTile(text = "plain")))))

    private fun account(shown: Layout, tiles: Map<String, TileProgram>, vararg saved: Pair<String, SavedCard>) = AccountContent(
        main_card = Card(layout = shown),
        tiles = tiles,
        saved_cards = saved.toMap(),
        devices = listOf(Device(device_id = laptop), Device(device_id = phone)),
    )

    @Test
    fun aSavedCardShownAgainAfterAnotherSetHasItsLookAndItsProgram() {
        val shown = shows(looked)
        val away = account(shown, mapOf("rows" to rows), "plain" to plain).bringing("plain", null, shown, kept, now)
        assertEquals(mapOf("rows" to rows), away.content.saved_cards.getValue("mine").tiles)

        val back = away.content.copy(main_card = Card(layout = away.layout)).bringing("mine", null, away.layout, kept, now)

        assertEquals(looked, back.layout.detail.single())
        assertEquals(mapOf("rows" to rows), back.content.tiles)
    }

    @Test
    fun aLookThatComesInAsACopyIsDrawnByTheCopy() {
        val set = SavedCard(name = "Set", layout = shows(looked), tiles = mapOf("rows" to bars))
        val brought = account(shows(looked), mapOf("rows" to rows), "set" to set).bringing("set", room, null, kept, now)

        val copy = brought.layout.detail.single()
        val tile = checkNotNull(copy.programTile)
        assertNotEquals("rows", tile)
        assertEquals("rows", tile.tileOrigin)
        assertEquals(mapOf("rows" to rows, tile to bars), brought.content.tiles)
        assertEquals(battery, copy.copy(drawn = null))
    }

    @Test
    fun aCardWithALookIsNotTheSetWithThePlainTile() {
        val set = SavedCard(name = "Set", layout = shows(battery))

        assertNull(account(shows(looked), mapOf("rows" to rows), "set" to set).savedAs(shows(looked)))
    }

    private fun merged(base: Widget, mine: Widget, newest: Widget): Widget =
        mergeCard(Card(layout = shows(base)), Card(layout = shows(mine)), Card(layout = shows(newest))).layout!!.detail.single()

    @Test
    fun aRowTurnedOffAndALookPlacedAtOnceBothStay() {
        val oneRow = battery.copy(battery = BatteryTile(devices = listOf(laptop)))
        val both = oneRow.copy(drawn = look())

        assertEquals(both, merged(battery, oneRow, looked))
        assertEquals(both, merged(battery, looked, oneRow))
    }

    @Test
    fun aRowTurnedOffAndThePlainLookReturnedAtOnceBothStay() {
        val oneRow = looked.copy(battery = BatteryTile(devices = listOf(laptop)))
        val both = oneRow.copy(drawn = null)

        assertEquals(both, merged(looked, oneRow, battery))
        assertEquals(both, merged(looked, battery, oneRow))
    }

    @Test
    fun anOwnTilePutInThePlaceOfTheTileTakesNoLookWithIt() {
        val own = Widget(id = "b", place = battery.place, scene = look("other"))

        assertEquals(own, merged(battery, own, looked))
    }

    @Test
    fun aFieldOfANewerAppOutlivesAMoveAndAMerge() {
        val newer = battery.copy(unknownFields = newerField)
        val moved = battery.copy(place = Place(col = 2, cols = 2, rows = 2))
        val both = moved.copy(unknownFields = newerField)

        assertEquals(both, merged(battery, moved, newer))
        assertEquals(both, merged(battery, newer, moved))
        assertEquals(newerField, Widget.ADAPTER.decode(Widget.ADAPTER.encode(newer.copy(label = "mine"))).unknownFields)
    }

    @Test
    fun undoOfASettingKeepsTheDeviceTheLookMovedTo() {
        val labelled = looked.copy(label = "mine")
        val moved = labelled.copy(drawn = look(device = phone))

        assertEquals(looked.copy(drawn = look(device = phone)), takenBack(shows(looked), shows(labelled), shows(moved)).detail.single())
    }

    @Test
    fun theDrawingOfALookGoesToTheRoomsOfItsTile() {
        val reached = audience(account(shows(looked), mapOf("rows" to rows)), listOf(room), DeviceId(laptop), Config(detect_dnd = false))

        assertEquals(mapOf("battery" to setOf(room), "tile_rows" to setOf(room)), reached)
    }

    @Test
    fun aViewerCutsAnOverlongLookRef() {
        val overlong = look("x".repeat(10_000))
        val sent = Card(layout = Layout(row = listOf(Widget(scene = overlong)), detail = listOf(battery.copy(drawn = overlong))))
        val cut = boundCard(sent).layout!!

        assertNotEquals(overlong, cut.detail.single().drawn)
        assertEquals(cut.row.single().scene, cut.detail.single().drawn)
    }
}
