package app.fresence.ui.editor

import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SkikoComposeUiTest
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.gridPlace
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.FeltHaptics
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.room.composedFrames
import app.fresence.uikit.Haptic
import app.fresence.uikit.cancelTouch
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

private const val DROP_SLOP_SHARE = 0.45f
private const val DROP_MOVE_SHARE = 0.1f
private const val DROP_MOVES = 3
private const val DROP_HOLD_MS = 300L
private const val DROP_FRAME_MS = 16L
private const val DROP_SPEED_GAIN = 0.15f
private const val DROP_OFF_CENTER_SHARE = 0.3f
private const val SETTLE_FRAMES = 8
private const val CATALOG_HOLD_MS = 800L
private const val CATALOG_THUMB_SHARE = 0.35f
private const val CATALOG_MOVES = 24
private const val CATALOG_MOVE_PX = 0.5f
private const val RESTARTING_FONT_SCALE = 1.001f
private const val STRETCH_MOVES = 16
private const val STRETCH_MOVE_SHARE = 0.08f
private const val JUST_BEFORE_MS = 300L

@OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class, InternalComposeUiApi::class)
class EditorCarryTest : MainClockTest() {
    @Test
    fun aCatalogCarryRecomposesTheGridOnlyWhenTheFingerEntersAnotherGrid() = runDesktopOnMainClock(SHEET_WINDOW_WIDTH, TALL_HEIGHT) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent)
        onRoot().performTouchInput { click(grids().row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        mainClock.autoAdvance = true
        onNodeWithText("Date").performScrollTo()
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(DROP_FRAME_MS)
        val offer = onNodeWithText("Date").fetchSemanticsNode().boundsInRoot
        val thumb = Offset(offer.center.x, offer.top + offer.height * CATALOG_THUMB_SHARE)
        val detail = grids().detail.cellCenter(col = 1, row = 1, cols = 2, rows = 1)
        onRoot().performTouchInput { down(thumb) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        onRoot().performTouchInput { moveTo(detail, delayMillis = DROP_FRAME_MS) }
        mainClock.advanceTimeBy(HOVER_MS)
        val runs = composedFrames(CATALOG_MOVES) { move ->
            onRoot().performTouchInput { moveTo(detail + Offset(move * CATALOG_MOVE_PX, 0f), delayMillis = DROP_FRAME_MS) }
        }
        assertEquals(emptyList(), runs.framesComposing("Grid"), "the grid recomposed on pointer moves inside it")
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(SAVE_MS)
    }

    @Test
    fun flickedWidgetReachesItsCellSoonerThanAHeldOne() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val grid = grids().detail
            val rowCenter = grid.topLeft.y + grid.cell / 2
            fun tile() = onAllNodes(hasText("15", substring = true)).fetchSemanticsNodes()
                .map { it.boundsInRoot.center }
                .first { abs(it.y - rowCenter) < grid.cell / 2 }.x
            onRoot().performTouchInput { click(grid.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            fun coveredAfterDrop(col: Int, flick: Boolean): List<Float> {
                onRoot().performTouchInput {
                    down(grid.cellCenter(col = col - 1, row = 0, cols = 1, rows = 1))
                    moveBy(Offset(grid.step * DROP_SLOP_SHARE, 0f))
                    repeat(DROP_MOVES) { moveBy(Offset(grid.step * DROP_MOVE_SHARE, 0f)) }
                    if (!flick) moveBy(Offset(1f, 0f), delayMillis = DROP_HOLD_MS)
                }
                mainClock.advanceTimeBy(DROP_FRAME_MS)
                val released = tile()
                onRoot().performTouchInput { up() }
                val trace = List(8) {
                    mainClock.advanceTimeBy(DROP_FRAME_MS)
                    tile()
                }
                val way = grid.cellCenter(col = col, row = 0, cols = 1, rows = 1).x - released
                mainClock.advanceTimeBy(HOVER_MS)
                return listOf((trace[1] - released) / way, (trace[2] - released) / way)
            }
            val (heldSecond, held) = coveredAfterDrop(col = 1, flick = false)
            val (flickedSecond, flicked) = coveredAfterDrop(col = 2, flick = true)
            assertTrue(flickedSecond > heldSecond, "the second frame after a flick covered $flickedSecond of the way, a held tile $heldSecond")
            assertTrue(flickedSecond > 0f, "a flicked tile did not move on in the fling direction in its second frame: $flickedSecond")
            assertTrue(flicked > held + DROP_SPEED_GAIN, "a flicked tile covered $flicked of the way in 3 frames, a held one $held")
            assertEquals(listOf(Clock1.at(col = 2, row = 0, cols = 1, rows = 1)), agent.layout().withoutIds().detail)
        }
    }

    @Test
    fun aDroppedTileKeepsItsRemoveButtonOnItsCornerWhileItSettles() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val grid = grids().detail
            val rowCenter = grid.topLeft.y + grid.cell / 2
            fun tile() = onAllNodes(hasText("15", substring = true)).fetchSemanticsNodes()
                .map { it.boundsInRoot.center }
                .first { abs(it.y - rowCenter) < grid.cell }
            fun remove() = onAllNodes(hasContentDescription("Remove")).fetchSemanticsNodes().singleOrNull()?.boundsInRoot?.center
            onRoot().performTouchInput { click(grid.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val corner = remove()!! - tile()
            onRoot().performTouchInput {
                down(grid.cellCenter(col = 0, row = 0, cols = 1, rows = 1))
                moveBy(Offset(grid.step * DROP_SLOP_SHARE, 0f))
                moveBy(Offset(grid.step * DROP_OFF_CENTER_SHARE, grid.step * DROP_OFF_CENTER_SHARE))
                moveBy(Offset(1f, 0f), delayMillis = DROP_HOLD_MS)
            }
            mainClock.advanceTimeBy(DROP_FRAME_MS)
            onRoot().performTouchInput { up() }
            val frames = List(SETTLE_FRAMES) {
                mainClock.advanceTimeBy(DROP_FRAME_MS)
                tile() to remove()
            }
            assertTrue((frames[2].first - frames.last().first).getDistance() > 1f, "the dropped tile did not settle over frames: ${frames.map { it.first }}")
            frames.drop(1).forEachIndexed { frame, (tile, button) ->
                assertTrue(button != null, "no remove button on the dropped tile ${frame + 2} frames after the release, tile at $tile")
                assertTrue((button - tile - corner).getDistance() < 2f, "remove button at $button, tile at $tile, frame ${frame + 2}")
            }
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(listOf(Clock1.at(col = 1, row = 0, cols = 1, rows = 1)), agent.layout().withoutIds().detail)
        }
    }

    @Test
    fun rowWidgetLandsWhereDroppedInDetail() = carry(
        layout = WireLayout(row = listOf(Clock1)),
        from = GridKind.ROW,
        dropAt = { grids -> grids.detail.cellCenter(col = 2, row = 1, cols = 1, rows = 1) },
    ) { saved ->
        assertEquals(emptyList(), saved.row)
        assertEquals(listOf(Clock1.at(col = 2, row = 1, cols = 1, rows = 1)), saved.detail)
    }

    @Test
    fun tallDetailWidgetFlattensIntoRow() = carry(
        layout = WireLayout(detail = listOf(Clock2)),
        from = GridKind.DETAIL,
        dropAt = { grids -> grids.row.cellCenter(col = 1, row = 0, cols = 2, rows = 1) },
    ) { saved ->
        assertEquals(listOf(Clock2.at(col = 1, row = 0, cols = 2, rows = 1)), saved.row)
        assertEquals(emptyList(), saved.detail)
    }

    @Test
    fun leavingRightAfterDropKeepsTheEdit() = carry(
        layout = WireLayout(row = listOf(Clock1)),
        from = GridKind.ROW,
        dropAt = { grids -> grids.detail.cellCenter(col = 2, row = 1, cols = 1, rows = 1) },
        afterDrop = {
            onNodeWithContentDescription("Back").performClick()
            mainClock.advanceTimeBy(LEAVE_MS)
            onNodeWithContentDescription("Back").assertDoesNotExist()
        },
    ) { saved ->
        assertEquals(listOf(Clock1.at(col = 2, row = 1, cols = 1, rows = 1)), saved.detail)
    }

    @Test
    fun dropOutsideGridKeepsWidgetWhereItWas() {
        val layout = WireLayout(row = listOf(Clock1))
        carry(layout, from = GridKind.ROW, dropAt = { grids -> grids.row.topLeft - Offset(0f, grids.row.step * 2) }) { saved ->
            assertEquals(layout.row, saved.row)
            assertEquals(emptyList(), saved.detail)
        }
    }

    @Test
    fun mouseDragMovesTheWidgetWhileTheSheetIsOpen() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1)) }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val detail = grids().detail
            onRoot().performMouseInput { click(detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performMouseInput {
                press()
                repeat(detail.step.toInt()) { moveBy(Offset(0f, 1f)) }
            }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performMouseInput { release() }
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(listOf(Clock1.at(col = 0, row = 1, cols = 1, rows = 1)), agent.layout().withoutIds().detail)
        }
    }

    @Test
    fun movedWidgetStaysWhereTheFingerLeftItWhenTheGridDoesNotScroll() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1)) }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val detail = grids().detail
            val start = detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)
            onRoot().performMouseInput { click(start) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performMouseInput {
                press()
                moveBy(Offset(0f, detail.step))
            }
            mainClock.advanceTimeBy(HOVER_MS)
            val tile = onNode(hasText("15", substring = true) and isFocused()).fetchSemanticsNode().boundsInRoot.center
            assertTrue(tile.y - start.y > detail.step / 2, "tile at $tile, started at $start")
            onRoot().performMouseInput { release() }
        }
    }

    @Test
    fun movedWidgetStaysUnderTheFingerWhileTheSheetIsRaised() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 3, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val unpanned = grids().detail
            onRoot().performTouchInput { click(unpanned.cellCenter(col = 0, row = 3, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val removeTop = onNodeWithContentDescription("Remove").fetchSemanticsNode().boundsInRoot.top
            val start = Offset(unpanned.cellCenter(col = 0, row = 0, cols = 1, rows = 1).x, removeTop + with(density) { 8.dp.toPx() } + unpanned.cell / 2)
            onRoot().performTouchInput {
                down(start)
                moveBy(Offset(unpanned.step / 2, 0f))
                moveBy(Offset(unpanned.step / 2, 0f))
            }
            mainClock.advanceTimeBy(HOVER_MS)
            val finger = start + Offset(unpanned.step, 0f)
            val tile = onNode(hasText("15", substring = true) and isFocused()).fetchSemanticsNode().boundsInRoot.center
            assertTrue((tile - finger).getDistance() < unpanned.cell / 4, "tile at $tile, finger at $finger")
            onRoot().performTouchInput { up() }
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(listOf(Clock1.at(col = 1, row = 3, cols = 1, rows = 1)), agent.layout().withoutIds().detail)
        }
    }

    @Test
    fun aCarryToTheOtherGridThatTheSystemCancelsReturnsTheTile() = carriedToTheOtherGrid {
        cancelTouch(onRoot())
    }

    @Test
    fun aCarriedTileIsNotLeftAliveWhenTheWindowSwapsItsShell() {
        var layoutClass by mutableStateOf(LayoutClass.PHONE)
        carriedToTheOtherGrid(layoutClass = { layoutClass }) {
            layoutClass = LayoutClass.DESKTOP
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { up() }
            layoutClass = LayoutClass.PHONE
            mainClock.advanceTimeBy(HOVER_MS)
        }
    }

    @Test
    fun aTileDroppedInTheOtherGridLeavesNoSwapPreviewBehind() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val neighbor = Clock1.at(col = 1, row = 0, cols = 1, rows = 1)
        runBlocking { agent.updateLayout { WireLayout(row = listOf(Clock1, neighbor)) } }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val grids = grids()
            fun tiles() = onAllNodesWithTag(GRID_TILE_TAG).fetchSemanticsNodes().map { it.positionInRoot }.sortedBy { it.x }
            val (first, second) = tiles()
            onRoot().performTouchInput { down(grids.row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(LONG_PRESS_MS)
            onRoot().performTouchInput { moveTo(grids.row.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            assertTrue(tiles().any { abs(it.x - first.x) < 1f }, "no swap preview to leave behind: ${tiles()}")
            onRoot().performTouchInput { moveTo(grids.detail.cellCenter(col = 2, row = 1, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { up() }
            mainClock.advanceTimeBy(SAVE_MS)
            val saved = agent.layout().withoutIds()
            assertEquals(listOf(neighbor) to listOf(Clock1.at(col = 2, row = 1, cols = 1, rows = 1)), saved.row to saved.detail)
            assertEquals(second, tiles().minBy { it.y }, "the neighbor kept its swap preview: ${tiles()}")
        }
    }

    @Test
    fun aFingerLandedDuringACarryLiftsNothingAfterIt() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val neighbor = Clock1.at(col = 2, row = 0, cols = 1, rows = 1)
        runBlocking { agent.updateLayout { WireLayout(row = listOf(Clock1, neighbor)) } }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val grids = grids()
            val carrying = 0
            val resting = 1
            onRoot().performTouchInput { down(carrying, grids.row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(LONG_PRESS_MS)
            onRoot().performTouchInput { moveTo(carrying, grids.row.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput {
                down(resting, grids.row.cellCenter(col = 2, row = 0, cols = 1, rows = 1))
                up(carrying)
            }
            mainClock.advanceTimeBy(LONG_PRESS_MS)
            onRoot().performTouchInput { moveTo(resting, grids.detail.cellCenter(col = 2, row = 1, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { up(resting) }
            mainClock.advanceTimeBy(SAVE_MS)
            val saved = agent.layout().withoutIds()
            assertEquals(listOf(Clock1.at(col = 1, row = 0, cols = 1, rows = 1), neighbor) to emptyList(), saved.row to saved.detail)
        }
    }

    @Test
    fun aFingerLandedJustBeforeACarryLiftsNothingAfterIt() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val neighbor = Clock1.at(col = 2, row = 0, cols = 1, rows = 1)
        runBlocking { agent.updateLayout { WireLayout(row = listOf(Clock1, neighbor)) } }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val grids = grids()
            val carrying = 0
            val resting = 1
            onRoot().performTouchInput { down(carrying, grids.row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(JUST_BEFORE_MS)
            onRoot().performTouchInput { down(resting, grids.row.cellCenter(col = 2, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(JUST_BEFORE_MS)
            onRoot().performTouchInput { up(carrying) }
            mainClock.advanceTimeBy(LONG_PRESS_MS)
            onRoot().performTouchInput { moveTo(resting, grids.detail.cellCenter(col = 2, row = 1, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { up(resting) }
            mainClock.advanceTimeBy(SAVE_MS)
            val saved = agent.layout().withoutIds()
            assertEquals(listOf(Clock1, neighbor) to emptyList(), saved.row to saved.detail)
        }
    }

    @Test
    fun aFingerLandedDuringACarryThatBackEndsLiftsNothing() {
        val back = TestBack()
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val neighbor = Clock1.at(col = 2, row = 0, cols = 1, rows = 1)
        runBlocking { agent.updateLayout { WireLayout(row = listOf(Clock1, neighbor)) } }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent, back = back)
            val grids = grids()
            val carrying = 0
            val resting = 1
            onRoot().performTouchInput { down(carrying, grids.row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(LONG_PRESS_MS)
            onRoot().performTouchInput { down(resting, grids.row.cellCenter(col = 2, row = 0, cols = 1, rows = 1)) }
            back.back()
            mainClock.advanceTimeBy(LONG_PRESS_MS)
            onRoot().performTouchInput { moveTo(resting, grids.detail.cellCenter(col = 2, row = 1, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput {
                up(resting)
                up(carrying)
            }
            mainClock.advanceTimeBy(SAVE_MS)
            val saved = agent.layout().withoutIds()
            assertEquals(listOf(Clock1, neighbor) to emptyList(), saved.row to saved.detail)
        }
    }

    @Test
    fun aBackDuringACarryToTheOtherGridReturnsTheTile() {
        val back = TestBack()
        carriedToTheOtherGrid(back = back) {
            back.back()
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { up() }
        }
    }

    @Test
    fun aLiftRightAfterCrossingIntoTheOtherGridLeavesNoSwapPreviewBehind() = (0..2).forEach(::liftsAfterCrossing)

    private fun liftsAfterCrossing(frames: Int) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val neighbor = Clock1.at(col = 1, row = 0, cols = 1, rows = 1)
        runBlocking { agent.updateLayout { WireLayout(row = listOf(Clock1, neighbor)) } }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val grids = grids()
            fun tiles() = onAllNodesWithTag(GRID_TILE_TAG).fetchSemanticsNodes().map { it.positionInRoot }
            val home = tiles().maxBy { it.x }
            onRoot().performTouchInput { down(grids.row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(LONG_PRESS_MS)
            onRoot().performTouchInput { moveTo(grids.row.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { moveTo(grids.detail.cellCenter(col = 2, row = 1, cols = 1, rows = 1)) }
            repeat(frames) { mainClock.advanceTimeByFrame() }
            onRoot().performTouchInput { up() }
            mainClock.advanceTimeBy(SAVE_MS)
            assertTrue(neighbor in agent.layout().withoutIds().row, "$frames frames: ${agent.layout().withoutIds()}")
            assertTrue(tiles().any { (it - home).getDistance() < 1f }, "$frames frames: the neighbor kept its swap preview: ${tiles()}")
        }
    }

    @Test
    fun aMoveInAGridThatTheSystemCancelsReturnsTheTile() = movedInsideTheGrid { cancelTouch(onRoot()) }

    @Test
    fun aMovedTileIsNotLeftAliveWhenTheWindowSwapsItsShell() {
        var layoutClass by mutableStateOf(LayoutClass.PHONE)
        val felt = FeltHaptics()
        movedInsideTheGrid(layoutClass = { layoutClass }, felt = felt) {
            fun outlines() = onAllNodesWithTag(DROP_OUTLINE_TAG).fetchSemanticsNodes().size
            assertEquals(1, outlines())
            layoutClass = LayoutClass.DESKTOP
            repeat(SETTLE_FRAMES) { frame ->
                mainClock.advanceTimeByFrame()
                assertEquals(0, outlines(), "the drop outline is drawn $frame frames after the swap")
            }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { up() }
            layoutClass = LayoutClass.PHONE
            mainClock.advanceTimeBy(HOVER_MS)
            assertFalse(Haptic.DROP_REFUSED in felt.played, "the swap refused a drop: ${felt.played}")
        }
    }

    @Test
    fun aBackDuringAMoveInAGridReturnsTheTileWithOneRefusal() {
        val back = TestBack()
        val felt = FeltHaptics()
        movedInsideTheGrid(back = back, felt = felt) {
            back.back()
            mainClock.advanceTimeBy(HOVER_MS)
            assertEquals(1, felt.played.count { it == Haptic.DROP_REFUSED }, "${felt.played}")
            onRoot().performTouchInput { up() }
        }
    }

    @Test
    fun aStretchThatTheSystemCancelsKeepsTheSize() = stretched { cancelTouch(onRoot()) }

    @Test
    fun aBackDuringAResizeReturnsTheSize() {
        val back = TestBack()
        stretched(back = back) {
            val further = Offset(grids().row.step, 0f)
            back.back()
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { moveBy(further) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { up() }
        }
    }

    @Test
    fun aStretchedTileIsNotLeftAliveWhenTheWindowSwapsItsShell() {
        var layoutClass by mutableStateOf(LayoutClass.PHONE)
        stretched(layoutClass = { layoutClass }) {
            layoutClass = LayoutClass.DESKTOP
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { up() }
            layoutClass = LayoutClass.PHONE
            mainClock.advanceTimeBy(HOVER_MS)
        }
    }

    @Test
    fun aSecondFingerDuringACarryDoesNotPressRemove() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val neighbor = Clock1.at(col = 2, row = 0, cols = 1, rows = 1)
        runBlocking { agent.updateLayout { WireLayout(row = listOf(Clock1, neighbor)) } }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val carrying = 0
            val other = 1
            onRoot().performTouchInput { click(grids().row.cellCenter(col = 2, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val grids = grids()
            onRoot().performTouchInput { down(carrying, grids.row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(LONG_PRESS_MS)
            onRoot().performTouchInput { moveTo(carrying, grids.row.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val remove = onNodeWithContentDescription("Remove").fetchSemanticsNode().boundsInRoot.center
            onRoot().performTouchInput {
                down(other, remove)
                up(other)
            }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { up(carrying) }
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(listOf(Clock1.at(col = 1, row = 0, cols = 1, rows = 1), neighbor), agent.layout().withoutIds().row)
        }
    }

    @Test
    fun aSecondFingerDoesNotTakeOverACarriedTile() = dropsWhenItsOwnFingerLifts(RestingFinger.LANDS_AFTER_THE_LIFT)

    @Test
    fun aFingerRestingBeforeTheCarryDoesNotTakeItOver() = dropsWhenItsOwnFingerLifts(RestingFinger.LANDS_FIRST)

    @Test
    fun aSecondFingerLandingBeforeTheLongPressDoesNotTakeOverATileOnTheCard() = dropsWhenItsOwnFingerLifts(RestingFinger.LANDS_DURING_THE_PRESS)

    @Test
    fun aSecondFingerLandingBeforeTheLongPressDoesNotTakeOverACarryFromTheCatalog() = runDesktopOnMainClock(SHEET_WINDOW_WIDTH, TALL_HEIGHT) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent)
        val thumb = dateThumbInTheGallery()
        val carrying = 0
        val resting = 1
        onRoot().performTouchInput { down(carrying, thumb) }
        mainClock.advanceTimeBy(DROP_FRAME_MS)
        onRoot().performTouchInput { down(resting, grids().row.cellCenter(col = 3, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        onRoot().performTouchInput { moveTo(carrying, grids().detail.cellCenter(col = 1, row = 1, cols = 2, rows = 1), delayMillis = DROP_FRAME_MS) }
        mainClock.advanceTimeBy(HOVER_MS)
        onRoot().performTouchInput { up(carrying) }
        mainClock.advanceTimeBy(SAVE_MS)
        assertEquals(listOf(1 to 1), agent.layout().detail.map { it.gridPlace.col to it.gridPlace.row })
        onRoot().performTouchInput { up(resting) }
    }

    @Test
    fun aRestartOfThePointerInputDuringACarryDoesNotCommitItWhileTheFingerIsDown() = carriedToTheOtherGrid(then = {}) { grids ->
        val scene = (this as SkikoComposeUiTest).scene
        scene.density = Density(scene.density.density, fontScale = RESTARTING_FONT_SCALE)
        mainClock.advanceTimeBy(HOVER_MS)
        onRoot().performTouchInput { moveTo(grids.detail.cellCenter(col = 2, row = 1, cols = 1, rows = 1) + Offset(CATALOG_MOVE_PX, 0f)) }
        mainClock.advanceTimeBy(SAVE_MS)
    }

    private enum class RestingFinger { LANDS_FIRST, LANDS_DURING_THE_PRESS, LANDS_AFTER_THE_LIFT }

    private fun carriedToTheOtherGrid(
        layoutClass: () -> LayoutClass = { LayoutClass.PHONE },
        back: TestBack? = null,
        then: ComposeUiTest.(SampleAgent) -> Unit = { assertTheNextCarryLands(it, GridKind.ROW) },
        end: ComposeUiTest.(Grids) -> Unit,
    ) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.updateLayout { WireLayout(row = listOf(Clock1)) } }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent, back = back, layoutClass = layoutClass)
            val grids = grids()
            onRoot().performTouchInput { down(grids.row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(LONG_PRESS_MS)
            onRoot().performTouchInput { moveTo(grids.detail.cellCenter(col = 2, row = 1, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            end(grids)
            mainClock.advanceTimeBy(SAVE_MS)
            val saved = agent.layout().withoutIds()
            assertEquals(listOf(Clock1) to emptyList(), saved.row to saved.detail)
            then(agent)
        }
    }

    private fun movedInsideTheGrid(
        layoutClass: () -> LayoutClass = { LayoutClass.PHONE },
        back: TestBack? = null,
        felt: FeltHaptics = FeltHaptics(),
        end: ComposeUiTest.() -> Unit,
    ) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.updateLayout { WireLayout(detail = listOf(Clock1)) } }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent, back = back, layoutClass = layoutClass, haptics = felt.haptics)
            val grids = grids()
            fun tile() = onNodeWithTag(GRID_TILE_TAG).fetchSemanticsNode().positionInRoot
            val home = tile()
            onRoot().performTouchInput { down(grids.detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(LONG_PRESS_MS)
            onRoot().performTouchInput { moveTo(grids.detail.cellCenter(col = 2, row = 1, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            assertTrue((tile() - home).getDistance() > grids.detail.cell, "the drag did not move the tile from $home: ${tile()}")
            end()
            mainClock.advanceTimeBy(SAVE_MS)
            val saved = agent.layout().withoutIds()
            assertEquals(emptyList<WireWidget>() to listOf(Clock1), saved.row to saved.detail)
            assertTheNextCarryLands(agent, GridKind.DETAIL)
        }
    }

    private fun stretched(layoutClass: () -> LayoutClass = { LayoutClass.PHONE }, back: TestBack? = null, end: ComposeUiTest.() -> Unit) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.updateLayout { WireLayout(row = listOf(Clock1)) } }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent, back = back, layoutClass = layoutClass)
            val grids = grids()
            val grid = grids.row
            val center = grid.cellCenter(col = 0, row = 0, cols = 1, rows = 1)
            onRoot().performTouchInput { click(center) }
            mainClock.advanceTimeBy(HOVER_MS)
            fun width() = onNodeWithTag(GRID_TILE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.width
            val rest = width()
            val handle = Offset(grid.topLeft.x + grid.cell, center.y)
            onRoot().performTouchInput { down(handle) }
            repeat(STRETCH_MOVES) { move ->
                onRoot().performTouchInput { moveTo(handle + Offset(grid.step * STRETCH_MOVE_SHARE * (move + 1), 0f)) }
                mainClock.advanceTimeBy(DROP_FRAME_MS)
            }
            assertTrue(width() - rest > grid.step / 2, "the handle did not stretch the tile from $rest: ${width()}")
            end()
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(rest, width(), 1f, "the tile kept the stretched size")
            val saved = agent.layout().withoutIds()
            assertEquals(listOf(Clock1) to emptyList(), saved.row to saved.detail)
            assertTheNextCarryLands(agent, GridKind.ROW)
        }
    }

    private fun ComposeUiTest.dateThumbInTheGallery(): Offset {
        onRoot().performTouchInput { click(grids().row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        mainClock.autoAdvance = true
        onNodeWithText("Date").performScrollTo()
        mainClock.autoAdvance = false
        mainClock.advanceTimeBy(DROP_FRAME_MS)
        val offer = onNodeWithText("Date").fetchSemanticsNode().boundsInRoot
        return Offset(offer.center.x, offer.top + offer.height * CATALOG_THUMB_SHARE)
    }

    private fun dropsWhenItsOwnFingerLifts(second: RestingFinger) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.updateLayout { WireLayout(row = listOf(Clock1)) } }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val grids = grids()
            val carrying = 0
            val resting = 1
            val restAt = grids.row.cellCenter(col = 3, row = 0, cols = 1, rows = 1)
            onRoot().performTouchInput {
                if (second == RestingFinger.LANDS_FIRST) down(resting, restAt)
                down(carrying, grids.row.cellCenter(col = 0, row = 0, cols = 1, rows = 1))
            }
            mainClock.advanceTimeBy(DROP_FRAME_MS)
            if (second == RestingFinger.LANDS_DURING_THE_PRESS) onRoot().performTouchInput { down(resting, restAt) }
            mainClock.advanceTimeBy(LONG_PRESS_MS)
            onRoot().performTouchInput { moveTo(carrying, grids.detail.cellCenter(col = 2, row = 1, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput {
                if (second == RestingFinger.LANDS_AFTER_THE_LIFT) down(resting, restAt)
                up(carrying)
            }
            mainClock.advanceTimeBy(SAVE_MS)
            val saved = agent.layout().withoutIds()
            assertEquals(emptyList<WireWidget>() to listOf(Clock1.at(col = 2, row = 1, cols = 1, rows = 1)), saved.row to saved.detail)
            onRoot().performTouchInput { up(resting) }
        }
    }

    private fun carry(
        layout: WireLayout,
        from: GridKind,
        dropAt: (Grids) -> Offset,
        afterDrop: ComposeUiTest.(SampleAgent) -> Unit = { mainClock.advanceTimeBy(SAVE_MS) },
        check: (WireLayout) -> Unit,
    ) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.updateLayout { layout } }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { down(grids().of(from).cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(LONG_PRESS_MS)
            onRoot().performTouchInput { moveTo(dropAt(grids())) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { up() }
            afterDrop(agent)
            check(agent.layout().withoutIds())
        }
    }
}
