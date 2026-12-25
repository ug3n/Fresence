package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.gridPlace
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import fresence.content.v1.TextTile
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private val Left = Clock1.copy(label = "left")
private val Right = Clock1.at(col = 1, row = 0).copy(label = "right")
private val INSIDE_NEIGHBOUR = 10.dp
private val OUTER_HALF_OF_HANDLE = 2.dp
private const val FRAME_MS = 16L
private const val STRETCH_STEPS = 12
private const val NOTE = "Back at six"

@OptIn(ExperimentalTestApi::class)
class EditorTapBesideTest : MainClockTest() {
    @Test
    fun tappingAnotherTileInsideTheSelectedTilesHandleReachSelectsThatTile() = editorWith(listOf(Left, Right)) { _, _ ->
        val row = grids().row
        onRoot().performTouchInput { click(row.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        onRoot().performTouchInput { click(nextToRightTile(row.cellCenter(col = 0, row = 0, cols = 1, rows = 1), row.cell)) }
        mainClock.advanceTimeBy(HOVER_MS)
        val remove = onNodeWithContentDescription("Remove").fetchSemanticsNode().boundsInRoot.center.x
        val left = row.cellCenter(col = 0, row = 0, cols = 1, rows = 1).x
        assertTrue(remove in left - row.step / 2..left + row.step / 2, "remove button at $remove is not on the tapped tile at $left")
    }

    @Test
    fun aTileMovedIntoTheSelectedTilesHandleReachIsSelectedByATapThere() = editorWith(listOf(Left, Clock1.at(col = 2, row = 0))) { browsed, _ ->
        val row = grids().row
        drag(row.cellCenter(col = 2, row = 0, cols = 1, rows = 1)) { it.row.cellCenter(col = 1, row = 0, cols = 1, rows = 1) }
        mainClock.advanceTimeBy(SAVE_MS)
        onRoot().performTouchInput { click(row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        val moved = row.cellCenter(col = 1, row = 0, cols = 1, rows = 1).x
        onRoot().performTouchInput { click(insideLeftOfRightTile(row.cellCenter(col = 1, row = 0, cols = 1, rows = 1), row.cell)) }
        mainClock.advanceTimeBy(HOVER_MS)
        assertEquals(0, browsed(), "the gallery opened on the cell the tile was moved to")
        val remove = onNodeWithContentDescription("Remove").fetchSemanticsNode().boundsInRoot.center.x
        assertTrue(remove in moved - row.step / 2..moved + row.step / 2, "remove button at $remove is not on the moved tile at $moved")
    }

    @Test
    fun afterAStretchATapOnTheNextTileInsideTheMovedHandlesReachSelectsThatTile() = editorWith(listOf(Left, Clock1.at(col = 2, row = 0))) { _, agent ->
        val row = grids().row
        val stretched = row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)
        onRoot().performTouchInput { click(stretched) }
        mainClock.advanceTimeBy(HOVER_MS)
        val handle = stretched + Offset(row.cell / 2, 0f)
        onRoot().performTouchInput { down(handle) }
        for (step in 1..STRETCH_STEPS) {
            onRoot().performTouchInput { moveTo(handle + Offset(row.step * step / STRETCH_STEPS, 0f)) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(SAVE_MS)
        assertEquals(2, agent.rowNow().first().gridPlace.cols, "the tile was not stretched")
        val next = row.cellCenter(col = 2, row = 0, cols = 1, rows = 1)
        onRoot().performTouchInput { click(insideLeftOfRightTile(next, row.cell)) }
        mainClock.advanceTimeBy(HOVER_MS)
        val remove = onAllNodesWithContentDescription("Remove").fetchSemanticsNodes().map { it.boundsInRoot.center.x }
        val onNext = remove.size == 1 && remove.single() in next.x - row.step / 2..next.x + row.step / 2
        assertTrue(onNext, "remove buttons at $remove, the tapped tile is at $next")
    }

    @Test
    fun aTapOnTheSelectedTilesResizeHandleKeepsItSelected() = editorWith(listOf(Left)) { browsed, _ ->
        val row = grids().row
        val center = row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)
        onRoot().performTouchInput { click(center) }
        mainClock.advanceTimeBy(HOVER_MS)
        val pill = center + Offset(row.cell / 2, 0f)
        for (at in listOf(pill, nextToRightTile(center, row.cell))) {
            onRoot().performTouchInput { click(at) }
            mainClock.advanceTimeBy(HOVER_MS)
            val remove = onAllNodesWithContentDescription("Remove").fetchSemanticsNodes()
            assertEquals(1, remove.size, "a tap on the resize handle at $at took the selection off the tile")
        }
        assertEquals(0, browsed(), "a tap on the resize handle opened the gallery")
    }

    @Test
    fun aTapOnTheOuterHalfOfTheLeftOrTopResizeHandleKeepsTheTileSelected() =
        editorWith(emptyList(), detail = listOf(Clock1.at(col = 1, row = 1))) { browsed, _ ->
            val center = grids().detail.cellCenter(col = 1, row = 1, cols = 1, rows = 1)
            onRoot().performTouchInput { click(center) }
            mainClock.advanceTimeBy(HOVER_MS)
            val outside = grids().detail.cell / 2 + with(density) { OUTER_HALF_OF_HANDLE.toPx() }
            for ((edge, at) in listOf("left" to center - Offset(outside, 0f), "top" to center - Offset(0f, outside))) {
                onRoot().performTouchInput { click(at) }
                mainClock.advanceTimeBy(HOVER_MS)
                val remove = onAllNodesWithContentDescription("Remove").fetchSemanticsNodes()
                assertEquals(1, remove.size, "a tap on the outer half of the $edge resize handle took the selection off the tile")
            }
            assertEquals(0, browsed(), "a tap on the resize handle opened the gallery")
        }

    @Test
    fun aMouseClickOnTheHandleOfATileThatIsOnlyHoveredSelectsIt() = editorWith(listOf(Left), hover = true, width = WIDE_WINDOW_WIDTH) { _, _ ->
        val row = grids(wide = true).row
        val center = row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)
        onRoot().performMouseInput { moveTo(center) }
        mainClock.advanceTimeBy(HOVER_MS)
        onRoot().performMouseInput { click(nextToRightTile(center, row.cell)) }
        mainClock.advanceTimeBy(HOVER_MS)
        onRoot().performMouseInput { moveTo(Offset.Zero) }
        mainClock.advanceTimeBy(HOVER_MS)
        assertEquals(1, onAllNodesWithContentDescription("Remove").fetchSemanticsNodes().size, "the click did not select the tile")
    }

    @Test
    fun removingATileDoesNotOpenTheGalleryOnItsCell() = editorWith(listOf(Left)) { browsed, agent ->
        val row = grids().row
        onRoot().performTouchInput { click(row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        onNodeWithContentDescription("Remove").performTouchInput { click() }
        mainClock.advanceTimeBy(SAVE_MS)
        assertEquals(emptyList(), agent.rowNow())
        assertEquals(0, browsed(), "the gallery opened on the freed cell")
    }

    @Test
    fun afterAMouseRemovesATileTheNextTileDoesNotShowHoverHandles() = editorWith(listOf(Left, Clock1.at(col = 2, row = 0)), hover = true) { _, agent ->
        val row = grids().row
        onRoot().performMouseInput { moveTo(row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        val remove = onNodeWithContentDescription("Remove").fetchSemanticsNode().boundsInRoot.center
        onRoot().performMouseInput { moveTo(remove) }
        mainClock.advanceTimeBy(HOVER_MS)
        onRoot().performMouseInput { click(remove) }
        repeat((HOVER_MS / FRAME_MS).toInt()) { frame ->
            mainClock.advanceTimeBy(FRAME_MS)
            assertTrue(
                onAllNodesWithContentDescription("Remove").fetchSemanticsNodes().isEmpty(),
                "frame $frame after the removal the tile that took the removed one's index shows hover handles under a pointer that is not on it",
            )
        }
        assertEquals(1, agent.rowNow().size)
    }

    @Test
    fun deleteRemovesTheSelectedTileOnceAndUndoPutsItBackSelected() =
        editorWith(listOf(clockTile(col = 0, label = "Tokyo"), clockTile(col = 1)), hover = true, width = WIDE_WINDOW_WIDTH) { _, agent ->
            val before = agent.rowNow()
            onRoot().performMouseInput { click(grids(wide = true).row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            repeat(3) { onRoot().performKeyInput { pressKey(Key.Delete) } }
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(before.drop(1), agent.rowNow())
            onNodeWithText("Undo").performClick()
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(before.toSet(), agent.rowNow().toSet())
            onNodeWithContentDescription("Close").assertExists()
        }

    @Test
    fun aTileRemovedOnThePhoneComesBackWithUndoAfterTheSheetHasLeft() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        mainClock.autoAdvance = false
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        showCardEditor(agent)
        mainClock.advanceTimeBy(HOVER_MS)
        val tiles = onAllNodesWithTag(GRID_TILE_TAG).fetchSemanticsNodes().size
        onAllNodesWithTag(GRID_TILE_TAG).onFirst().performClick()
        mainClock.advanceTimeBy(HOVER_MS)
        onNodeWithContentDescription("Remove").performClick()
        mainClock.advanceTimeBy(HOVER_MS)
        assertEquals(tiles - 1, onAllNodesWithTag(GRID_TILE_TAG).fetchSemanticsNodes().size)
        onNodeWithText("Undo").performClick()
        mainClock.advanceTimeBy(HOVER_MS)
        assertEquals(tiles, onAllNodesWithTag(GRID_TILE_TAG).fetchSemanticsNodes().size)
    }

    @Test
    fun deleteAndBackspaceInATextFieldLeaveTheTileOnTheCard() =
        editorWith(listOf(WireWidget(text = TextTile(text = NOTE)).at(0, 0, 2, 1)), hover = true, width = WIDE_WINDOW_WIDTH) { _, agent ->
            onRoot().performMouseInput { click(grids(wide = true).row.cellCenter(col = 0, row = 0, cols = 2, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNode(hasSetTextAction() and hasText(NOTE)).performClick()
            onNode(hasSetTextAction() and hasText(NOTE)).performTextClearance()
            mainClock.advanceTimeBy(HOVER_MS)
            repeat(3) {
                onRoot().performKeyInput {
                    pressKey(Key.Backspace)
                    pressKey(Key.Delete)
                }
            }
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(1, agent.rowNow().size)
        }

    private fun ComposeUiTest.nextToRightTile(leftCenter: Offset, cell: Float) =
        Offset(leftCenter.x + cell / 2 - with(density) { INSIDE_NEIGHBOUR.toPx() }, leftCenter.y)

    private fun ComposeUiTest.insideLeftOfRightTile(rightCenter: Offset, cell: Float) =
        Offset(rightCenter.x - cell / 2 + with(density) { INSIDE_NEIGHBOUR.toPx() }, rightCenter.y)

    private fun editorWith(
        row: List<WireWidget>,
        hover: Boolean = false,
        width: Int = SHEET_WINDOW_WIDTH,
        detail: List<WireWidget> = emptyList(),
        check: ComposeUiTest.(browsed: () -> Int, SampleAgent) -> Unit,
    ) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { if (detail.isEmpty()) agent.setLayout(row = row) else agent.setLayout(row = row, detail = detail) }
        runDesktopOnMainClock(width, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            var browsed = 0
            val platform = if (hover) {
                object : BarePlatform() {
                    override val hasHover = true
                }
            } else {
                TestPlatform
            }
            showEditor(agent, platform = platform, onBrowsed = { browsed++ })
            check({ browsed }, agent)
        }
    }
}
