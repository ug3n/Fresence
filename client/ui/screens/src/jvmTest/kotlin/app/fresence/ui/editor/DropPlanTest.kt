package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.overlaps
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.gridPlace
import fresence.content.v1.Layout
import fresence.local.v1.Command
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

private const val SEED = 77L
private const val LAYOUTS = 200

class DropPlanTest {
    private fun randomLayout(random: Random): Layout {
        var tiles = emptyList<WireWidget>()
        repeat(random.nextInt(0, 14)) {
            val cols = random.nextInt(1, 3)
            val rows = random.nextInt(1, 3)
            val tile = clockTile(random.nextInt(0, 5 - cols), random.nextInt(0, GridKind.DETAIL.rows - rows + 1), cols, rows).copy(id = newTileId())
            if (tiles.canPlace(tile.gridPlace, GridKind.DETAIL)) tiles = tiles + tile
        }
        return Layout(detail = tiles)
    }

    private val cpu = Addition(WidgetKind.MEASURE, "cpu", null, open = false)

    private fun variant(random: Random) = TileVariant(null, GridSize(random.nextInt(1, 5), random.nextInt(1, 3)), "cpu")

    private fun cell(random: Random) = random.nextInt(0, 4) to random.nextInt(0, GridKind.DETAIL.rows)

    @Test
    fun aCatalogPlanKeepsEveryTileAndNamesEveryTileItRemoves() {
        val random = Random(SEED)
        repeat(LAYOUTS) {
            val shown = randomLayout(random)
            val minted = newTileId()
            val plan = dropPlan(shown, DragSource.Catalog(cpu, variant(random), minted), GridKind.DETAIL, cell(random)) ?: return@repeat
            val after = plan.layout.detail
            val before = shown.detail.map { it.id }.toSet()
            assertTrue(after.any { it.id == minted }, "the minted tile is missing")
            assertEquals(before - after.map { it.id }.toSet(), plan.pushed.filter { it in before }.toSet())
            assertEquals(before.size - plan.pushed.count { it in before }, after.count { it.id in before })
            assertTrue(after.all { it.gridPlace.fitsIn(GridKind.DETAIL) }, "a tile is off the grid: ${after.map { it.gridPlace }}")
            after.forEachIndexed { i, a ->
                after.drop(i + 1).forEach { b -> assertTrue(!a.gridPlace.overlaps(b.gridPlace), "overlap ${a.gridPlace} ${b.gridPlace}") }
            }
        }
    }

    @Test
    fun aPlanThatPushesOutLeavesThePushedTilesOutsideTheGridInItsPreviewOnly() {
        val full = Layout(detail = (0 until 4).flatMap { r -> (0 until 4).map { c -> clockTile(c, r).copy(id = newTileId()) } })
        val plan = assertNotNull(dropPlan(full, DragSource.Catalog(cpu, TileVariant(null, GridSize(2, 1), "cpu")), GridKind.DETAIL, 1 to 1))
        assertEquals(2, plan.pushed.size, "pushed ${plan.pushed.size}")
        assertEquals(full.detail.size - 1, plan.layout.detail.size)
        assertEquals(full.detail.size + 1, plan.preview.detail.size)
        assertTrue(plan.preview.detail.filter { it.id in plan.pushed }.none { it.gridPlace.fitsIn(GridKind.DETAIL) })
    }

    private fun Layout.anonymised(ids: Set<String>) = copy(detail = detail.map { if (it.id in ids) it.copy(id = "new") else it })

    @Test
    fun theCommittedLayoutOfACatalogTileIsThePlannedOne() {
        val random = Random(SEED + 1)
        repeat(LAYOUTS) {
            val shown = randomLayout(random)
            val variant = variant(random)
            val cell = cell(random)
            val minted = newTileId()
            val plan = dropPlan(shown, DragSource.Catalog(cpu, variant, minted), GridKind.DETAIL, cell)
            var after: Layout? = null
            val selection = EditorSelection(GridKind.DETAIL) {}
            selection.aim(GridKind.DETAIL, cell)
            val editing = CardEditing(shown, emptyList(), "", GridKind.DETAIL, selection, { if (it is EditorEdit.Tiles) after = it.after }) { null }
            val key = editing.add(cpu, variant, null, GridKind.DETAIL, makeRoom = true)
            assertEquals(plan?.layout?.anonymised(setOf(minted)), after?.anonymised(setOfNotNull(key)))
        }
    }

    @Test
    fun theCommittedLayoutOfAnOwnExampleIsThePlannedOne() {
        val random = Random(SEED + 2)
        val command = Command(id = "mine")
        val own = Addition(
            WidgetKind.MEASURE,
            "mine",
            "mine",
            open = false,
            icon = "bolt",
            command = command,
            note = "hello",
            shape = app.fresence.card.tile.ValueShape.TEXT,
        )
        repeat(LAYOUTS) {
            val shown = randomLayout(random)
            val variant = TileVariant(null, GridSize(random.nextInt(1, 5), 1), "mine")
            val cell = cell(random)
            val minted = newTileId()
            val plan = dropPlan(shown, DragSource.Catalog(own, variant, minted), GridKind.DETAIL, cell)
            var after: Layout? = null
            var saved: List<Command>? = null
            val selection = EditorSelection(GridKind.DETAIL) {}
            selection.aim(GridKind.DETAIL, cell)
            val onEdit = { e: EditorEdit ->
                if (e is EditorEdit.Tiles) after = e.after
                if (e is EditorEdit.Commands) saved = e.commands
            }
            val key = CardEditing(shown, emptyList(), "", GridKind.DETAIL, selection, onEdit) { null }.add(own, variant, null, GridKind.DETAIL, makeRoom = true)
            assertEquals(plan?.layout?.anonymised(setOf(minted)), after?.anonymised(setOfNotNull(key)))
            if (plan != null) assertEquals(plan.commands, saved)
        }
    }

    @Test
    fun aPlacedTilePlanIsWhatTheCarryCommits() {
        val random = Random(SEED + 3)
        repeat(LAYOUTS) {
            val shown = randomLayout(random)
            if (shown.detail.isEmpty()) return@repeat
            val tile = shown.detail.random(random)
            val cell = cell(random)
            val plan = dropPlan(shown, DragSource.Placed(GridKind.DETAIL, tile.id), GridKind.DETAIL, cell)
            val index = shown.detail.indexOf(tile)
            val moved = shown.detail.moveOrSwap(index, cell.first, cell.second, GridKind.DETAIL)
            assertEquals(moved?.let { shown.copy(detail = it) }, plan?.layout)
        }
    }
}
