@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.cancelTouch
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.retreatProblem
import app.fresence.uikit.traceFrames
import fresence.content.v1.BatteryTile
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

private const val FINGER_STEP_CELLS = 0.08f
private const val FOLLOW_FRAMES = 16
private const val SETTLE_FRAMES = 40
private const val FOLLOW_TOLERANCE_DP = 3f
private const val SETTLED_DP = 0.5f
private const val SLOP_FRAMES = 2
private const val PARTIAL_LEGS = 5
private const val SETTLING_SHARE = 0.5f
private const val PUSH_STEP_CELLS = 0.1f
private const val PUSH_LEGS = 16
private const val PULL_LEGS = 8
private val SingleRow = (0 until 4).map { Clock1.at(col = it, row = 0) }
private val LoneSecond = Clock1.at(col = 1, row = 0)
private val OneDeviceBattery = WireWidget(battery = BatteryTile(devices = listOf(Sample.phone.bytes))).at(col = 2, row = 0, cols = 2)
private const val REFUSE_SHAKE_MIN_DP = 3f

@OptIn(ExperimentalTestApi::class)
class EditorResizeFollowTest : MainClockTest() {
    @Test
    fun aTileStretchedByItsHandleGrowsWithTheFingerInsteadOfJumpingAWholeCell() = stretchLoneTile(
        legs = List(FOLLOW_FRAMES) { FINGER_STEP_CELLS },
        landsOn = 2,
    )

    @Test
    fun aTileShrunkBackPastACellEdgeFollowsTheFingerBothWays() = stretchLoneTile(
        legs = List(FOLLOW_FRAMES) { FINGER_STEP_CELLS } + List(FOLLOW_FRAMES / 2) { -FINGER_STEP_CELLS * 1.5f },
        landsOn = 1,
    )

    @Test
    fun aSystemCancelMidResizeEasesTheEdgeBackToItsCellInsteadOfJumping() = onRow(listOf(Clock1)) { agent, grid ->
        val handle = selectAndGrab(grid, col = 0, TileEdge.RIGHT)
        val startEdge = rightEdge(grid) ?: fail("the tile is not drawn")
        onRoot().performTouchInput { down(handle) }
        mainClock.advanceTimeBy(FRAME_MS)
        repeat(FOLLOW_FRAMES) { leg ->
            onRoot().performTouchInput { moveTo(handle + Offset(FINGER_STEP_CELLS * grid.step * (leg + 1), 0f)) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
        val stretched = rightEdge(grid) ?: fail("the tile vanished")
        assertTrue(stretched - startEdge > grid.step / 2, "the edge did not follow the finger: $startEdge to $stretched")
        cancelTouch(onRoot())
        val trace = traceFrames(SETTLE_FRAMES, FRAME_MS, probes = mapOf("edge" to { rightEdge(grid) ?: Float.NaN }))
        val path = listOf(stretched) + trace.series.getValue("edge")
        val dp = density.density
        jumpProblem("cancelled edge", path.zipWithNext { a, b -> abs(b - a) / dp })?.let { fail(it) }
        assertTrue(abs(path.last() - startEdge) < SETTLED_DP * dp, "the edge rests at ${path.last()}, its cell edge is $startEdge: $path")
        mainClock.advanceTimeBy(SAVE_MS)
        assertEquals(1, agent.rowNow().single().gridPlace.cols, "a cancelled resize changed the tile")
    }

    private fun stretchLoneTile(legs: List<Float>, landsOn: Int) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = listOf(Clock1)) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val grid = grids().row
            val center = grid.cellCenter(0, 0, 1, 1)
            onRoot().performTouchInput { click(center) }
            mainClock.advanceTimeBy(HOVER_MS)
            val handle = Offset(grid.topLeft.x + grid.cell, center.y)
            val startEdge = rightEdge(grid) ?: fail("the tile is not drawn")
            val tolerance = FOLLOW_TOLERANCE_DP * density.density
            onRoot().performTouchInput { down(handle) }
            mainClock.advanceTimeBy(FRAME_MS)
            var travel = 0f
            val gaps = legs.mapIndexed { frame, leg ->
                travel += leg * grid.step
                onRoot().performTouchInput { moveTo(handle + Offset(travel, 0f)) }
                mainClock.advanceTimeBy(FRAME_MS)
                val edge = rightEdge(grid) ?: fail("the tile vanished at frame $frame")
                startEdge + travel - edge
            }
            val following = gaps.drop(SLOP_FRAMES)
            val shown = gaps.map { "%.1f".format(it) }
            assertTrue(following.max() - following.min() <= tolerance, "the stretched edge lost the finger after the slop, finger minus edge per frame: $shown")
            onRoot().performTouchInput { up() }
            val target = startEdge + (landsOn - 1) * grid.step
            val trace = traceFrames(SETTLE_FRAMES, FRAME_MS, probes = mapOf("edge" to { rightEdge(grid) ?: Float.NaN }))
            val path = listOf(startEdge + travel - gaps.last()) + trace.series.getValue("edge")
            val dp = density.density
            jumpProblem("released edge", path.zipWithNext { a, b -> abs(b - a) / dp })?.let { fail(it) }
            retreatProblem("released edge", path.map { it / dp })?.let { fail(it) }
            assertTrue(abs(path.last() - target) < SETTLED_DP * dp, "the edge rests at ${path.last()}, the cell edge is $target: $path")
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(landsOn, agent.rowNow().single().gridPlace.cols)
        }
    }

    @Test
    fun aSecondFingerDraggingTheTileMidResizeLeavesNoStretchAfterBothLift() = onRow(listOf(Clock1)) { agent, grid ->
        val handle = selectAndGrab(grid, col = 0, TileEdge.RIGHT)
        onRoot().performTouchInput { down(0, handle) }
        mainClock.advanceTimeBy(FRAME_MS)
        repeat(PARTIAL_LEGS) { leg ->
            onRoot().performTouchInput { moveTo(0, handle + Offset(FINGER_STEP_CELLS * grid.step * (leg + 1), 0f)) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
        val body = grid.cellCenter(0, 0, 1, 1)
        onRoot().performTouchInput { down(1, body) }
        mainClock.advanceTimeBy(FRAME_MS)
        repeat(PARTIAL_LEGS) { leg ->
            onRoot().performTouchInput { moveTo(1, body + Offset(0f, FINGER_STEP_CELLS * grid.step * (leg + 1))) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
        onRoot().performTouchInput { up(1) }
        mainClock.advanceTimeBy(FRAME_MS)
        onRoot().performTouchInput { up(0) }
        mainClock.advanceTimeBy(SAVE_MS)
        val place = agent.rowNow().single().gridPlace
        val drawn = drawnAt(grid, grid.topLeft.x + grid.step * place.col + 1f) ?: fail("the tile is not drawn")
        val left = grid.topLeft.x + grid.step * place.col
        val right = left + grid.step * (place.cols - 1) + grid.cell
        assertTrue(
            abs(drawn.left - left) < SETTLED_DP * density.density && abs(drawn.right - right) < SETTLED_DP * density.density,
            "the tile rests at $drawn, its cell $place spans $left..$right",
        )
    }

    @Test
    fun aSecondFingerCarryingATileOfTheOtherGridMidResizeMovesNothing() = onRow(listOf(Clock1), detail = listOf(Clock1)) { agent, grid ->
        val handle = selectAndGrab(grid, col = 0, TileEdge.RIGHT)
        onRoot().performTouchInput { down(0, handle) }
        mainClock.advanceTimeBy(FRAME_MS)
        repeat(FOLLOW_FRAMES) { leg ->
            onRoot().performTouchInput { moveTo(0, handle + Offset(FINGER_STEP_CELLS * grid.step * (leg + 1), 0f)) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
        val body = grids().detail.cellCenter(0, 0, 1, 1)
        onRoot().performTouchInput { down(1, body) }
        mainClock.advanceTimeBy(HOVER_MS)
        repeat(PARTIAL_LEGS) { leg ->
            onRoot().performTouchInput { moveTo(1, body + Offset(grid.step * (leg + 1) / PARTIAL_LEGS, 0f)) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
        onRoot().performTouchInput { up(1) }
        mainClock.advanceTimeBy(FRAME_MS)
        onRoot().performTouchInput { up(0) }
        mainClock.advanceTimeBy(SAVE_MS)
        assertEquals(0, agent.layout().detail.single().gridPlace.col, "the second finger carried a tile under the resize")
        assertEquals(2, agent.rowNow().single().gridPlace.cols, "the resize of the first finger was lost")
        assertTrue(
            onAllNodesWithContentDescription("Remove").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty(),
            "the second finger dropped the selection of the resized tile",
        )
    }

    @Test
    fun aSecondFingerTapMidResizeKeepsTheResizedTileSelected() = onRow(listOf(Clock1)) { agent, grid ->
        val handle = selectAndGrab(grid, col = 0, TileEdge.RIGHT)
        onRoot().performTouchInput { down(0, handle) }
        mainClock.advanceTimeBy(FRAME_MS)
        repeat(FOLLOW_FRAMES) { leg ->
            onRoot().performTouchInput { moveTo(0, handle + Offset(FINGER_STEP_CELLS * grid.step * (leg + 1), 0f)) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
        onRoot().performTouchInput {
            down(1, grid.cellCenter(3, 0, 1, 1))
            up(1)
        }
        mainClock.advanceTimeBy(HOVER_MS)
        onRoot().performTouchInput { up(0) }
        mainClock.advanceTimeBy(SAVE_MS)
        assertEquals(2, agent.rowNow().single().gridPlace.cols, "the resize of the first finger was lost")
        assertTrue(
            onAllNodesWithContentDescription("Remove").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty(),
            "the second finger dropped the selection of the resized tile",
        )
    }

    @Test
    fun aSecondHandlePulledBeforeTheFirstIsDrawnStretchesNothing() = onRow(listOf(LoneSecond)) { agent, grid ->
        val right = selectAndGrab(grid, col = 1, TileEdge.RIGHT)
        val left = Offset(grid.topLeft.x + grid.step, right.y)
        onRoot().performTouchInput {
            down(0, right)
            down(1, left)
        }
        mainClock.advanceTimeBy(FRAME_MS)
        onRoot().performTouchInput {
            updatePointerTo(0, right + Offset(grid.step, 0f))
            updatePointerTo(1, left - Offset(grid.step, 0f))
            move()
        }
        mainClock.advanceTimeBy(FRAME_MS)
        onRoot().performTouchInput { up(1) }
        mainClock.advanceTimeBy(FRAME_MS)
        onRoot().performTouchInput { up(0) }
        mainClock.advanceTimeBy(SAVE_MS)
        val place = agent.rowNow().single().gridPlace
        assertEquals(1 to 2, place.col to place.cols, "the second handle took the resize over")
    }

    @Test
    fun aPushOutPulledBackBeforeReleaseShrinksToItsCellWithoutAJump() = onRow(SingleRow) { _, grid ->
        val handle = selectAndGrab(grid, col = 0, TileEdge.RIGHT)
        val firstX = grid.topLeft.x + 1f
        onRoot().performTouchInput {
            down(handle)
            (1..PUSH_LEGS).forEach { moveTo(handle + Offset(it * PUSH_STEP_CELLS * grid.step, 0f)) }
        }
        mainClock.advanceTimeBy(HOVER_MS)
        repeat(PULL_LEGS) { leg ->
            onRoot().performTouchInput { moveTo(handle + Offset((PUSH_LEGS - leg - 1) * PUSH_STEP_CELLS * grid.step, 0f)) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
        val atRelease = drawnAt(grid, firstX)?.right ?: fail("the tile is not drawn")
        onRoot().performTouchInput { up() }
        val trace = traceFrames(SETTLE_FRAMES, FRAME_MS, probes = mapOf("edge" to { drawnAt(grid, firstX)?.right ?: Float.NaN }))
        val path = listOf(atRelease) + trace.series.getValue("edge")
        val dp = density.density
        jumpProblem("released edge", path.zipWithNext { a, b -> abs(b - a) / dp })?.let { fail(it) }
        retreatProblem("released edge", path.map { it / dp })?.let { fail(it) }
    }

    @Test
    fun grabbingTheOtherEdgeWhileTheLastOneSettlesKeepsTheSettlingSide() = onRow(listOf(LoneSecond)) { _, grid ->
        val right = selectAndGrab(grid, col = 1, TileEdge.RIGHT)
        val rightEdges = mutableListOf<Float>()
        fun edge() = drawnAt(grid, grid.topLeft.x + grid.step + grid.cell / 2)?.right ?: Float.NaN
        onRoot().performTouchInput { down(right) }
        mainClock.advanceTimeBy(FRAME_MS)
        repeat(PARTIAL_LEGS) { leg ->
            onRoot().performTouchInput { moveTo(right + Offset(FINGER_STEP_CELLS * grid.step * (leg + 1), 0f)) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
        rightEdges += edge()
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(FRAME_MS)
        rightEdges += edge()
        val left = Offset(grid.topLeft.x + grid.step, right.y)
        onRoot().performTouchInput { down(left) }
        mainClock.advanceTimeBy(FRAME_MS)
        rightEdges += edge()
        repeat(PARTIAL_LEGS) { leg ->
            onRoot().performTouchInput { moveTo(left - Offset(FINGER_STEP_CELLS * grid.step * (leg + 1), 0f)) }
            mainClock.advanceTimeBy(FRAME_MS)
            rightEdges += edge()
        }
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(SAVE_MS)
        val rest = edge()
        val dp = density.density
        val snapped = rightEdges.zipWithNext().any { (a, b) -> abs(a - rest) > SETTLED_DP * dp && abs(b - a) > SETTLING_SHARE * abs(a - rest) }
        assertTrue(!snapped, "the settling right edge covered most of what was left in one frame, its cell edge is $rest: $rightEdges")
    }

    @Test
    fun theRemoveButtonRidesTheCornerOfASettlingEdge() = onRow(listOf(Clock1)) { _, grid ->
        val handle = selectAndGrab(grid, col = 0, TileEdge.RIGHT)
        onRoot().performTouchInput { down(handle) }
        mainClock.advanceTimeBy(FRAME_MS)
        repeat(PARTIAL_LEGS) { leg ->
            onRoot().performTouchInput { moveTo(handle + Offset(FINGER_STEP_CELLS * grid.step * (leg + 1), 0f)) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
        onRoot().performTouchInput { up() }
        fun gap(): Float? {
            val button =
                onAllNodesWithContentDescription("Remove").fetchSemanticsNodes(atLeastOneRootRequired = false).firstOrNull()?.boundsInRoot ?: return null
            return button.center.x - (drawnAt(grid, grid.topLeft.x + 1f)?.right ?: return null)
        }
        val gaps = List(SETTLE_FRAMES) { mainClock.advanceTimeBy(FRAME_MS).let { gap() } }
        mainClock.advanceTimeBy(SAVE_MS)
        val rest = gap() ?: fail("no remove button at rest")
        val off = gaps.filterNotNull().map { abs(it - rest) }
        assertTrue(
            off.isNotEmpty() && off.max() < SETTLED_DP * density.density * 2,
            "the remove button left the corner while the edge settled, gap minus the resting gap: ${off.map {
                "%.1f".format(it)
            }}",
        )
    }

    @Test
    fun aTilePulledPastItsLargestSizeShakesInsteadOfStandingStill() = onRow(listOf(OneDeviceBattery)) { agent, grid ->
        val handle = selectAndGrab(grid, col = 2, TileEdge.LEFT)
        val bodyX = grid.topLeft.x + grid.step * 3 + grid.cell / 2
        fun left() = drawnAt(grid, bodyX)?.left ?: fail("the tile is not drawn")
        val rest = left()
        onRoot().performTouchInput { down(handle) }
        mainClock.advanceTimeBy(FRAME_MS)
        val lefts = (1..PUSH_LEGS).map { leg ->
            onRoot().performTouchInput { moveTo(handle - Offset(leg * PUSH_STEP_CELLS * grid.step, 0f)) }
            mainClock.advanceTimeBy(FRAME_MS)
            left()
        } + List(SETTLE_FRAMES) { mainClock.advanceTimeBy(FRAME_MS).let { left() } }
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(SAVE_MS)
        val moved = lefts.map { (it - rest) / density.density }
        assertTrue(
            moved.any {
                it > REFUSE_SHAKE_MIN_DP
            } && moved.any {
                it < -REFUSE_SHAKE_MIN_DP
            },
            "the tile stood still under a pull past its largest size, left edge minus rest in dp: ${moved.map { "%.1f".format(it) }}",
        )
        assertTrue(abs(moved.last()) < SETTLED_DP, "the shake did not come back to the edge: ${moved.last()}")
        assertEquals(2, agent.rowNow().single().gridPlace.cols)
    }

    private fun onRow(row: List<WireWidget>, detail: List<WireWidget> = emptyList(), block: ComposeUiTest.(SampleAgent, Grid) -> Unit) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = row, detail = detail) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            block(agent, grids().row)
        }
    }

    private fun ComposeUiTest.selectAndGrab(grid: Grid, col: Int, edge: TileEdge): Offset {
        val center = grid.cellCenter(col, 0, 1, 1)
        onRoot().performTouchInput { click(center) }
        mainClock.advanceTimeBy(HOVER_MS)
        val left = grid.topLeft.x + grid.step * col
        return Offset(if (edge == TileEdge.RIGHT) left + grid.cell else left, center.y)
    }

    private fun ComposeUiTest.drawnAt(grid: Grid, x: Float): Rect? = onAllNodesWithTag(GRID_TILE_TAG, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .map { it.boundsInRoot }
        .firstOrNull { abs(it.top - grid.topLeft.y) < grid.step / 4 && x in it.left..it.right }

    private fun ComposeUiTest.rightEdge(grid: Grid): Float? = onAllNodesWithTag(GRID_TILE_TAG, useUnmergedTree = true)
        .fetchSemanticsNodes(atLeastOneRootRequired = false)
        .map { it.boundsInRoot }
        .firstOrNull { abs(it.left - grid.topLeft.x) < grid.step / 4 && abs(it.top - grid.topLeft.y) < grid.step / 4 }
        ?.right
}

private const val FRAME_MS = 16L
