package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.WidgetKind
import app.fresence.model.WidgetState
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.sceneElement
import app.fresence.model.toWire
import app.fresence.ui.factory.TileArrival
import fresence.content.v1.BatteryTile
import fresence.content.v1.ComputerTile
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.Place
import fresence.content.v1.ProgramTile
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant

private val SMALL = TileSize(2, 2)
private val WIDE = TileSize(4, 1)

class MadeTileArrivalTest {
    private var card = Layout()

    private val selection = EditorSelection(GridKind.ROW) {}

    private var undo: UndoEntry.Tiles? = null

    private fun apply(edit: EditorEdit.Tiles) {
        val before = card
        card = checkNotNull(card.applying(edit.before, edit.after))
        edit.offer?.let { undo = UndoEntry.Tiles(EditorScope.Main, before, card, it) }
    }

    private fun arrive(ref: ElementRef, size: TileSize, from: String? = null, undoable: Boolean = false, lookOf: String? = null, programName: String? = null) {
        val editing = CardEditing(
            card,
            emptyList(),
            "",
            GridKind.ROW,
            selection,
            { if (it is EditorEdit.Tiles) apply(it) },
        ) { "mine".encodeUtf8() }
        editing.receive(TileArrival("", ref, size, from = from, undoable = undoable, lookOf = lookOf, programName = programName))
    }

    private fun ref(tile: String, device: String = "") = ElementRef(element = TILE_PREFIX + tile, device = device.encodeUtf8())

    @Test
    fun aMadeTileIsDrawnInTheGalleryByItsOwnScene() {
        val now = Instant.fromEpochSeconds(1_800_000_000)
        val drawing = SceneDrawing(cols = 2, rows = 2, scene = Scene(), observed_at = now.toWire())
        val drawn = SampleElements(emptyMap()).withElement(checkNotNull(sceneElement("coffee", listOf(drawing))), now)
        val offered = checkNotNull(newTile(WidgetKind.SCENE, TILE_PREFIX + "coffee", device = "mine".encodeUtf8()))

        assertIs<WidgetState.Shown>(previewTile(offered, drawn, now).state)
    }

    @Test
    fun aMadeTileLandsOnTheCardAtItsSize() {
        arrive(ref("coffee"), SMALL)

        val tile = card.detail.single()
        assertEquals(ref("coffee"), tile.scene?.ref)
        assertEquals(2 to 2, tile.place?.cols to tile.place?.rows)
        assertEquals(emptyList(), card.row)
    }

    @Test
    fun aSecondTileOfTheUsersDoesNotTakeThePlaceOfTheFirst() {
        arrive(ref("coffee"), SMALL)
        arrive(ref("water"), SMALL)

        assertEquals(listOf(ref("coffee"), ref("water")), card.detail.map { it.scene?.ref })
    }

    @Test
    fun aTileOfTheNewApiLandsAsAProgramWidgetAndIsUpdatedInPlace() {
        arrive(ref("coffee", "desk"), SMALL, programName = "Coffee")

        val placed = card.detail.single()
        assertEquals(ProgramTile(tile = "coffee"), placed.program)
        assertEquals(null, placed.scene)
        assertEquals("Coffee", placed.label)

        arrive(ref("coffee"), WIDE, from = placed.id, programName = "Espresso")
        assertEquals(placed.copy(label = "Espresso", place = card.detail.single().place), card.detail.single())

        arrive(ref("coffee", "desk"), WIDE, from = placed.id)
        assertEquals(SceneTile(ref = ref("coffee", "desk")) to null, card.detail.single().let { it.scene to it.program })
    }

    @Test
    fun aTileOpenedFromTheCardIsUpdatedWhereItIs() {
        arrive(ref("coffee"), SMALL)
        val placed = card.detail.single()

        arrive(ref("coffee", "desk"), WIDE, from = placed.id)

        val tile = card.detail.single()
        assertEquals(placed.id, tile.id)
        assertEquals(ref("coffee", "desk"), tile.scene?.ref)
        assertEquals(4 to 1, tile.place?.cols to tile.place?.rows)
    }

    private val battery = Widget(
        id = "battery",
        place = Place(col = 2, row = 0, cols = 2, rows = 2),
        label = "Mine",
        battery = BatteryTile(devices = listOf("mine", "phone", "tablet").map { it.encodeUtf8() }),
    )

    @Test
    fun aRemadeBatteryTileKeepsItsKindPlaceAndSettings() {
        card = Layout(detail = listOf(battery))

        arrive(ref("bars", "mine"), WIDE, from = battery.id, lookOf = "battery")

        assertEquals(battery.copy(drawn = SceneTile(ref = ref("bars", "mine"))), card.detail.single())
    }

    @Test
    fun aLookOfABatteryTileThatListsNoDeviceYetGoesOnItAndNotBesideIt() {
        val onAComputerWithNoBattery = battery.copy(battery = BatteryTile())
        card = Layout(detail = listOf(onAComputerWithNoBattery))

        arrive(ref("bars", "mine"), WIDE, from = battery.id, lookOf = "battery")

        assertEquals(onAComputerWithNoBattery.copy(drawn = SceneTile(ref = ref("bars", "mine"))), card.detail.single())
        assertEquals(emptyList(), card.row)
    }

    @Test
    fun aRemadeComputerTileKeepsItsRowsAlsoWhileItHasNoDevice() {
        val load = Widget(id = "load", place = Place(cols = 2, rows = 1), computer = ComputerTile(elements = listOf("cpu", "disk")))
        card = Layout(row = listOf(load))

        arrive(ref("bars", "mine"), WIDE, from = load.id, lookOf = "computer")

        assertEquals(load.copy(drawn = SceneTile(ref = ref("bars", "mine"))), card.row.single())
    }

    @Test
    fun aRemadeStepsTileStaysOnTheNewestDeviceAndADateGetsItsTileBeside() {
        val steps = Widget(id = "steps", place = Place(cols = 2, rows = 1), measure = MeasureTile(ref = ElementRef(element = "steps")))
        card = Layout(row = listOf(steps))
        arrive(ref("bars", "mine"), WIDE, from = steps.id, lookOf = "measure")
        assertEquals(steps.copy(drawn = SceneTile(ref = ref("bars", "mine"))), card.row.single())

        val date = steps.copy(measure = MeasureTile(day = "2027-01-01"))
        card = Layout(row = listOf(date))
        arrive(ref("bars", "mine"), WIDE, from = date.id, lookOf = "measure")
        assertTrue(date in card.row + card.detail)
    }

    @Test
    fun aLookOfAnotherKindGoesBesideItsTile() {
        card = Layout(detail = listOf(battery))

        arrive(ref("bars", "mine"), WIDE, from = battery.id, lookOf = "computer")

        assertEquals(battery, card.detail.single())
        assertEquals(ref("bars", "mine"), card.row.single { it.computer != null }.drawn?.ref)
    }

    @Test
    fun undoOfALookBringsThePlainTileBack() {
        val before = Layout(detail = listOf(battery))
        card = before
        arrive(ref("bars", "mine"), SMALL, from = battery.id, undoable = true, lookOf = "battery")

        card = checkNotNull(undo).over(card)

        assertEquals(before, card)
    }

    @Test
    fun aRemakeThatIsNoLookOfItsTileGoesBesideIt() {
        val weather = checkNotNull(newTile(WidgetKind.WEATHER, null)).at(0, 0, 2, 2).copy(id = "weather", label = "Home")
        card = Layout(detail = listOf(weather, battery))

        arrive(ref("sky"), SMALL, from = weather.id)
        arrive(ref("bars"), SMALL, from = battery.id)

        assertEquals(listOf(weather, battery), card.detail.take(2))
        assertEquals(listOf(ref("sky"), ref("bars")), card.detail.drop(2).map { it.scene?.ref })
    }

    @Test
    fun aLookWithNoTileOfItsKindComesWithABuiltInOne() {
        arrive(ref("bars", "mine"), SMALL, lookOf = "battery")

        val tile = card.row.single()
        assertEquals(BatteryTile(devices = listOf("mine".encodeUtf8())), tile.battery)
        assertEquals(ref("bars", "mine"), tile.drawn?.ref)
    }
}
