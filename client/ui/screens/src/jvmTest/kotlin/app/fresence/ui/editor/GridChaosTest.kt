@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.geometry.GridKind
import app.fresence.card.geometry.Place
import app.fresence.card.geometry.fitsIn
import app.fresence.card.geometry.overlaps
import app.fresence.card.geometry.size
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.kind
import app.fresence.card.tile.shownForm
import app.fresence.card.tile.source
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds

private const val TOUCHES = 40
private const val SEED = 20261118
private const val MAX_WAIT_FRAMES = 45
private const val STABLE_FRAMES = 3
private const val SETTLE_MS = 3_000L
private const val FRAME_MS = 16L
private const val CELL_SLACK = 2f
private const val HANDLE_CLEARANCE = 36f
private const val REACH = 420f
private const val TOP_BAR = 48f
private const val MIN_ORIGIN = 8f
private const val MIN_MOVED = 10
private const val SLOW_ONE_IN = 50
private const val FOLLOW_STEPS = 5
private const val FOLLOW_PX = 12f
private const val ROW_TAP_INSET = 30f
private const val FLICK_STEPS = 4
private const val MOVE_EVERY = 3
private const val DROP_STEPS = 6

private fun tile(label: String, col: Int, row: Int, cols: Int, rows: Int) = Clock1.at(col, row, cols, rows).copy(label = label)

private val RowTiles = listOf(tile("row", 0, 0, 1, 1))
private val DetailTiles = listOf(
    tile("square", 0, 0, 2, 2),
    tile("column", 2, 0, 1, 2),
    tile("tower", 3, 0, 1, 3),
    tile("wide", 0, 2, 3, 1),
    tile("pair", 0, 3, 2, 1),
)
private val Started = (RowTiles + DetailTiles).associateBy { it.label }

private class Placed(val kind: GridKind, val widget: WireWidget)

private fun WireWidget.offersItsSize(): Boolean =
    gridPlace.size in preferredSizes(kind, shownForm, source) && offers(kind, shownForm, source, gridPlace.size, shape)

@OptIn(ExperimentalTestApi::class)
class GridChaosTest : MainClockTest() {
    private fun runBare(testTimeout: Duration = 60.seconds, block: ComposeUiTest.() -> Unit) =
        runSkikoOnMainClock(Size(SHEET_WINDOW_WIDTH.toFloat(), SHEET_WINDOW_HEIGHT.toFloat()), testTimeout = testTimeout) { block() }

    @Test
    fun twitchyDragsLeaveEveryTileInACellOfTheModelAndNeverLoseOrDuplicateOne() {
        val touches = twitchyTouches(TOUCHES)
        runBare(testTimeout = twitchyTimeout(touches)) { twitchyGrid(touches) }
    }

    @Test
    fun aDraggedTileKeepsUpWithTheFingerStepForStep() = runBare {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = RowTiles, detail = DetailTiles) }
        mainClock.autoAdvance = false
        showEditor(agent)
        val pair = DetailTiles.indexOfFirst { it.label == "pair" } + RowTiles.size
        fun middle() = onAllNodes(hasTestTag(GRID_TILE_TAG)).fetchSemanticsNodes()[pair].boundsInRoot.center.x
        val center = grids().detail.cellCenter(col = 0, row = 3, cols = 2, rows = 1)
        onRoot().performTouchInput { click(center) }
        mainClock.advanceTimeBy(HOVER_MS)
        val held = onAllNodes(hasTestTag(GRID_TILE_TAG)).fetchSemanticsNodes()[pair].let {
            Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat()))
        }.center
        onRoot().performTouchInput { down(held) }
        repeat(FOLLOW_STEPS) { onRoot().performTouchInput { moveBy(Offset(FOLLOW_PX, 0f), delayMillis = FRAME_MS) } }
        mainClock.advanceTimeBy(FRAME_MS)
        var at = middle()
        repeat(FOLLOW_STEPS) {
            onRoot().performTouchInput { moveBy(Offset(FOLLOW_PX, 0f), delayMillis = FRAME_MS) }
            mainClock.advanceTimeBy(FRAME_MS)
            val next = middle()
            assertTrue(abs(next - at - FOLLOW_PX) <= 1f, "step ${it + 1}: the tile moved ${next - at} px for a finger move of $FOLLOW_PX px")
            at = next
        }
        onRoot().performTouchInput { up() }
    }

    @Test
    fun aSecondFingerTappingARowTileWhileADetailTileIsDraggedDownDropsThatDetailTile() = runBare {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val detail = listOf(tile("wide", 0, 0, 3, 1), tile("pair", 0, 1, 2, 1))
        runBlocking { agent.setLayout(row = RowTiles, detail = detail) }
        mainClock.autoAdvance = false
        showEditor(agent)
        val wide = RowTiles.size
        fun tile(index: Int) = onAllNodes(hasTestTag(GRID_TILE_TAG)).fetchSemanticsNodes()[index].let {
            Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat()))
        }
        onRoot().performTouchInput { click(tile(wide).center) }
        mainClock.advanceTimeBy(HOVER_MS)
        val held = tile(wide).center
        val rowTile = tile(0).let { Offset(it.center.x, it.bottom - ROW_TAP_INSET) }
        val step = grids().detail.step
        onRoot().performTouchInput { down(held) }
        repeat(FOLLOW_STEPS) { onRoot().performTouchInput { moveBy(Offset(0f, step / FOLLOW_STEPS), delayMillis = FRAME_MS) } }
        mainClock.advanceTimeBy(FRAME_MS)
        onRoot().performTouchInput { down(1, rowTile) }
        mainClock.advanceTimeBy(FRAME_MS)
        onRoot().performTouchInput { up(1) }
        mainClock.advanceTimeBy(FRAME_MS)
        onRoot().performTouchInput { moveBy(Offset(0f, FOLLOW_PX), delayMillis = FRAME_MS) }
        mainClock.advanceTimeBy(FRAME_MS)
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(SETTLE_MS)
        val saved = agent.layout()
        assertEquals(RowTiles.map { it.label }, saved.row.map { it.label }, "the row keeps its tile")
        assertEquals(detail.map { it.label }.sorted(), saved.detail.map { it.label }.sorted(), "the detail grid keeps its tiles")
        assertEquals(1, saved.detail.first { it.label == "wide" }.gridPlace.row, "the dragged tile is the one that lands one row down")
    }

    @Test
    fun aTouchOnAFlickedTileStillGlidingDoesNotResizeItFromAHandleAtItsNewCell() = runBare {
        val square = tile("square", 0, 0, 2, 1)
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = listOf(square)) }
        mainClock.autoAdvance = false
        showEditor(agent)
        val row = grids().row
        val center = row.cellCenter(col = 0, row = 0, cols = 2, rows = 1)
        onRoot().performTouchInput { click(center) }
        mainClock.advanceTimeBy(HOVER_MS)
        onRoot().performTouchInput {
            down(center)
            repeat(FLICK_STEPS) { moveBy(Offset(row.step / FLICK_STEPS, 0f), delayMillis = FRAME_MS) }
            up()
        }
        mainClock.advanceTimeBy(FRAME_MS)
        val newLeftEdge = Offset(row.topLeft.x + row.step, center.y)
        onRoot().performTouchInput {
            down(newLeftEdge)
            repeat(FLICK_STEPS) { moveBy(Offset(-row.step / FLICK_STEPS, 0f), delayMillis = FRAME_MS) }
            up()
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        val saved = agent.layout().row.single()
        assertEquals(square.gridPlace.cols, saved.gridPlace.cols, "a touch on the gliding tile resized it to ${saved.gridPlace}")
    }

    private fun ComposeUiTest.twitchyGrid(touches: Int) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = RowTiles, detail = DetailTiles) }
        mainClock.autoAdvance = false
        var browsed = 0
        showEditor(agent, onBrowsed = { browsed++ })
        val seed = twitchySeed(SEED)
        val random = Random(seed)
        val isTile = hasTestTag(GRID_TILE_TAG)

        val initial = (RowTiles.map { GridKind.ROW to it } + DetailTiles.map { GridKind.DETAIL to it }).associate { (kind, tile) ->
            tile.label to
                (kind to tile.gridPlace)
        }
        var last = initial
        var moved = 0
        var rests = 0
        var slow = 0

        fun frames(count: Int) = repeat(count) { mainClock.advanceTimeBy(FRAME_MS) }

        fun drawn() = onAllNodes(isTile).fetchSemanticsNodes().map { Rect(it.positionInRoot, Size(it.size.width.toFloat(), it.size.height.toFloat())) }

        fun model() = agent.layout().let { saved -> saved.row.map { Placed(GridKind.ROW, it) } + saved.detail.map { Placed(GridKind.DETAIL, it) } }

        fun Placed.expected(pan: Float): Rect {
            val grid = grids().of(kind)
            val gap = grid.step - grid.cell
            val place = widget.gridPlace
            val left = grid.topLeft.x + grid.step * place.col
            val top = grid.topLeft.y + pan + grid.step * place.row
            return Rect(left, top, left + grid.step * place.cols - gap, top + grid.step * place.rows - gap)
        }

        fun Rect.near(other: Rect) = listOf(left - other.left, top - other.top, right - other.right, bottom - other.bottom).all { abs(it) <= CELL_SLACK }

        fun restingCells(): List<Rect> {
            val saved = model()
            val rects = drawn()
            if (rects.size != saved.size) return rects
            val pan = saved.indices.map { rects[it].top - saved[it].expected(0f).top }.sorted()[saved.size / 2]
            return saved.map { it.expected(pan) }
        }

        fun checkRest(what: String) {
            mainClock.advanceTimeBy(EDITOR_SAVE_DELAY_MS + FRAME_MS)
            val saved = model()
            val present = saved.map { it.widget.label }
            assertEquals(present.size, present.toSet().size, "$what: a tile is doubled: $present")
            val lost = Started.keys - present.toSet()
            val added = present.filter { it !in Started.keys }
            assertTrue(lost.size <= browsed, "$what: $lost vanished with no tap on a remove button (the gallery opened $browsed times), the card has $present")
            if (lost.isNotEmpty() || added.isNotEmpty()) {
                runBlocking { agent.setLayout(row = RowTiles, detail = DetailTiles) }
                mainClock.advanceTimeBy(SETTLE_MS)
                browsed = 0
                last = initial
                return
            }
            browsed = 0
            saved.forEach {
                val first = Started.getValue(it.widget.label)
                assertEquals(
                    first.copy(
                        place = it.widget.place,
                        forms = it.widget.forms,
                        on_missing = it.widget.on_missing,
                        background = it.widget.background,
                        color = it.widget.color,
                        id = it.widget.id,
                    ),
                    it.widget,
                    "$what: a tile changed more than its place, form and the panel's missing-data, background and color choices",
                )
                val widget = it.widget
                val flat = widget.gridPlace.rows == 1
                val kept = widget.gridPlace.cols == first.gridPlace.cols && (widget.gridPlace.rows == first.gridPlace.rows || flat)
                val picked = widget.forms != first.forms && widget.offersItsSize()
                val model = saved.map { s -> "${s.kind} ${s.widget.label} ${s.widget.gridPlace}" }
                assertTrue(
                    kept || picked,
                    "$what: ${first.label} went from ${first.gridPlace} to ${widget.gridPlace}, forms ${first.forms} to ${widget.forms}, model $model",
                )
            }
            saved.groupBy { it.kind }.forEach { (kind, placed) ->
                placed.forEachIndexed { i, a ->
                    assertTrue(a.widget.gridPlace.fitsIn(kind), "$what: ${a.widget.label} at ${a.widget.gridPlace} is outside the $kind grid")
                    placed.drop(i + 1).forEach { b ->
                        assertTrue(
                            !a.widget.gridPlace.overlaps(b.widget.gridPlace),
                            "$what: ${a.widget.label} at ${a.widget.gridPlace} and ${b.widget.label} at ${b.widget.gridPlace} share a cell in the $kind grid",
                        )
                    }
                }
            }
            fun disagreement(): String? {
                val rects = drawn()
                if (rects.size != saved.size) return "${rects.size} tiles are drawn for ${saved.size} in the model"
                val pan = rects.first().top - saved.first().expected(0f).top
                val off = saved.indices.firstOrNull { !rects[it].near(saved[it].expected(pan)) } ?: return null
                val placed = saved[off]
                return "the ${placed.kind} tile ${placed.widget.label} is drawn at ${rects[off]}, its cell ${placed.widget.gridPlace} is at ${placed.expected(
                    pan,
                )}, model ${saved.map {
                    "${it.kind} ${it.widget.label} ${it.widget.gridPlace}"
                }}, drawn $rects"
            }
            disagreement()?.let { first ->
                mainClock.advanceTimeBy(SETTLE_MS)
                disagreement()?.let { assertTrue(false, "$what: $it, three seconds after $first") }
                slow++
            }
            val now = saved.associate { it.widget.label to (it.kind to it.widget.gridPlace) }
            moved += now.count { (label, at) -> at != last[label] }
            last = now
            rests++
        }

        fun freeArea(): Rect {
            val sheetTop =
                onAllNodes(hasTestTag(SHEET_HANDLE_TAG), useUnmergedTree = true).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top
                    ?: SHEET_WINDOW_HEIGHT.toFloat()
            return Rect(0f, TOP_BAR, SHEET_WINDOW_WIDTH.toFloat(), sheetTop)
        }

        fun origin(): Rect {
            val free = freeArea()
            val inside = restingCells().map { it.deflate(HANDLE_CLEARANCE).intersect(free) }.filter { it.width > MIN_ORIGIN && it.height > MIN_ORIGIN }
            return inside.getOrNull(random.nextInt(maxOf(1, inside.size))) ?: free
        }

        fun dropOnFreeCell() {
            mainClock.advanceTimeBy(SETTLE_MS)
            val saved = model()
            val cells = restingCells()
            if (cells.size != saved.size) return
            val visible = freeArea().deflate(HANDLE_CLEARANCE)
            val moves = saved.indices.flatMap { i ->
                val at = saved[i]
                val place = at.widget.gridPlace
                val step = grids().of(at.kind).step
                listOf(1 to 0, -1 to 0, 0 to 1, 0 to -1).mapNotNull { (dc, dr) ->
                    val target = Place(place.col + dc, place.cols, place.row + dr, place.rows)
                    val free = target.fitsIn(at.kind) && saved.none { it !== at && it.kind == at.kind && target.overlaps(it.widget.gridPlace) }
                    val from = cells[i].center
                    val to = from + Offset(dc * step, dr * step)
                    if (free && visible.contains(from) && visible.contains(to)) from to to else null
                }
            }
            val (from, to) = moves.getOrNull(random.nextInt(maxOf(1, moves.size))) ?: return
            onRoot().performTouchInput { click(from) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput {
                down(from)
                repeat(DROP_STEPS) { moveBy((to - from) / DROP_STEPS.toFloat(), delayMillis = FRAME_MS) }
                up()
            }
            mainClock.advanceTimeBy(SETTLE_MS)
            checkRest("a drop of a tile on a free cell")
        }

        repeat(touches) { touch ->
            if (touch % MOVE_EVERY == 0) dropOnFreeCell()
            val from = origin()
            val gesture = try {
                twitch(onRoot(), random, REACH, from, cancels = true)
            } catch (
                e: Throwable,
            ) {
                throw AssertionError("touch $touch of seed $seed from $from: ${e.message}", e)
            }
            frames(1)
            var before = drawn()
            var still = 0
            repeat(random.nextInt(0, MAX_WAIT_FRAMES)) {
                frames(1)
                val now = drawn()
                still = if (now == before) still + 1 else 0
                before = now
            }
            if (still >= STABLE_FRAMES) checkRest("touch $touch of seed $seed, ${gesture.text}")
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        checkRest("after the last touch of seed $seed")
        assertTrue(slow * SLOW_ONE_IN <= touches, "$slow of $touches touches left a tile short of its cell for three frames before it arrived")
        if (seed == SEED) {
            assertTrue(rests >= touches / 2, "only $rests of $touches touches ended at rest")
            assertTrue(moved >= MIN_MOVED, "the touches moved only $moved tiles")
        }
    }
}
