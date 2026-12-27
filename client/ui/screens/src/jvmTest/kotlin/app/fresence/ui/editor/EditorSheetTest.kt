package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToKey
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.WidgetKind
import app.fresence.card.tile.gridPlace
import app.fresence.card.tile.tile
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.room.composedFrames
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.captureToImage
import fresence.content.v1.ElementRef
import fresence.content.v1.Form
import fresence.content.v1.MeasureTile
import fresence.local.v1.Command
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val SWAP_FRAMES = 40
private const val SWAP_CHANGE_FRAMES = 3
private const val NO_COMPOSABLE = 0
private const val FLING_MOVES = 4
private const val FLING_STEP_PX = 24f
private const val FRAME_MS = 16L
private const val PHONE_WINDOW_WIDTH = 400
private const val PHONE_WINDOW_HEIGHT = 860

private const val BELOW_HANDLE = 60f
private const val PANEL_SWIPE = 80f

@OptIn(ExperimentalTestApi::class)
class EditorSheetTest : MainClockTest() {
    @Test
    fun pulledSheetKeepsTheBottomWidgetInSight() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 3, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 3, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
            onRoot().performTouchInput { swipe(handle, Offset(handle.x, 0f), durationMillis = 500) }
            mainClock.advanceTimeBy(HOVER_MS)
            val sheetTop = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            val remove = onNodeWithContentDescription("Remove").fetchSemanticsNode().boundsInRoot
            assertTrue(remove.bottom < sheetTop, "widget at ${remove.bottom} hides under the sheet at $sheetTop")
            assertTrue(remove.top > with(density) { 48.dp.toPx() }, "widget at ${remove.top} went under the top bar")
        }
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun pulledSheetHoldsItsHeightAcrossWidgetsUntilClosed() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking {
            agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0, cols = 1, rows = 1), Clock2.at(col = 1, row = 1, cols = 1, rows = 1)))
        }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val first = grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)
            val second = grids().detail.cellCenter(col = 1, row = 1, cols = 1, rows = 1)
            fun sheetTop() = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            onRoot().performTouchInput { click(first) }
            mainClock.advanceTimeBy(HOVER_MS)
            val underTile = sheetTop()
            val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
            onRoot().performTouchInput { swipe(handle, Offset(handle.x, height.toFloat()), durationMillis = 500) }
            mainClock.advanceTimeBy(HOVER_MS)
            val pulled = sheetTop()
            assertTrue(pulled > underTile, "sheet stayed at $underTile after a pull down, now $pulled")
            onRoot().performTouchInput { click(second) }
            mainClock.advanceTimeBy(HOVER_MS)
            assertEquals(pulled, sheetTop(), absoluteTolerance = 1f)
            onRoot().performTouchInput { click(second) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { click(first) }
            mainClock.advanceTimeBy(HOVER_MS)
            assertEquals(underTile, sheetTop(), absoluteTolerance = 1f)
        }
    }

    @Test
    fun pulledSheetHoldsItsHeightThroughTheGallery() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val tile = grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)
            fun sheetTop() = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            onRoot().performTouchInput { click(tile) }
            mainClock.advanceTimeBy(HOVER_MS)
            val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
            onRoot().performTouchInput { swipe(handle, Offset(handle.x, height.toFloat()), durationMillis = 500) }
            mainClock.advanceTimeBy(HOVER_MS)
            val pulled = sheetTop()
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { click(tile) }
            mainClock.advanceTimeBy(HOVER_MS)
            assertEquals(pulled, sheetTop(), absoluteTolerance = 1f)
        }
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun gridsHoldStillWhenAnotherVisibleWidgetIsPicked() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking {
            agent.setLayout(
                row = listOf(Clock1),
                detail = listOf(Clock1.at(col = 0, row = 3, cols = 1, rows = 1), Clock1.at(col = 1, row = 2, cols = 1, rows = 1)),
            )
        }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val (row, detail) = grids().let { it.row to it.detail }
            fun remove() = onNodeWithContentDescription("Remove").fetchSemanticsNode().boundsInRoot.topLeft
            onRoot().performTouchInput { click(row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val removeFromCenter = remove() - row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)
            onRoot().performTouchInput { click(Offset(20f, height / 3f)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { click(detail.cellCenter(col = 0, row = 3, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
            onRoot().performTouchInput { swipe(Offset(handle.x, 100f), Offset(handle.x, 160f), durationMillis = 300) }
            mainClock.advanceTimeBy(HOVER_MS)
            val first = remove()
            val second = first + Offset(detail.step, -detail.step)
            onRoot().performTouchInput { click(second - removeFromCenter) }
            mainClock.advanceTimeBy(HOVER_MS)
            val picked = remove()
            assertTrue((picked - second).getDistance() < 1f, "picked widget moved from $second to $picked")
        }
    }

    @Test
    fun theHandleAccessibilityClickCollapsesTheSheetKeepingTheWidgetNameAsItsPaneTitle() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0).copy(label = "Tokyo"))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            fun sheetTop() = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val open = sheetTop()
            onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Tokyo")).assertExists()
            onNode(hasClickAction() and hasAnyDescendant(hasTestTag(SHEET_HANDLE_TAG)), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
            mainClock.advanceTimeBy(HOVER_MS)
            val bottom = onRoot().fetchSemanticsNode().boundsInRoot.bottom
            assertTrue(sheetTop() >= bottom - with(density) { 48.dp.toPx() } - 1, "sheet at ${sheetTop()} did not collapse to $bottom")
            onNode(SemanticsMatcher.expectValue(SemanticsProperties.PaneTitle, "Tokyo")).assertExists()
            onNode(hasClickAction() and hasAnyDescendant(hasTestTag(SHEET_HANDLE_TAG)), useUnmergedTree = true).performSemanticsAction(SemanticsActions.OnClick)
            mainClock.advanceTimeBy(HOVER_MS)
            assertEquals(open, sheetTop(), absoluteTolerance = 1f)
        }
    }

    @Test
    fun wideWindowOpensThePaneBesideTheGrid() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0).copy(label = "Tokyo"))) }
        runDesktopOnMainClock(WIDE_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val detail = grids(wide = true).detail
            showSection(GallerySection.OWN)
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithTag("$OFFER_TILE_TAG:Date", useUnmergedTree = true).assertExists()
            onRoot().performTouchInput { click(detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).assertDoesNotExist()
            val title = onNodeWithText("Tokyo", useUnmergedTree = true).fetchSemanticsNode().boundsInRoot
            val gridEnd = detail.topLeft.x + detail.step * 3 + detail.cell
            assertTrue(title.left > gridEnd, "pane title starting at ${title.left} overlaps the grid ending at $gridEnd")
            onNodeWithTag("$OFFER_TILE_TAG:Date", useUnmergedTree = true).assertDoesNotExist()
            onNodeWithContentDescription("Close").performClick()
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText("Tokyo", useUnmergedTree = true).assertDoesNotExist()

            onNodeWithTag("$OFFER_TILE_TAG:Date", useUnmergedTree = true).assertExists("the gallery lost its place")
            showSection(GallerySection.TIME)
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithTag("$OFFER_TILE_TAG:Clock", useUnmergedTree = true).performClick()
            mainClock.advanceTimeBy(EDITOR_SAVE_DELAY_MS + HOVER_MS)
            onNodeWithTag("$OFFER_TILE_TAG:Clock", useUnmergedTree = true).assertExists("adding a tile closed the gallery")
            assertEquals(2, agent.layout().let { it.row.size + it.detail.size }, "the clicked tile is not on the card")
        }
    }

    @Test
    fun tappingTheMarginLeftOfThePaneClosesIt() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0).copy(label = "Tokyo"))) }
        runDesktopOnMainClock(WIDE_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { click(grids(wide = true).detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText("Tokyo", useUnmergedTree = true).assertExists()
            onRoot().performTouchInput { click(Offset(4f, height / 2f)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText("Tokyo", useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test
    fun tappingEmptySpaceBelowTheGridsDeselectsTheTile() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = listOf(Clock1.at(col = 0, row = 0).copy(label = "Tokyo"))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val row = grids().row
            onRoot().performTouchInput { click(row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText("When there is no data").assertExists()
            onRoot().performTouchInput { click(Offset(width / 2f, row.topLeft.y + row.step)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText("When there is no data").assertDoesNotExist()
        }
    }

    @Test
    fun draggingAnUnselectedTileMovesItWithoutOpeningThePanel() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = listOf(Clock1.at(col = 0, row = 0).copy(label = "Tokyo"))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val row = grids().row
            drag(row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) { it.row.cellCenter(col = 2, row = 0, cols = 1, rows = 1) }
            mainClock.advanceTimeBy(HOVER_MS)
            assertEquals(2, agent.layout().row.single().gridPlace.col, "the tile did not land two cells over")
            onNodeWithText("When there is no data").assertDoesNotExist()
        }
    }

    @Test
    fun swipingTheCollapsedSheetDownClosesIt() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true)
            fun swipeDown() {
                val at = handle.fetchSemanticsNode().boundsInRoot.center
                onRoot().performTouchInput {
                    down(at)
                    repeat(6) { moveBy(Offset(0f, (height - at.y) / 6), delayMillis = 8) }
                    up()
                }
                mainClock.advanceTimeBy(HOVER_MS)
            }
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            swipeDown()
            handle.assertExists()
            swipeDown()
            handle.assertDoesNotExist()
        }
    }

    @Test
    fun aTapOnTheHandleLowersTheSheetAndTheNextOneClosesIt() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true)
            fun tapHandle() {
                val at = handle.fetchSemanticsNode().boundsInRoot.center
                onRoot().performTouchInput { click(at) }
                mainClock.advanceTimeBy(HOVER_MS)
            }
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val open = sheetTop()
            tapHandle()
            assertTrue(sheetTop() > open, "the first tap did not lower the sheet from $open")
            tapHandle()
            handle.assertDoesNotExist()
        }
    }

    @Test
    fun aSwipeDownOnThePanelUnderAWholeCardClosesIt() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, TALL_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val from = Offset(SHEET_WINDOW_WIDTH / 2f, sheetTop() + BELOW_HANDLE)
            onRoot().performTouchInput { swipe(from, from + Offset(0f, PANEL_SWIPE), durationMillis = 150) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test
    fun tappingBesideTheEditorClosesTheSheet() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).assertExists()
            onRoot().performTouchInput { click(Offset(20f, height / 3f)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).assertDoesNotExist()
        }
    }

    @Test
    fun gridsScrollWhileTheSheetIsOpen() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 3, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 3, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val before = onNodeWithContentDescription("Remove").fetchSemanticsNode().boundsInRoot.top
            val start = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
            onRoot().performTouchInput { swipe(Offset(start.x, 100f), Offset(start.x, 300f), durationMillis = 300) }
            mainClock.advanceTimeBy(HOVER_MS)
            val after = onNodeWithContentDescription("Remove").fetchSemanticsNode().boundsInRoot.top
            assertTrue(after > before, "grids stayed at $before after a drag down, now $after")
        }
    }

    @Test
    fun removingATileAfterScrollingTheGridsUnderTheSheetMovesThemOnlyTowardTheirRest() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = listOf(Clock1), detail = listOf(Clock1.at(col = 0, row = 3, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 3, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val start = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
            onRoot().performTouchInput { swipe(Offset(start.x, 100f), Offset(start.x, 200f), durationMillis = 300) }
            mainClock.advanceTimeBy(HOVER_MS)
            fun rowTile() = onAllNodes(hasTestTag(GRID_TILE_TAG)).fetchSemanticsNodes().first().positionInRoot.y
            val tops = mutableListOf(rowTile())
            onNodeWithContentDescription("Remove").performClick()
            repeat(SWAP_FRAMES) {
                mainClock.advanceTimeBy(FRAME_MS)
                tops += rowTile()
            }
            mainClock.advanceTimeBy(HOVER_MS)
            val rest = rowTile()
            tops.zipWithNext().forEachIndexed { frame, (from, to) ->
                assertTrue(abs(to - rest) <= abs(from - rest) + 1f, "frame $frame moved the grids away from $rest: $from -> $to in $tops")
            }
        }
    }

    @Test
    fun sheetLowersToShowTheWholeCardWhileAFieldIsFocused() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val mood = WireWidget(measure = MeasureTile(ref = ElementRef(element = "cmd_mood"))).at(col = 0, row = 0)
        runBlocking {
            agent.setCommands(listOf(Command(id = "mood", command = "echo ok", interval_s = 60)))
            agent.setLayout(detail = listOf(mood))
        }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onAllNodes(hasSetTextAction())[0].performClick()
            mainClock.advanceTimeBy(HOVER_MS)
            assertCardRevealedByLoweredSheet()
        }
    }

    @Test
    fun anExtraLookInThePhoneGalleryIsNotLeftWithoutACaption() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { click(grids().row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onNode(hasScrollToKeyAction()).performScrollToKey(GalleryGroup.TIME.name)
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText("Hands").assertExists()
        }
    }

    @Test
    fun galleryLowersToShowTheWholeCard() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 3, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            assertCardRevealedByLoweredSheet()
        }
    }

    @Test
    @Suppress("ktlint:standard:max-line-length")
    fun sheetMovesToAnotherWidgetWithoutComposingTheEditor() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking {
            agent.setLayout(row = listOf(Clock1), detail = listOf(Clock2.at(col = 0, row = 0, cols = 1, rows = 1)))
        }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            fun sheetTop() = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val before = sheetTop()
            val second = grids().row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)
            val tops = mutableListOf<Float>()
            composedFrames(SWAP_FRAMES) { frame ->
                if (frame == 0) onRoot().performTouchInput { click(second) } else tops += sheetTop()
            }.assertCalm(setOf("Editor", "EditorSheet", "GridEditor"), NO_COMPOSABLE, afterFrame = SWAP_CHANGE_FRAMES)
            val after = sheetTop()
            assertTrue(abs(after - before) < 1f, "the sheet moved from $before to $after for a widget on another row: $tops")
            assertTrue(tops.all { abs(it - before) < 1f }, "the sheet left $before while another widget was selected: $tops")
        }
    }

    @Test
    fun flungSheetKeepsMovingAfterTheFingerLifts() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            fun sheetTop() = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
            onRoot().performTouchInput {
                down(handle)
                repeat(FLING_MOVES) { moveBy(Offset(0f, FLING_STEP_PX)) }
            }
            mainClock.advanceTimeBy(FRAME_MS)
            val released = sheetTop()
            onRoot().performTouchInput { up() }
            mainClock.advanceTimeBy(FRAME_MS * 3)
            val moving = sheetTop()
            mainClock.advanceTimeBy(HOVER_MS)
            val rest = sheetTop()
            assertTrue(moving > released + 1f, "the sheet stopped at $released when the finger lifted, $moving after 3 frames")
            assertTrue(rest >= moving - 1f, "the sheet came back from $moving to $rest")
            assertTrue(rest > released + 1f, "the flung sheet rested at $rest, where the finger left it at $released")
        }
    }

    @Test
    fun anotherEmptyCellKeepsTheGallerySheetWhereItIs() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 3, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 1, row = 2, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val from = sheetTop()
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
            val tops = sheetTopsOver(SWAP_FRAMES)
            assertTrue(tops.all { abs(it - from) < 1f }, "the gallery sheet left $from for a cell two rows up: $tops")
        }
    }

    @Test
    fun aTileAddedFromAPulledGalleryKeepsTheSheetHeight() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(row = listOf(Clock1)) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent, platform = DesktopSourcesPlatform)
            onRoot().performTouchInput { click(grids().row.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
            onRoot().performTouchInput { swipe(handle, handle + Offset(0f, -80f), durationMillis = 500) }
            mainClock.advanceTimeBy(HOVER_MS)
            val pulled = sheetTop()
            onNodeWithText("Uptime").performClick()
            val tops = sheetTopsOver(SWAP_FRAMES)
            mainClock.advanceTimeBy(SAVE_MS)
            assertEquals(1, agent.rowNow().count { it.measure?.ref?.element == "uptime" })
            assertTrue(tops.all { abs(it - pulled) < 1f }, "the sheet left the pulled $pulled after the add: $tops")
        }
    }

    @Test
    fun theGalleryReplacingATilePanelDrawsInItsFirstFrameInsteadOfFadingFromAnEmptySheet() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent, platform = DesktopSourcesPlatform)
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(FRAME_MS * 2)
            val first = onNodeWithText("Uptime").captureToImage().toPixelMap()
            mainClock.advanceTimeBy(HOVER_MS)
            val rest = onNodeWithText("Uptime").captureToImage().toPixelMap()
            val alphaGap = (0 until minOf(first.width, rest.width)).maxOf { x ->
                (0 until minOf(first.height, rest.height)).maxOf { y -> abs(first[x, y].luminance() - rest[x, y].luminance()) }
            }
            assertTrue(alphaGap < 0.05f, "the gallery text drew $alphaGap apart from its rest look two frames after the swap")
        }
    }

    @Test
    fun anotherTilesPanelOpensWithoutThePreviousTilesStripInIt() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val steps = WireWidget(measure = MeasureTile(), forms = listOf(Form.FORM_TIMER)).at(col = 2, row = 0, cols = 2, rows = 1)
        runBlocking { agent.setLayout(detail = listOf(tile(WidgetKind.WEATHER).at(col = 0, row = 0, cols = 2, rows = 2), steps)) }
        runDesktopOnMainClock(PHONE_WINDOW_WIDTH, PHONE_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 2, rows = 2)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val stepsCell = grids().detail.cellCenter(col = 2, row = 0, cols = 2, rows = 1)
            fun moons() = onAllNodes(hasContentDescription("Moon"), useUnmergedTree = true).fetchSemanticsNodes().size
            fun pane() = onNode(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle)).fetchSemanticsNode().config[SemanticsProperties.PaneTitle]
            assertTrue(moons() > 0, "the weather strip shows no moon, the case is not exercised")
            val weather = pane()
            onAllNodes(isRoot()).onFirst().performTouchInput { click(stepsCell) }
            val shown = List(SWAP_FRAMES) {
                mainClock.advanceTimeBy(FRAME_MS)
                moons()
            }
            assertTrue(pane() != weather, "the steps tile was not selected, the case is not exercised")
            val leaked = shown.withIndex().filter { it.value > 0 }.map { it.index }
            assertTrue(leaked.isEmpty(), "the steps panel showed the weather strip on frames $leaked")
        }
    }

    @Test
    fun aRemovedTileCarriesItsPanelOffInsteadOfAnEmptySheet() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val inSheet = hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle))
            fun panelNodes() = onAllNodes(inSheet, useUnmergedTree = true).fetchSemanticsNodes().size
            val fields = panelNodes()
            assertTrue(fields > 5, "the clock panel shows $fields nodes, the case is not exercised")
            onNodeWithContentDescription("Remove").performClick()
            mainClock.advanceTimeBy(FRAME_MS * 2)
            onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).assertExists()
            val leaving = panelNodes()
            assertTrue(leaving >= fields, "the leaving sheet shows $leaving of the panel's $fields nodes")
        }
    }

    private fun ComposeUiTest.sheetTop(): Float = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top

    private fun ComposeUiTest.sheetTopsOver(frames: Int): List<Float> = List(frames) {
        mainClock.advanceTimeBy(FRAME_MS)
        sheetTop()
    }

    private fun ComposeUiTest.assertCardRevealedByLoweredSheet() {
        val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        val bottom = onRoot().fetchSemanticsNode().boundsInRoot.bottom
        onRoot().performTouchInput { swipe(handle, Offset(handle.x, bottom - 1), durationMillis = 500) }
        mainClock.advanceTimeBy(HOVER_MS)
        val detail = grids().detail
        val cardBottom = detail.cellCenter(col = 0, row = 3, cols = 1, rows = 1).y + detail.cell / 2
        val sheetTop = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
        assertTrue(cardBottom < sheetTop, "card bottom at $cardBottom hides under the sheet at $sheetTop")
    }
}
