package app.fresence.ui.editor

import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.overlaps
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.gridPlace
import app.fresence.model.scene.TILE_PREFIX
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileSetup
import app.fresence.ui.factory.MadeTile
import app.fresence.ui.factory.MadeTileSize
import app.fresence.ui.factory.TileDrop
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.SceneTile
import okio.ByteString.Companion.decodeHex
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SEED = 719L
private const val SERIES = 300
private const val STEPS = 40

class LayoutLogTest {
    private class Card(base: Layout) {
        var layout = base
        var log = LayoutLog(base)

        fun drop(own: String, col: Int, row: Int, size: GridSize = GridSize(2, 1), id: String = newTileId(), grid: GridKind = GridKind.DETAIL): Dropped? {
            val source = TILE_PREFIX + own
            val addition = Addition(WidgetKind.SCENE, source, null, open = false)
            val made = MadeTile(own, TileLook(own, 1, MadeTileSize, state = null, setup = TileSetup()), drawings = emptyMap())
            val dropped = layout.dropping(addition, TileVariant(null, size, source), TileDrop(grid, col, row, id), made) ?: return null
            log.add(dropped.step)
            layout = dropped.layout
            return dropped
        }

        fun edit(next: Layout) {
            log.add(LayoutLog.Step.Edit(layout, next))
            layout = next
        }

        fun detail(change: (List<WireWidget>) -> List<WireWidget>) = edit(layout.copy(detail = change(layout.detail)))

        fun fail(dropped: Dropped) {
            layout = log.fail(dropped.step)
        }
    }

    private fun own(id: String, name: String = "mine") = WireWidget(scene = SceneTile(ref = ElementRef(element = TILE_PREFIX + name)), id = id)

    private fun clock(id: String, col: Int, row: Int = 0, cols: Int = 2) = clockTile(col, row, cols).copy(id = id)

    private val pair = Layout(detail = listOf(clock("a", 0), clock("b", 2)))

    private fun Layout.places() = (row + detail).associate { it.id to it.gridPlace }

    private fun Layout.sorted() = Layout(row = row.sortedBy { it.id }, detail = detail.sortedBy { it.id })

    private fun Layout.owns(name: String) = (row + detail).filter { it.scene?.ref?.element == TILE_PREFIX + name }

    private fun assertSound(layout: Layout, context: String = "") {
        for (grid in GridKind.entries) {
            val tiles = layout.widgets(grid)
            tiles.forEachIndexed { index, tile ->
                assertTrue(tile.gridPlace.fitsIn(grid), "$context outside the grid: $tile")
                assertTrue(tiles.drop(index + 1).none { it.gridPlace.overlaps(tile.gridPlace) }, "$context overlap at $tile in $tiles")
            }
        }
        val ids = (layout.row + layout.detail).map { it.id }
        assertEquals(ids.size, ids.toSet().size, "$context repeated id in $ids")
    }

    @Test
    fun anOwnTileDroppedAgainOnItselfAndBesideItTakesTheCellsABuiltInOneTakes() {
        val drops = listOf(Triple(0, 0, 2), Triple(0, 0, 4), Triple(0, 1, 2))
        val own = Card(Layout())
        val owns = drops.map { (col, row, cols) ->
            own.drop("mine", col, row, GridSize(cols, 1))
            own.layout.detail.map { it.gridPlace }
        }
        val clock = Addition(WidgetKind.CLOCK, null, null, open = false)
        val clocks = drops.runningFold(Layout()) { layout, (col, row, cols) ->
            val at = TileDrop(GridKind.DETAIL, col, row, newTileId())
            putAt(PutContext(layout, emptyList(), null), clock, TileVariant(null, GridSize(cols, 1), null), at)!!.layout
        }.drop(1).map { layout -> layout.detail.map { it.gridPlace } }
        assertEquals(listOf(1, 1, 2), owns.map { it.size })
        assertEquals(clocks, owns)
    }

    @Test
    fun aFailedDropReturnsTheNeighbours() {
        val card = Card(pair)
        val dropped = card.drop("mine", 0, 0)!!
        assertTrue(card.layout.places()["a"] != pair.places()["a"])

        card.fail(dropped)

        assertEquals(pair, card.layout)
    }

    @Test
    fun theSecondDropStandsWithoutOverlapWhenTheFirstFails() {
        val card = Card(pair)
        val first = card.drop("mine", 0, 0)!!
        card.drop("other", 1, 0)!!

        card.fail(first)

        assertSound(card.layout)
        assertEquals(1, card.layout.owns("other").size)
        assertEquals(emptyList(), card.layout.owns("mine"))
    }

    @Test
    fun twoStackedFailuresLeaveTheLayoutAsItWas() {
        val card = Card(pair)
        val first = card.drop("mine", 0, 0)!!
        val second = card.drop("other", 1, 0)!!

        card.fail(first)
        card.fail(second)

        assertEquals(pair, card.layout)
    }

    @Test
    fun editsOfOtherTilesSurviveAFailedDrop() {
        val card = Card(Layout(detail = pair.detail + clock("c", 0, row = 1)))
        val dropped = card.drop("mine", 0, 0)!!
        card.detail { tiles -> tiles.filterNot { it.id == "c" }.map { if (it.id == "b") it.at(2, 3, 2) else it } }

        card.fail(dropped)

        assertEquals(mapOf("a" to clock("a", 0).gridPlace, "b" to clock("b", 2, row = 3).gridPlace), card.layout.places())
    }

    private val renamed = Layout(detail = listOf(clock("a", 0), clock("b", 2).copy(label = "Home")))

    private fun WireWidget.renaming() = if (id == "b") copy(label = "Home") else this

    @Test
    fun movingThePendingTileLeavesNoGhost() {
        val card = Card(pair)
        val dropped = card.drop("mine", 0, 0)!!
        card.detail { tiles -> tiles.map { if (it.id == dropped.plan.id) it.at(0, 3, 2) else it.renaming() } }

        card.fail(dropped)

        assertEquals(renamed, card.layout)
    }

    @Test
    fun removingThePendingTileAndUndoingItLeavesNoGhost() {
        val card = Card(pair)
        val dropped = card.drop("mine", 0, 0)!!
        val before = card.layout
        card.detail { tiles -> tiles.filterNot { it.id == dropped.plan.id }.map { it.renaming() } }
        card.edit(before.copy(detail = before.detail.map { it.renaming() }))

        card.fail(dropped)

        assertEquals(renamed, card.layout.sorted())
        assertEquals(setOf(dropped.plan.id), card.log.dead)
    }

    @Test
    fun aLookAndAFieldOfANewerAppOutliveAMoveAndARestyle() {
        val dial = SceneTile(ref = ElementRef(element = TILE_PREFIX + "dial"))
        val looked = clock("c", 0, cols = 1).copy(drawn = dial)
        val newer = looked.copy(unknownFields = "980607".decodeHex())
        fun restyled(tile: WireWidget): List<WireWidget> {
            val addition = Addition(WidgetKind.CLOCK, null, null, open = false)
            val at = TileDrop(GridKind.DETAIL, 0, 0, newTileId())
            return putAt(PutContext(Layout(detail = listOf(tile)), emptyList(), null), addition, TileVariant(null, GridSize(2, 1), null), at)!!.layout.detail
        }

        val moved = dropPlan(Layout(detail = listOf(newer)), DragSource.Placed(GridKind.DETAIL, "c"), GridKind.DETAIL, 2 to 1)!!.layout.detail.single()

        assertEquals(newer.at(2, 1), moved)
        assertEquals(2 to dial, restyled(looked).single().let { it.gridPlace.cols to it.drawn })
        assertEquals(newer.unknownFields to dial, restyled(newer).single { it.id == "c" }.let { it.unknownFields to it.drawn })
    }

    private val twin = Layout(detail = listOf(own("t").at(0, 0)))

    @Test
    fun aFailedDropOnTheTwinRestoresItsSize() {
        val card = Card(twin)
        val dropped = card.drop("mine", 0, 0)!!
        assertEquals("t", dropped.plan.restyled)
        assertEquals(2, card.layout.detail.single().gridPlace.cols)

        card.fail(dropped)

        assertEquals(twin, card.layout)
    }

    @Test
    fun theUsersResizeOfTheTwinOutlivesTheFailedDrop() {
        val card = Card(twin)
        val dropped = card.drop("mine", 0, 0)!!
        card.detail { tiles -> tiles.map { it.at(0, 0, 4, 2) } }

        card.fail(dropped)

        assertEquals(own("t").at(0, 0, 4, 2), card.layout.detail.single())
    }

    @Test
    fun restylingADisplacedNeighbourDoesNotPinItsPlace() {
        val card = Card(pair)
        val dropped = card.drop("mine", 0, 0)!!
        card.detail { tiles -> tiles.map { if (it.id == "a") it.copy(label = "Home") else it } }

        card.fail(dropped)

        assertEquals(Layout(detail = listOf(clock("a", 0).copy(label = "Home"), clock("b", 2))), card.layout)
    }

    @Test
    fun aTileRemovedAfterTwoDropsOfItDoesNotComeBackWhenTheFirstFails() {
        val card = Card(pair)
        val first = card.drop("mine", 0, 0)!!
        val second = card.drop("mine", 0, 0)!!
        assertEquals(first.plan.id, second.plan.restyled)
        card.detail { tiles -> tiles.filterNot { it.id == first.plan.id }.map { it.renaming() } }

        card.fail(first)

        assertEquals(emptyList(), card.layout.owns("mine"))
        assertEquals("Home", card.layout.detail.single { it.id == "b" }.label)
    }

    @Test
    fun aTileTheUserPlacedMakesTheReturningNeighbourYield() {
        val card = Card(pair)
        val dropped = card.drop("mine", 0, 0)!!
        card.detail { tiles -> tiles.map { if (it.id == "b") it.at(0, 0, 2) else it } }

        card.fail(dropped)

        assertSound(card.layout)
        assertEquals(clock("b", 0).gridPlace, card.layout.places()["b"])
        assertEquals(setOf("a", "b"), card.layout.places().keys)
    }

    private class Series(seed: Long, private val failing: Boolean) {
        private val random = Random(seed)
        private val context = "seed $seed"
        val card = Card(
            Layout(
                row = listOf(clockTile(cols = 2).copy(id = "r")),
                detail = listOf(clockTile(cols = 2).copy(id = "a"), clockTile(col = 2, cols = 2).copy(id = "b")),
            ),
        )
        private val pending = mutableListOf<Dropped>()
        private val created = mutableMapOf<Dropped, String>()
        private val lost = mutableListOf<Dropped>()
        private val dead = mutableSetOf<String>()
        private val history = mutableListOf<Layout>()
        private var ids = 0

        fun run(check: (Series, String) -> Unit) = repeat(STEPS) { step ->
            when (random.nextInt(8)) {
                0, 1 -> drop()
                2 -> change { tiles, index, grid -> tiles.moveOrSwap(index, random.nextInt(4), random.nextInt(grid.rows), grid) }
                3 -> change { tiles, index, grid -> tiles.resized(index, GridSize(random.nextInt(1, 5), random.nextInt(1, grid.rows + 1)), grid) }
                4 -> change { tiles, index, _ -> tiles.removed(index) }
                5 -> change { tiles, index, _ -> tiles.mapIndexed { i, w -> if (i == index) w.copy(label = "l$step") else w } }
                6 -> history.removeLastOrNull()?.let { card.edit(it.without(dead)) }
                else -> result()
            }
            check(this, "$context step $step")
        }

        fun ghosts(): List<String> {
            val claimed = created.keys.filter { it !in lost }.flatMapTo(HashSet()) { it.step.ids }
            val shown = (card.layout.row + card.layout.detail).mapTo(HashSet()) { it.id }
            return lost.map(created::getValue).filter { it in shown && it !in claimed }
        }

        private fun drop() {
            val grid = GridKind.entries[random.nextInt(2)]
            val before = card.layout
            val fresh = "n${ids++}"
            val own = if (random.nextBoolean()) "mine" else "other"
            val size = GridSize(random.nextInt(1, 3), 1)
            val dropped = card.drop(own, random.nextInt(4), random.nextInt(grid.rows), size, fresh, grid) ?: return
            history += before
            pending += dropped
            created[dropped] = fresh
        }

        private fun change(edit: (List<WireWidget>, Int, GridKind) -> List<WireWidget>?) {
            val grid = GridKind.entries[random.nextInt(2)]
            val tiles = card.layout.widgets(grid)
            if (tiles.isEmpty()) return
            val next = edit(tiles, random.nextInt(tiles.size), grid) ?: return
            history += card.layout
            card.edit(card.layout.withWidgets(grid, next.withoutPushedOut(grid)))
        }

        private fun result() {
            if (pending.isEmpty()) return
            val dropped = pending.removeAt(random.nextInt(pending.size))
            if (failing && random.nextBoolean()) {
                lost += dropped
                card.fail(dropped)
                dead += card.log.dead
            } else {
                card.log.done(dropped.step)
            }
            if (!card.log.pending) card.log = LayoutLog(card.layout)
        }
    }

    @Test
    fun aRandomSeriesWithFailuresStaysSoundAndKeepsNoGhost() = repeat(SERIES) { n ->
        Series(SEED + n, failing = true).run { series, context ->
            assertSound(series.card.layout, context)
            assertEquals(emptyList(), series.ghosts(), context)
        }
    }

    @Test
    fun replayingARandomSeriesOfSuccessfulDropsGivesTheLayoutItself() = repeat(SERIES) { n ->
        Series(SEED + n, failing = false).run { series, context ->
            assertEquals(series.card.layout.sorted(), series.card.log.states().last().sorted(), context)
        }
    }
}
