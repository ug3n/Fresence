package app.fresence.ui.editor

import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val First = Clock1.copy(label = "first")
private val Second = Clock1.at(col = 1, row = 0).copy(label = "second")

@OptIn(ExperimentalTestApi::class)
class EditorScreenTest : MainClockTest() {
    @Test
    fun noTileIsSelectedUntilOneIsTapped() = screen(listOf(First, Second)) { _ ->
        assertTrue(onAllNodesWithContentDescription("Remove").fetchSemanticsNodes().isEmpty(), "a tile showed its handles before any tap")
    }

    @Test
    fun tappingATileSelectsOnlyThatTile() = screen(listOf(First, Second)) { _ ->
        tapRowCell(col = 1)

        assertEquals(1, onAllNodesWithContentDescription("Remove").fetchSemanticsNodes().size)
    }

    @Test
    fun removingTheSelectedTileKeepsTheOthersInTheSavedCard() = screen(listOf(First, Second)) { agent ->
        tapRowCell(col = 1)
        onNodeWithContentDescription("Remove").performTouchInput { click() }
        mainClock.advanceTimeBy(SAVE_MS)

        assertEquals(listOf("first"), agent.rowNow().map { it.label })
    }

    @Test
    fun anEmptyCardSavesNothingWhileItIsOnlyOpened() = screen(emptyList()) { agent ->
        mainClock.advanceTimeBy(SAVE_MS)

        assertEquals(emptyList(), agent.rowNow())
    }

    private fun ComposeUiTest.tapRowCell(col: Int) {
        val row = grids().row
        onRoot().performTouchInput { click(row.cellCenter(col = col, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
    }

    private fun screen(row: List<WireWidget>, check: ComposeUiTest.(SampleAgent) -> Unit) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = row) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            check(agent)
        }
    }
}
