package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import kotlinx.coroutines.runBlocking
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val DRAG_STEP_CELLS = 0.3f
private val ThreeTiles = (0 until 3).map { Clock1.at(col = it, row = 0) }
private val FullRow = listOf(Clock1, Clock1.at(col = 1, row = 0, cols = 2, rows = 1), WallTile)

@OptIn(ExperimentalTestApi::class)
class EditorIdentityTest : MainClockTest() {
    @Test
    fun removingATileLeavesEverySlotDrawingTheTileItRemembers() = onRow(ThreeTiles) { _, row ->
        onRoot().performTouchInput { click(row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        onNodeWithContentDescription("Remove").performClick()
        mainClock.advanceTimeBy(SAVE_MS)
        assertSlotsDrawWhatTheyRemember(expected = 2)
    }

    @Test
    fun addingATileInFrontLeavesEverySlotDrawingTheTileItRemembers() = onRow(ThreeTiles.drop(1)) { agent, _ ->
        runBlocking { agent.setLayout(row = listOf(Clock1.at(col = 3, row = 0)) + ThreeTiles.drop(1)) }
        mainClock.advanceTimeBy(SAVE_MS)
        assertSlotsDrawWhatTheyRemember(expected = 3)
    }

    @Test
    fun undoingAPushOutLeavesEverySlotDrawingTheTileItRemembers() = onRow(FullRow) { _, row ->
        val place = FullRow[0].gridPlace
        val center = row.cellCenter(place.col, 0, place.cols, 1)
        onRoot().performTouchInput { click(center) }
        mainClock.advanceTimeBy(HOVER_MS)
        val handle = Offset(row.topLeft.x + row.step * (place.col + place.cols - 1) + row.cell, center.y)
        onRoot().performTouchInput {
            down(handle)
            val moves = (2.4f / DRAG_STEP_CELLS).roundToInt()
            repeat(moves) { moveTo(handle + Offset(row.step * 2.4f * (it + 1) / moves, 0f)) }
        }
        mainClock.advanceTimeBy(HOVER_MS)
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(SAVE_MS)
        onNodeWithText("1 removed").assertExists()
        assertSlotsDrawWhatTheyRemember(expected = 2)
        onNodeWithText("Undo").performClick()
        mainClock.advanceTimeBy(SAVE_MS)
        assertSlotsDrawWhatTheyRemember(expected = 3)
    }

    private fun ComposeUiTest.assertSlotsDrawWhatTheyRemember(expected: Int) {
        val slots = onAllNodes(SemanticsMatcher.keyIsDefined(RememberedTileId), useUnmergedTree = true).fetchSemanticsNodes()
        assertEquals(expected, slots.size, "slots ${slots.map { it.config.getOrNull(RememberedTileId) }}")
        slots.forEach { slot ->
            val remembered = slot.config[RememberedTileId]
            assertEquals(listOf(remembered), slot.drawnIds(), "a slot remembering $remembered draws another tile")
        }
        assertTrue(slots.map { it.config[RememberedTileId] }.toSet().size == slots.size, "two slots remember one tile")
    }

    private fun SemanticsNode.drawnIds(): List<String> = listOfNotNull(config.getOrNull(DrawnTileId)) + children.flatMap { it.drawnIds() }

    private fun onRow(row: List<WireWidget>, check: ComposeUiTest.(SampleAgent, Grid) -> Unit) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = row) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            mainClock.advanceTimeBy(HOVER_MS)
            check(agent, grids().row)
        }
    }
}
