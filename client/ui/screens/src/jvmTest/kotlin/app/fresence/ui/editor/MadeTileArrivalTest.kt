package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.WidgetKind
import app.fresence.model.WidgetState
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.sceneElement
import app.fresence.model.toWire
import app.fresence.ui.factory.TileArrival
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Scene
import fresence.content.v1.SceneDrawing
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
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

    private fun arrive(ref: ElementRef, size: TileSize, from: String? = null, undoable: Boolean = false) {
        val editing = CardEditing(
            card,
            emptyList(),
            "",
            GridKind.ROW,
            selection,
            { if (it is EditorEdit.Tiles) apply(it) },
        ) { "mine".encodeUtf8() }
        editing.receive(TileArrival("", ref, size, from = from, undoable = undoable))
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
    fun aTileMadeInTheFactoryLandsOnTheCardAtItsSize() {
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
    fun aTileOpenedFromTheCardIsUpdatedWhereItIs() {
        arrive(ref("coffee"), SMALL)
        val placed = card.detail.single()

        arrive(ref("coffee", "desk"), WIDE, from = placed.id)

        val tile = card.detail.single()
        assertEquals(placed.id, tile.id)
        assertEquals(ref("coffee", "desk"), tile.scene?.ref)
        assertEquals(4 to 1, tile.place?.cols to tile.place?.rows)
    }

    @Test
    fun aBuiltInTileRemadeWithTheAgentGivesItsPlaceToTheMadeOne() {
        val weather = checkNotNull(newTile(WidgetKind.WEATHER, null)).at(2, 0, 2, 2).copy(id = "weather", label = "Home")
        card = Layout(detail = listOf(weather))

        arrive(ref("sky"), SMALL, from = weather.id)

        assertEquals(Widget(id = weather.id, place = weather.place, scene = SceneTile(ref = ref("sky"))), card.detail.single())
    }

    @Test
    fun undoOfARemadeBuiltInTileBringsTheBuiltInOneBack() {
        val weather = checkNotNull(newTile(WidgetKind.WEATHER, null)).at(2, 0, 2, 2).copy(id = "weather", label = "Home")
        val before = Layout(detail = listOf(weather))
        card = before
        arrive(ref("sky"), SMALL, from = weather.id, undoable = true)

        card = checkNotNull(undo).over(card)

        assertEquals(before, card)
    }
}
