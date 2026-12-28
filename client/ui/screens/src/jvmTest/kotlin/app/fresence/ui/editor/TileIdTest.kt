package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.tile.WidgetKind
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.RoomId
import app.fresence.model.cardFor
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.Place
import fresence.content.v1.SceneTile
import fresence.content.v1.Widget
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import okio.ByteString.Companion.encodeUtf8
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

internal fun Layout.withoutIds(): Layout = copy(row = row.map { it.copy(id = "") }, detail = detail.map { it.copy(id = "") })

internal val Layout.ids: List<String> get() = (row + detail).map { it.id }

class TileIdTest : MainClockTest() {
    private val agent = SampleAgent(DemoClock())

    private fun TestScope.state(start: RoomId?) = closing(EditorState(agent, listOf("battery", "cpu"), start)).also { runCurrent() }

    private fun shownIn(room: RoomId): Layout = cardFor(agent.model.value.me!!.content, room).layout ?: Layout()

    @Test
    fun aTileAddedToTheCardHasItsOwnId() {
        val added = List(50) {
            var after = Layout()
            val onEdit = { edit: EditorEdit -> if (edit is EditorEdit.Tiles) after = edit.after }
            val editing = CardEditing(Layout(), emptyList(), "", GridKind.ROW, EditorSelection(GridKind.ROW) {}, onEdit) { null }
            val key = editing.add(Addition(WidgetKind.MEASURE, "cpu", null, open = false), TileVariant(null, GridSize(1, 1)), null, GridKind.ROW)
            assertEquals(after.row.single().id, key)
            key!!
        }

        assertTrue(added.all { it.length == 13 && it.all { c -> c in 'a'..'z' || c in '2'..'7' } }, added.toString())
        assertEquals(added.size, added.toSet().size)
    }

    @Test
    fun undoOfARemovalPutsTheTileBackAndKeepsWhatWasEditedInBetween() = runTestOnMain {
        val editor = state(Sample.friends)
        val selection = EditorSelection(GridKind.DETAIL) {}
        fun editing() = CardEditing(editor.ui.layout, emptyList(), "", GridKind.DETAIL, selection, editor::submit) { null }
        val (removed, other) = editor.ui.layout.detail.map { it.id }

        editing().remove(GridKind.DETAIL, 0)
        assertTrue(editor.ui.layout.detail.none { it.id == removed })
        editor.submit(EditorEdit.TileChange(GridKind.DETAIL, other, editor.ui.layout.detail.first { it.id == other }.copy(label = "edited")))
        selection.pushedOut!!.undo()

        assertTrue(editor.ui.layout.detail.any { it.id == removed })
        assertEquals("edited", editor.ui.layout.detail.first { it.id == other }.label)
        assertEquals(removed, selection.selected)
    }

    @Test
    fun aGalleryPreviewTileIsTheSameOnEveryComposition() {
        assertEquals(newTile(WidgetKind.MEASURE, "cpu"), newTile(WidgetKind.MEASURE, "cpu"))
    }

    @Test
    fun anEditOfATileKeepsItsId() {
        val tile = newTile(WidgetKind.MEASURE, "cpu")!!.copy(id = newTileId())

        assertEquals(tile.id, tile.withKind(WidgetKind.GAME)!!.id)
        assertEquals(tile.id, tile.withData(WidgetKind.WEATHER, null, label = "sky")!!.id)
    }

    @Test
    fun aSetAppliedToTwoRoomsGivesEveryTileANewIdInEach() = runTestOnMain {
        val editor = state(Sample.friends)
        val set = editor.sets.first { it.id == "coder" }

        editor.applySet("coder")
        runCurrent()
        editor.select(EditorScope.Room(Sample.weekend))
        editor.applySet("coder")
        runCurrent()

        val friends = shownIn(Sample.friends)
        val weekend = shownIn(Sample.weekend)
        assertEquals(set.layout.withoutIds(), friends.withoutIds())
        assertEquals(set.layout.withoutIds(), weekend.withoutIds())
        val all = friends.ids + weekend.ids + set.layout.ids.filter { it.isNotEmpty() }
        assertTrue(friends.ids.none { it.isEmpty() })
        assertEquals(all.size, all.toSet().size, all.toString())
    }

    @Test
    fun theEditorGivesAnIdLessTileAnIdAndARepeatedIdANewOne() {
        val tile = newTile(WidgetKind.MEASURE, "cpu")!!.copy(id = newTileId())
        val bare = newTile(WidgetKind.MEASURE, "ram")!!.copy(id = "")
        val layout = Layout(row = listOf(tile, bare), detail = listOf(tile.copy(label = "copy")))

        val identified = layout.withTileIds()

        assertEquals(tile.id, identified.row[0].id)
        assertTrue(identified.ids.none { it.isEmpty() })
        assertEquals(3, identified.ids.toSet().size)
        assertEquals(layout.withoutIds(), identified.withoutIds())
    }

    @Test
    fun aLayoutWithUniqueIdsIsLeftAsItIs() {
        val cpu = newTile(WidgetKind.MEASURE, "cpu")!!.copy(id = "a")
        val layout = Layout(row = listOf(cpu), detail = listOf(cpu.copy(id = "b")))

        assertTrue(layout.withTileIds() === layout)
    }

    @Test
    fun aSavedCardWithoutIdsKeepsTheSameIdsAcrossEdits() = runTestOnMain {
        val editor = state(null)
        val ids = editor.ui.layout.ids

        editor.submit(EditorEdit.Tiles(editor.ui.layout, editor.ui.layout.copy(detail = editor.ui.layout.detail.map { it.copy(label = "edited") })))
        runCurrent()

        assertTrue(ids.none { it.isEmpty() })
        assertEquals(ids, editor.ui.layout.ids)
    }

    @Test
    fun aTileOfACardWithoutIdsStaysSelectedWhenItsDeviceChanges() = runTestOnMain {
        val scene = Widget(place = Place(cols = 2, rows = 2), scene = SceneTile(ElementRef(element = "tile_a")))
        val clock = newTile(WidgetKind.CLOCK, null)!!.copy(id = "")
        agent.updateLayout { Layout(row = listOf(clock), detail = listOf(scene)) }
        val editor = state(null)
        val ids = editor.ui.layout.ids

        val moved = scene.copy(scene = SceneTile(ElementRef(element = "tile_a", device = "laptop".encodeUtf8())))
        agent.updateLayout { it.copy(detail = listOf(moved)) }
        runCurrent()

        assertEquals("laptop".encodeUtf8(), editor.ui.layout.detail.single().scene?.ref?.device)
        assertEquals(ids, editor.ui.layout.ids)
    }

    @Test
    fun anotherTileInTheSamePlaceDoesNotTakeTheIdOfTheOldOne() {
        val place = Place(cols = 2, rows = 2)
        val old = Layout(detail = listOf(Widget(id = "old", place = place, scene = SceneTile(ElementRef(element = "tile_a")))))
        val new = Layout(detail = listOf(Widget(place = place, scene = SceneTile(ElementRef(element = "tile_b")))))

        assertTrue(new.withTileIds(old).ids.single() !in listOf("", "old"))
    }
}
