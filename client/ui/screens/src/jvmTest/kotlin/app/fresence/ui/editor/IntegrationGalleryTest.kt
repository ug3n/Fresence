package app.fresence.ui.editor

import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.IQAIR
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.closing
import app.fresence.ui.app.runTestOnMain
import app.fresence.ui.onboarding.sample.Sample
import fresence.content.v1.Form
import fresence.content.v1.Layout
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class IntegrationGalleryTest : MainClockTest() {
    private val agent = SampleAgent(DemoClock())
    private fun entries(integrations: Boolean = true) =
        gallery(listOf("battery"), emptyList(), stepsSource = false, GridKind.DETAIL, null, integrations = integrations).builtin

    private fun entry(kind: WidgetKind) = entries().single { it.kind == kind }

    private fun TestScope.editor() = closing(EditorState(agent, listOf("battery"), Sample.friends)).also { runCurrent() }

    private fun emptyCells(variants: List<TileVariant>): Int {
        val places = pack(variants.map { it.size })
        return places.maxOf { it.row + it.rows } * GRID_COLUMNS - places.sumOf { it.cols * it.rows }
    }

    @Test
    fun theComputerAndActivityGroupsOfAWideEditorHaveNoHoles() {
        val groups = gallery(listOf("cpu", "memory", "disk", "app", "uptime"), emptyList(), stepsSource = false, GridKind.DETAIL, null).groups
        val holes = groups.mapValues { (_, entries) -> emptyCells(withFullRows(entries.map { it.kind to it.variant })) }
        assertEquals(0, holes[GalleryGroup.SYSTEM], "$holes")
        assertEquals(0, holes[GalleryGroup.ACTIVITY], "$holes")
    }

    @Test
    fun tilesThatFillTheirRowsKeepTheirSizes() {
        val tiles = List(2) { WidgetKind.CLOCK to TileVariant(Form.FORM_CLOCK, GridSize(2, 1)) }
        assertEquals(tiles.map { it.second }, withFullRows(tiles))
    }

    @Test
    fun oneTileOfAnOddRowGrowsAndTheOthersKeepTheirSizes() {
        val tiles = List(41) { WidgetKind.MEASURE to TileVariant(Form.FORM_RING, GridSize(1, 1), "cpu-$it") }
        val arranged = withFullRows(tiles)
        assertTrue(emptyCells(arranged) < emptyCells(tiles.map { it.second }))
        assertTrue(arranged.zip(tiles).count { (now, before) -> now != before.second } <= 2)
    }

    @Test
    fun aComputerSampleOfTwoPartsAddsATileOfTwoParts() {
        var after = Layout()
        val onEdit = { edit: EditorEdit -> if (edit is EditorEdit.Tiles) after = edit.after }
        val editing = CardEditing(Layout(), emptyList(), "", GridKind.DETAIL, EditorSelection(GridKind.DETAIL) {}, onEdit) { null }
        editing.offerAt(Addition(WidgetKind.COMPUTER, null, null, open = true), TileVariant(null, GridSize(2, 1)), at = null)
        assertEquals(listOf(2 to 2), after.detail.map { it.gridPlace.cols to it.computer?.elements?.size })
    }

    @Test
    fun theAirTileNeedsAnIqairKeyAndTheFlightTileNeedsNone() {
        assertEquals(IQAIR, entry(WidgetKind.AIR).needs)
        assertNull(entry(WidgetKind.FLIGHT).needs)
    }

    @Test
    fun withoutAKeyTheAirTileIsLockedAndTheFlightTileIsNot() {
        assertEquals(IQAIR, entry(WidgetKind.AIR).lockedBy(emptySet()))
        assertNull(entry(WidgetKind.FLIGHT).lockedBy(emptySet()))
    }

    @Test
    fun anyIqairKeyUnlocksTheAirTile() {
        assertNull(entry(WidgetKind.AIR).lockedBy(setOf(IQAIR)))
    }

    @Test
    fun anEditorWithoutIntegrationsOffersNeitherTile() {
        assertTrue(entries(integrations = false).none { it.kind in IntegrationKinds })
    }

    @Test
    fun addingAKeyUnlocksTheTileInTheOpenEditor() = runTestOnMain {
        agent.removeIntegrationKey(IQAIR)
        val editor = editor()
        assertTrue(editor.ui.keys.isEmpty())

        agent.addIntegrationKey(IQAIR, "a-valid-looking-key")
        runCurrent()

        assertNull(entry(WidgetKind.AIR).lockedBy(editor.ui.keys))
    }
}
