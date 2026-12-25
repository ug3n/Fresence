package app.fresence.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.Place
import app.fresence.card.tile.gridPlace
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val DRAG_STEP_CELLS = 0.3f
private const val PUSH_UNDO_GONE_MS = 7_000L
private const val DEPART_FRAME_MS = 16L
private const val DEPART_FRAMES = 2
private const val DEPART_TRACE_FRAMES = 60
private val PusherTwoCols = Clock1.at(col = 0, row = 0, cols = 2, rows = 1)
private val PusherWide = Clock1.at(col = 0, row = 0, cols = 3, rows = 1)
private val SqueezedToWall = Clock1.at(col = 3, row = 0, cols = 1, rows = 1)
private val FullRow = listOf(Clock1, Clock1.at(col = 1, row = 0, cols = 2, rows = 1), WallTile)
private val SingleCells = (0 until 4).map { Clock1.at(col = it, row = 0) }

private fun cells(col: Int, cols: Int) = Place(col = col, row = 0, cols = cols, rows = 1)

@OptIn(ExperimentalTestApi::class)
class EditorStretchTest : MainClockTest() {
    @Test
    fun stretchingPastTheWallPushesTheWallTileOut() = stretchRow(FullRow, pusher = 0, travel = listOf(2.4f)) { agent, _ ->
        assertEquals(listOf(PusherWide, SqueezedToWall), agent.rowNow())
    }

    @Test
    fun pullingBackBeforeReleaseKeepsEveryTile() = stretchRow(FullRow, pusher = 0, travel = listOf(2.4f, 1.1f)) { agent, _ ->
        assertEquals(listOf(PusherTwoCols, Squeezed, WallTile), agent.rowNow())
    }

    @Test
    fun eachFurtherTilePushedOutNeedsItsOwnPress() = stretchRow(SingleCells, pusher = 0, travel = listOf(1.6f)) { agent, _ ->
        assertEquals(listOf(cells(0, 2), cells(2, 1), cells(3, 1)), agent.rowNow().map { it.gridPlace })
    }

    @Test
    fun pressingOnPushesTheNextTileOut() = stretchRow(SingleCells, pusher = 0, travel = listOf(2.4f)) { agent, _ ->
        assertEquals(listOf(cells(0, 3), cells(3, 1)), agent.rowNow().map { it.gridPlace })
    }

    @Test
    fun undoAfterPushOutBringsBackTheRow() = stretchRow(FullRow, pusher = 0, travel = listOf(2.4f)) { agent, _ ->
        onNodeWithText("1 removed").assertExists()
        onNodeWithText("Undo").performClick()
        mainClock.advanceTimeBy(SAVE_MS)
        assertEquals(FullRow.toSet(), agent.rowNow().toSet())
        assertEquals(FullRow.size, agent.rowNow().size)
    }

    @Test
    fun pushOutUndoSitsBesideTheTileSheetHandle() = stretchRow(FullRow, pusher = 0, travel = listOf(2.4f)) { _, _ ->
        val undo = onNodeWithText("1 removed").fetchSemanticsNode().boundsInRoot
        val handle = onNodeWithTag(app.fresence.uikit.SHEET_HANDLE_TAG).fetchSemanticsNode().boundsInRoot
        assertTrue(undo.left >= handle.right, "undo $undo is not right of the handle $handle")
        assertTrue(undo.top <= handle.center.y && undo.bottom >= handle.center.y, "undo $undo is off the handle row $handle")
    }

    @Test
    fun pushOutUndoWordStaysOnOneLineAtLargestFontScale() = runDesktopOnMainClock(400, 200) {
        setContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(density.density, fontScale = 2f)) {
                Box(Modifier.width(150.dp)) { PushedOutUndo(PushedOut(1) {}, {}) }
            }
        }
        val undo = onNodeWithText("Undo").fetchSemanticsNode().boundsInRoot
        assertTrue(undo.width > undo.height, "undo $undo wraps letter by letter")
    }

    @Test
    fun pushOutUndoLeavesWhenItsWindowRunsOut() = stretchRow(FullRow, pusher = 0, travel = listOf(2.4f)) { _, _ ->
        onNodeWithText("1 removed").assertExists()
        mainClock.advanceTimeBy(PUSH_UNDO_GONE_MS)
        onNodeWithText("1 removed").assertDoesNotExist()
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun selectionStaysOnTheStretchedTileWhenAnEarlierTileIsPushedOut() =
        stretchRow(listOf(WallTile, FullRow[1], FullRow[0]), pusher = 2, travel = listOf(2.4f)) {
                agent,
                row,
            ->
            assertEquals(listOf(SqueezedToWall, PusherWide), agent.rowNow())
            val third = row.cellCenter(col = 2, row = 0, cols = 1, rows = 1).x
            val remove = onNodeWithContentDescription("Remove").fetchSemanticsNode().boundsInRoot.center.x
            assertTrue(remove in third - row.step / 2..third + row.step / 2, "remove button at $remove is not on the stretched tile")
        }

    @Test
    fun aTileStretchedOutOfTheGridLeavesInFramesAndIsGoneAtRest() = stretchRow(
        FullRow,
        pusher = 0,
        travel = listOf(2.4f),
        beforeRest = { atRelease ->
            val counts = List(DEPART_TRACE_FRAMES) { clockTiles().also { mainClock.advanceTimeBy(DEPART_FRAME_MS) } }
            assertEquals(listOf(atRelease), counts.take(1), "counts $atRelease then $counts")
            assertTrue(counts.last() < atRelease, "the tile pushed out never left: $atRelease then $counts")
            assertTrue(counts.drop(1).take(DEPART_FRAMES).all { it == atRelease }, "the tile pushed out was cut in its first frames: $atRelease then $counts")
        },
    ) { agent, _ ->
        assertEquals(listOf(PusherWide, SqueezedToWall), agent.rowNow())
    }

    @Test
    fun pushingOnAfterNeighboursMovedAsideRemovesOnlyTheTileInTheWay() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val above = Clock1.at(col = 2, row = 1, cols = 2, rows = 1)
        val stretched = Clock1.at(col = 2, row = 2, cols = 2, rows = 2)
        val left = listOf(Clock1.at(col = 0, row = 0, cols = 2), Clock1.at(col = 0, row = 1, rows = 2), Clock1.at(col = 0, row = 3, cols = 2))
        val detail = left + listOf(Clock1.at(col = 2, row = 0), Clock1.at(col = 3, row = 0), above, stretched)
        runBlocking { agent.setLayout(detail = detail) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, TALL_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val grid = grids().detail
            val center = grid.cellCenter(col = 2, row = 2, cols = 2, rows = 2)
            onRoot().performTouchInput { click(center) }
            mainClock.advanceTimeBy(HOVER_MS)
            val handle = Offset(center.x, grid.topLeft.y + grid.step * 2)
            val stops = listOf(0f, 1f, 2.4f)
            onRoot().performTouchInput {
                down(handle)
                stops.zipWithNext().forEach { (from, to) ->
                    val moves = (abs(to - from) / DRAG_STEP_CELLS).roundToInt().coerceAtLeast(1)
                    repeat(moves) { moveTo(handle - Offset(0f, grid.step * (from + (to - from) * (it + 1) / moves))) }
                    mainClock.advanceTimeBy(HOVER_MS)
                }
                up()
            }
            mainClock.advanceTimeBy(SAVE_MS)
            val places = agent.layout().detail.map { it.gridPlace }
            onNodeWithText("1 removed").assertExists()
            assertEquals(detail.size - 1, places.size, "placed $places")
            assertTrue(Place(col = 1, row = 1, cols = 1, rows = 1) in places && Place(col = 1, row = 2, cols = 1, rows = 1) in places, "placed $places")
            assertTrue(Place(col = 2, row = 0, cols = 2, rows = 4) in places, "placed $places")
        }
    }

    private fun ComposeUiTest.clockTiles() = onAllNodes(hasText("15", substring = true)).fetchSemanticsNodes().size

    private fun stretchRow(
        row: List<WireWidget>,
        pusher: Int,
        travel: List<Float>,
        beforeRest: ComposeUiTest.(Int) -> Unit = {},
        check: ComposeUiTest.(SampleAgent, Grid) -> Unit,
    ) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = row) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val grid = grids().row
            val place = row[pusher].gridPlace
            val center = grid.cellCenter(place.col, 0, place.cols, 1)
            onRoot().performTouchInput { click(center) }
            mainClock.advanceTimeBy(HOVER_MS)
            val handle = Offset(grid.topLeft.x + grid.step * (place.col + place.cols - 1) + grid.cell, center.y)
            val stops = listOf(0f) + travel
            onRoot().performTouchInput {
                down(handle)
                stops.zipWithNext().forEach { (from, to) ->
                    val moves = (abs(to - from) / DRAG_STEP_CELLS).roundToInt().coerceAtLeast(1)
                    repeat(moves) { moveTo(handle + Offset(grid.step * (from + (to - from) * (it + 1) / moves), 0f)) }
                }
            }
            mainClock.advanceTimeBy(HOVER_MS)
            val atRelease = clockTiles()
            onRoot().performTouchInput { up() }
            mainClock.advanceTimeBy(DEPART_FRAME_MS)
            beforeRest(atRelease)
            mainClock.advanceTimeBy(SAVE_MS)
            check(agent, grid)
        }
    }
}
