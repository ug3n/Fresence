@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasRequestFocusAction
import androidx.compose.ui.test.hasScrollToKeyAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipe
import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.LayoutClass
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.cancelTouch
import app.fresence.uikit.captureToImage
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.retreatProblem
import kotlinx.coroutines.runBlocking
import kotlin.math.absoluteValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

private const val OFF_CELL_SHARE = 0.3f
private const val HELD_SLACK = 8f
private const val SPOT_HALF = 12
private const val SPOT_GRID = 4
private const val GRAB_SHARE = 0.2f
private const val GRAB_TOLERANCE = 0.05f
private const val SMALL_STEPS = 10
private const val SMALL_STEP = 3f
private const val SHEET_SINK_MIN = 100f
private const val CARRY_FRAMES = 4
private const val REORDER_SHEET_SHARE = 0.45f
private const val CUT_WIDTH = 412
private const val CUT_HEIGHT = 850
private const val CUT_WIDE_HEIGHT = 320
private const val CUT_SEEN_MIN = 30f
private const val PRESS_FRAMES = 50
private const val FLICK = 60f
private const val FLICK_MS = 50L
private const val LIST_DEPTH = 120f
private const val FINGER_STEP = 20f
private const val FINGER_UP_STEPS = 30
private const val FINGER_DOWN_STEPS = 50

@OptIn(ExperimentalTestApi::class)
class EditorCatalogDragTest : EditorCatalogScenes() {
    private fun runBare(height: Int = PHONE_TALL_HEIGHT, block: ComposeUiTest.() -> Unit) = runDesktopOnMainClock(PHONE_WIDTH, height) {
        block()
    }

    @Test
    fun oneFingerUpThenDownOverTheGalleryScrollsTheListBackBeforeTheSheetLowers() = runBare {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent)
        onRoot().performTouchInput { click(grids().row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        fun listScroll() = onNode(hasScrollToKeyAction()).fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
        val offers = SemanticsMatcher("a gallery offer") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(OFFER_TILE_TAG) == true }
        val root = onRoot().fetchSemanticsNode().boundsInRoot
        val tiles = onAllNodes(offers, useUnmergedTree = true).fetchSemanticsNodes().map { it.boundsInRoot }
        val finger = tiles.filter { it.height > 0f && it.center.y < root.bottom }.maxBy { it.center.y }.center
        val rest = sheetTop()
        assertEquals(0f, listScroll())
        onRoot().performTouchInput { down(finger) }
        repeat(FINGER_UP_STEPS) {
            onRoot().performTouchInput { moveBy(Offset(0f, -FINGER_STEP)) }
            mainClock.advanceTimeByFrame()
        }
        val raised = sheetTop()
        val scrolled = listScroll()
        assertTrue(raised < rest && scrolled > 0f, "the finger did not raise the sheet and scroll the list: sheet $rest to $raised, list at $scrolled")
        val steps = List(FINGER_DOWN_STEPS) {
            onRoot().performTouchInput { moveBy(Offset(0f, FINGER_STEP)) }
            mainClock.advanceTimeByFrame()
            sheetTop() to listScroll()
        }
        onRoot().performTouchInput { up() }
        val early = steps.indexOfFirst { (top, scroll) -> top > raised + 1f && scroll > 0f }
        assertTrue(early < 0, "the sheet lowered over a scrolled list at step $early: ${steps.getOrNull(early)}, sheet was at $raised, list at $scrolled")
        assertTrue(steps.last().first > raised + 1f, "the finger never reached the sheet on the way down: ${steps.last()}")
    }

    @Test
    fun aSystemCancelWithACatalogTileOverTheCardAddsNoTileAndReturnsTheTile() = runBare {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        openGallery(agent)
        dragDate(to = grids().detail.cellCenter(col = 1, row = 2, cols = 2, rows = 1), release = false)
        settle()
        assertTrue(bounds(LIFTED_TILE_TAG) != null, "no tile is lifted before the cancel")
        cancelTouch(onRoot())
        settle()
        mainClock.advanceTimeBy(SAVE_MS)
        assertTrue(onAllNodes(hasTestTag(LIFTED_TILE_TAG)).fetchSemanticsNodes().isEmpty(), "the lifted tile stays drawn after the cancel")
        assertEquals(emptyList(), agent.layout().detail.map { it.gridPlace }, "a cancelled drag drops the tile on the card")
    }

    @Test
    fun aCatalogLiftIsNotLeftAliveWhenTheWindowSwapsItsShell() {
        var layoutClass by mutableStateOf(LayoutClass.PHONE)
        liftedOverTheCard(width = SHEET_WINDOW_WIDTH, layoutClass = { layoutClass }) { agent ->
            layoutClass = LayoutClass.DESKTOP
            mainClock.advanceTimeBy(HOVER_MS)
            onRoot().performTouchInput { up() }
            mainClock.advanceTimeBy(SAVE_MS)
            assertTrue(onAllNodes(hasTestTag(LIFTED_TILE_TAG)).fetchSemanticsNodes().isEmpty(), "the lifted tile stays drawn after the swap")
            assertEquals(emptyList(), agent.layout().detail.map { it.gridPlace }, "a drag cut by the swap drops the tile on the card")
            layoutClass = LayoutClass.PHONE
            mainClock.advanceTimeBy(HOVER_MS)
            assertTheNextCarryLands(agent, GridKind.ROW)
        }
    }

    private fun liftedOverTheCard(
        width: Int = PHONE_WIDTH,
        layoutClass: () -> LayoutClass = { LayoutClass.PHONE },
        block: ComposeUiTest.(SampleAgent) -> Unit,
    ) = runDesktopOnMainClock(width, PHONE_TALL_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = listOf(Clock1), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent, layoutClass = layoutClass)
        onRoot().performTouchInput { click(grids().row.cellCenter(col = 3, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        assertTrue(galleryShown(), "the gallery did not open")
        dragDate(to = grids().detail.cellCenter(col = 1, row = 2, cols = 2, rows = 1), release = false)
        settle()
        assertTrue(bounds(LIFTED_TILE_TAG) != null, "no tile is lifted before the drag ends")
        block(agent)
    }

    @Test
    fun aLiftedGalleryTileIsDrawnUnderTheFingerInTheNarrowSheet() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_TALL_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        openGallery(agent)
        val target = grids().detail.cellCenter(col = 1, row = 1, cols = 2, rows = 1)
        val before = onRoot().captureToImage().toPixelMap()
        dragDate(to = target, release = false)
        settle()
        val lifted = bounds(LIFTED_TILE_TAG)
        assertTrue(lifted != null && target in lifted, "no lifted tile under the finger at $target: $lifted")
        val shot = onRoot().captureToImage().toPixelMap()
        val inner = lifted.deflate(EDGE_INSET * 2)
        val spots = (0 until SPOT_GRID).flatMap { i ->
            (0 until SPOT_GRID).map { j ->
                Offset(
                    inner.left + inner.width * (i + 0.5f) / SPOT_GRID,
                    inner.top + inner.height * (j + 0.5f) / SPOT_GRID,
                )
            }
        }
        val changed = spots.count { p -> shot[p.x.toInt(), p.y.toInt()] != before[p.x.toInt(), p.y.toInt()] }
        assertTrue(changed * 2 > spots.size, "the lifted tile at $lifted is not drawn: $changed of ${spots.size} spots differ from the card under it")
        onRoot().performTouchInput { up() }
        settle()
    }

    @Test
    fun aCatalogTileDroppedAfterTheSheetWasPulledUpStaysAboveTheSheet() = runBare {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = listOf(Clock1.at(col = 0, row = 0), Clock1.at(col = 3, row = 2)), commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent)
        val start = gridTop()
        onRoot().performTouchInput { click(grids().detail.cellCenter(col = 0, row = 2, cols = 1, rows = 1)) }
        settle()
        assertTrue(galleryShown(), "the gallery did not open")
        throwSheetTo(0f)
        assertTrue(gridTop() < start - 1f, "the pull did not pan the card: grid top ${gridTop()}, it was $start")
        val from = dateThumb()
        onRoot().performTouchInput { down(from) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        val lifted = gridTop()
        val liftedSheet = sheetTop()
        val above = Offset(from.x, sheetTop() - SHEET_SINK_MIN)
        glide(from, above)
        settle()
        val crossed = gridTop() to sheetTop()
        val target = detailCell(col = 1, row = 2, cols = 2)
        glide(above, target)
        settle()
        val released = gridTop()
        val releasedSheet = sheetTop()
        onRoot().performTouchInput { up() }
        settleAndSave()
        assertTrue(
            (released - lifted).absoluteValue < 1f,
            "the grid top moved from $lifted at the lift to $released at the release; sheet top $liftedSheet at the lift, $releasedSheet at the release, grid and sheet top after the crossing $crossed",
        )
        assertEquals(3, agent.layout().detail.size, "the dropped tile did not land")
        val rest = checkNotNull(droppedDate()) { "the dropped tile is not drawn: ${tileBounds()} ${agent.layout().detail.map { it.gridPlace }}" }
        assertTrue(rest.bottom <= sheetTop() + 1f, "the dropped tile at $rest rests under the sheet top ${sheetTop()}")
        assertTrue(galleryShown(), "the catalog closed after the drop")
        throwSheetTo(0f)
        val pulled = checkNotNull(droppedDate())
        assertTrue(pulled.bottom <= sheetTop() + 1f, "a pull after the drop covers the dropped tile at $pulled with the sheet at ${sheetTop()}")
    }

    @Test
    fun aTwoByTwoAddedByTapStaysAboveTheSheetInOneSettle() = runBare {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = listOf(Clock1.at(col = 0, row = 0), Clock1.at(col = 3, row = 2)), commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent)
        onRoot().performTouchInput { click(grids().detail.cellCenter(col = 1, row = 2, cols = 1, rows = 1)) }
        settle()
        assertTrue(galleryShown(), "the gallery did not open")
        throwSheetTo(0f)
        val thumb = dateThumb()
        onRoot().performTouchInput { click(thumb) }
        val grid = mutableListOf<Float>()
        val sheet = mutableListOf<Float>()
        repeat((SETTLE_MS / FRAME_MS).toInt()) {
            mainClock.advanceTimeBy(FRAME_MS)
            grid += gridTop()
            sheet += sheetTop()
        }
        mainClock.advanceTimeBy(SAVE_MS)
        assertEquals(3, agent.layout().detail.size, "the tapped tile did not land")
        val rest = checkNotNull(droppedDate()) { "the added tile is not drawn: ${tileBounds()}" }
        assertTrue(rest.bottom <= sheetTop() + 1f, "the added tile at $rest rests under the sheet top ${sheetTop()}")
        retreatProblem("grid top", grid)?.let { fail(it) }
        retreatProblem("sheet top", sheet)?.let { fail(it) }
        jumpProblem("grid top", grid.zipWithNext { a, b -> (b - a).absoluteValue })?.let { fail(it) }
        jumpProblem("sheet top", sheet.zipWithNext { a, b -> (b - a).absoluteValue })?.let { fail(it) }
    }

    @Test
    fun aCatalogTileDroppedOnACardPannedUnderTheTopBarFliesToItsCellAndNotBackToTheGallery() = aDateDroppedOnAPannedCardFliesToItsCell(freeRow = 3)

    @Test
    fun aCatalogTileDroppedOnACardPartlyPannedUnderTheTopBarFliesToItsCell() = aDateDroppedOnAPannedCardFliesToItsCell(freeRow = 2)

    private fun aDateDroppedOnAPannedCardFliesToItsCell(freeRow: Int) = runBare(PHONE_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        val taken = (0 until 5).flatMap { r -> (0 until 4).map { c -> c to r } }.filter { (c, r) -> !(r >= freeRow && c in 1..3) }
        runBlocking { agent.setLayout(row = emptyList(), detail = taken.map { (c, r) -> Clock1.at(col = c, row = r) }, commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent)
        val start = gridTop()
        onRoot().performTouchInput { click(grids().detail.cellCenter(col = 3, row = freeRow, cols = 1, rows = 1)) }
        settle()
        assertTrue(galleryShown(), "the gallery did not open")
        throwSheetTo(PHONE_HEIGHT / 2f)
        val seen = onNodeWithTag("$GRID_TAG:${GridKind.DETAIL}").fetchSemanticsNode().run { boundsInRoot.height / size.height }
        assertTrue(seen < 1f, "the card is not panned under the top bar: grid top ${gridTop()}, it was $start")
        val from = dateThumb()
        val target = detailCell(col = 1, row = freeRow, cols = 2)
        onRoot().performTouchInput { down(from) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        glide(from, target)
        settle()
        onRoot().performTouchInput { up() }
        val flown = mutableListOf<Offset>()
        repeat((SETTLE_MS / FRAME_MS).toInt()) {
            mainClock.advanceTimeBy(FRAME_MS)
            onAllNodesWithTag(LIFTED_TILE_TAG).fetchSemanticsNodes().singleOrNull()?.let { flown += it.positionInRoot }
        }
        assertTrue(flown.size > 2, "the Date tile did not fly to its cell")
        val placed = checkNotNull(droppedDate()) { "the Date tile did not land: ${tileBounds()}" }.topLeft
        val off = (flown.last() - placed).getDistance()
        assertTrue(off < 2f, "the flight ended $off px from the placed tile at $placed, grid top ${gridTop()}: ${flown.map { it.y.toInt() }}")
    }

    @Test
    fun aCatalogTileDropKeepsTheCardWhereItIs() = runBare(PHONE_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        val taken = (0 until 5).flatMap { r -> (0 until 4).map { c -> c to r } }.filter { (c, r) -> !(r >= 3 && c in 1..3) }
        runBlocking { agent.setLayout(row = emptyList(), detail = taken.map { (c, r) -> Clock1.at(col = c, row = r) }, commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent)
        val start = gridTop()
        onRoot().performTouchInput { click(grids().detail.cellCenter(col = 3, row = 3, cols = 1, rows = 1)) }
        settle()
        assertTrue(
            galleryShown(),
            "the gallery did not open: tiles ${tileBounds()}, handle ${onAllNodesWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNodes().map {
                it.boundsInRoot
            }}, texts ${onAllNodes(hasScrollToKeyAction()).fetchSemanticsNodes().map { it.boundsInRoot }}",
        )
        throwSheetTo(PHONE_HEIGHT / 2f)
        assertTrue(gridTop() < start - 1f, "the card did not pan for the row 4 cell: grid top ${gridTop()}, it was $start")
        val from = dateThumb()
        val target = detailCell(col = 1, row = 3, cols = 2)
        onRoot().performTouchInput { down(from) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        glide(from, target)
        settle()
        val held = gridTop()
        onRoot().performTouchInput { up() }
        val grid = mutableListOf<Float>()
        val sheet = mutableListOf<Float>()
        val covered = mutableListOf<String>()
        repeat((SETTLE_MS / FRAME_MS).toInt()) { frame ->
            mainClock.advanceTimeBy(FRAME_MS)
            grid += gridTop()
            sheet += sheetTop()
            val dropped = droppedDate()
            if (dropped != null && bounds(LIFTED_TILE_TAG) == null &&
                dropped.bottom > sheet.last() + 1f
            ) {
                covered += "frame $frame: $dropped under ${sheet.last()}"
            }
        }
        mainClock.advanceTimeBy(SAVE_MS)
        assertEquals(
            1,
            agent.layout().detail.count {
                it.gridPlace.cols == 2
            },
            "the dropped tile did not land: held at $target, sheet ${sheet.first()}, tiles ${agent.layout().detail.map { it.gridPlace }}",
        )
        val moved = grid.maxOf { (it - held).absoluteValue }
        assertTrue(moved < 1f, "the card moved by $moved after the drop: grid top ${grid.map { "%.1f".format(it) }}, held at $held")
        retreatProblem("sheet top", sheet)?.let { fail(it) }
        jumpProblem("sheet top", sheet.zipWithNext { a, b -> (b - a).absoluteValue })?.let { fail(it) }
        assertTrue(sheet.last() >= sheet.first() - 1f, "the sheet rose from ${sheet.first()} to ${sheet.last()} after the drop")
        assertEquals(emptyList(), covered, "the sheet covers the dropped tile after it arrived")
    }

    @Test
    fun aTileCarriedOnTheCardLowersTheSheetOnceSoItsTargetCellStaysUncovered() = runBare {
        val agent = SampleAgent(DemoClock())
        runBlocking {
            agent.setLayout(
                row = listOf(Clock1.at(col = 3, row = 0)),
                detail = listOf(Clock1.at(col = 0, row = 0), Clock1.at(col = 3, row = 4)),
                commands = emptyList(),
            )
        }
        mainClock.autoAdvance = false
        showEditor(agent)
        onRoot().performTouchInput { click(firstClock().center) }
        settle()
        throwSheetTo(PHONE_TALL_HEIGHT * REORDER_SHEET_SHARE)
        val low = detailCell(col = 1, row = 2, cols = 1)
        val high = detailCell(col = 1, row = 1, cols = 1)
        val half = firstClock().height / 2
        val carried = firstClock().center
        val reference = { tileBounds().minOf { it.top } }
        val grid = mutableListOf<Float>()
        val sheet = mutableListOf<Float>()
        fun trace(from: Offset, to: Offset) {
            for (step in 1..MOVE_STEPS) {
                onRoot().performTouchInput { moveTo(from + (to - from) * (step / MOVE_STEPS.toFloat()), delayMillis = FRAME_MS) }
                repeat(CARRY_FRAMES) {
                    mainClock.advanceTimeBy(FRAME_MS)
                    grid += reference()
                    sheet += sheetTop()
                }
            }
        }
        onRoot().performTouchInput { down(carried) }
        mainClock.advanceTimeBy(FRAME_MS)
        grid += reference()
        sheet += sheetTop()
        trace(carried, low)
        trace(low, high)
        trace(high, low)
        val atRelease = sheetTop()
        assertTrue(low.y + half <= atRelease + 1f, "the target cell at $low reaches under the sheet top $atRelease")
        onRoot().performTouchInput { up() }
        settleAndSave()
        assertTrue(
            (1 to 2) in agent.layout().detail.map {
                it.gridPlace.col to it.gridPlace.row
            },
            "the carried tile did not land: ${agent.layout().detail.map { it.gridPlace }}",
        )
        val moved = grid.maxOf { (it - grid.first()).absoluteValue }
        assertTrue(moved < 1f, "the card moved by $moved during the carry: ${grid.map { "%.1f".format(it) }}")
        retreatProblem("sheet top", sheet)?.let { fail(it) }
        assertTrue(sheet.last() >= sheet.first() - 1f, "the sheet rose from ${sheet.first()} to ${sheet.last()} during the carry")
        val landed = tileBounds().minBy { (it.center - low).getDistance() }
        assertTrue(landed.bottom <= sheetTop() + 1f, "the moved tile at $landed rests under the sheet top ${sheetTop()}")
        assertTrue(sheetTop() >= atRelease - 1f, "the sheet rose from $atRelease to ${sheetTop()} after the drop")
    }

    @Test
    fun aSecondCatalogTileLiftedRightAfterADropLandsInsteadOfGrabbingTheCard() = runBare {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        openGallery(agent)
        assertTrue(galleryShown(), "the gallery did not open")
        dateThumb()
        settle()
        dragDate(to = grids().detail.cellCenter(col = 1, row = 0, cols = 2, rows = 1))
        settle()
        dragDate(to = grids().detail.cellCenter(col = 1, row = 2, cols = 2, rows = 1))
        settleAndSave()
        assertEquals(2, agent.layout().detail.size, "the second lift right after a drop did not add a tile")
    }

    @Test
    fun aDroppedCatalogTileGlidesFromWhereItWasHeldInsteadOfJumpingToItsCell() = runBare {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        openGallery(agent)
        val grid = grids().detail
        dragDate(to = grid.cellCenter(col = 1, row = 2, cols = 2, rows = 1) + Offset(grid.step * OFF_CELL_SHARE, grid.step * OFF_CELL_SHARE), release = false)
        val held = bounds(LIFTED_TILE_TAG)!!.topLeft
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(FRAME_MS)
        val first = bounds(LIFTED_TILE_TAG)?.topLeft
        assertTrue(first != null && (first - held).getDistance() < HELD_SLACK, "the frame after the drop the tile is at $first, it was held at $held")
        settle()
        val cell = grid.topLeft + Offset(grid.step * 1, grid.step * 2)
        val rest = bounds(GRID_TILE_TAG)!!.topLeft
        assertTrue((rest - cell).getDistance() < 1f, "the dropped tile rests at $rest, its cell is at $cell")
        assertTrue(onAllNodes(hasTestTag(LIFTED_TILE_TAG)).fetchSemanticsNodes().isEmpty(), "the lifted tile stays drawn after the drop")
    }

    @Test
    fun aDroppedCatalogTileFliesToItsCellNotBackToItsThumbnail() = runBare {
        val agent = SampleAgent(DemoClock())
        val taken = (0 until 2).flatMap { r -> (0 until 4).map { c -> c to r } }
        runBlocking { agent.setLayout(row = emptyList(), detail = taken.map { (c, r) -> Clock1.at(col = c, row = r) }, commands = emptyList()) }
        mainClock.autoAdvance = false
        openGallery(agent)
        throwSheetTo(PHONE_TALL_HEIGHT * REORDER_SHEET_SHARE)
        dragDate(detailCell(col = 0, row = 1, cols = 2), release = false)
        settle()
        val held = bounds(LIFTED_TILE_TAG)!!.topLeft
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(FRAME_MS)
        val cell = droppedDate()!!.topLeft
        val flight = mutableListOf(held)
        repeat((SETTLE_MS / FRAME_MS).toInt()) {
            mainClock.advanceTimeBy(FRAME_MS)
            bounds(LIFTED_TILE_TAG)?.let { flight += it.topLeft }
        }
        val farthest = flight.maxOf { (it - cell).getDistance() }
        assertTrue(
            farthest <= (held - cell).getDistance() + HELD_SLACK,
            "the tile flew ${farthest.toInt()} px from its cell at $cell, it was held ${(held - cell).getDistance().toInt()} px away at $held, positions ${flight.map {
                "${it.x.toInt()},${it.y.toInt()}"
            }}",
        )
        retreatProblem("distance to the cell", flight.map { (it - cell).getDistance() })?.let { fail(it) }
    }

    @Test
    fun theDropOutlineMarksTheRectTheCatalogTileLandsOn() = runBare {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        openGallery(agent)
        dragDate(to = grids().detail.cellCenter(col = 1, row = 2, cols = 2, rows = 1), release = false)
        val outline = bounds(DROP_OUTLINE_TAG)!!
        val lifted = bounds(LIFTED_TILE_TAG)!!
        onRoot().performTouchInput { up() }
        settle()
        val landed = bounds(GRID_TILE_TAG)!!
        assertTrue(
            (outline.topLeft - landed.topLeft).getDistance() < 1f && (outline.size.width - landed.size.width).absoluteValue < 1f &&
                (outline.size.height - landed.size.height).absoluteValue < 1f,
            "the outline was $outline, the tile landed on $landed (lifted $lifted)",
        )
    }

    @Test
    fun aLiftedCatalogTileLeavesItsThumbnailSlotEmptyWhileItIsAway() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_TALL_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        val home = run {
            openGallery(agent)
            dateThumb()
        }
        val offer = onNodeWithText("Date").fetchSemanticsNode().boundsInRoot
        val whole = onRoot().captureToImage().toPixelMap()[home.x.toInt(), home.y.toInt()]
        dragDate(to = Offset(home.x, home.y + offer.height * 1.5f), release = false)
        settle()
        val lifted = bounds(LIFTED_TILE_TAG)!!
        assertTrue(!lifted.inflate(SPOT_HALF.toFloat()).contains(home), "the lifted tile $lifted still covers its thumbnail at $home")
        val shot = onRoot().captureToImage().toPixelMap()
        val beside = shot[(offer.left - 2).toInt(), home.y.toInt()]
        val spot = shot[home.x.toInt(), home.y.toInt()]
        assertTrue(spot == beside, "the thumbnail slot of a lifted tile is drawn: $spot is not the gallery beside it $beside")
        assertTrue(spot != whole, "the thumbnail slot of a lifted tile still shows the full thumbnail: $spot")
        onRoot().performTouchInput { up() }
        settle()
    }

    @Test
    fun aCopyCarriedBackOverTheSidePanelLeavesItsPlaceEmpty() = runDesktopOnMainClock(WIDE_WIDTH, WIDE_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        showCardEditor(agent, layoutClass = LayoutClass.DESKTOP, startBrowsing = true)
        settle()
        showSection(GallerySection.OWN)
        val home = dateThumb()
        val offer = onNodeWithText("Date").fetchSemanticsNode().boundsInRoot
        val card = grids(wide = true).detail.cellCenter(col = 1, row = 1, cols = 2, rows = 1)
        dragDate(to = card, release = false)
        settle()
        fun spot() = onRoot().captureToImage().toPixelMap().let { it[home.x.toInt(), home.y.toInt()] to it[(offer.left - 2).toInt(), home.y.toInt()] }
        val (grown, panel) = spot()
        assertTrue(grown != panel, "no new tile grew in the place while its copy is over the card")
        glide(card, Offset(home.x, home.y + offer.height * 1.5f))
        settle()
        val lifted = bounds(LIFTED_TILE_TAG)!!
        assertTrue(!lifted.inflate(SPOT_HALF.toFloat()).contains(home), "the lifted tile $lifted covers its place at $home")
        val (back, beside) = spot()
        assertEquals(beside, back, "the new tile stays under a copy carried back over the panel")
        onRoot().performTouchInput { up() }
        settle()
    }

    @Test
    fun aHeldCatalogTileKeepsThePointWhereItWasGrabbedNotWhereTheDragSlopEnded() = runBare {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        openGallery(
            agent,
            object : BarePlatform() {
                override val hasHover = true
            },
        )
        val thumb = dateThumb()
        val offer = onNodeWithText("Date").fetchSemanticsNode().boundsInRoot
        val pressed = Offset(offer.left + offer.width * GRAB_SHARE, thumb.y)
        onRoot().performMouseInput {
            moveTo(pressed)
            press()
        }
        repeat(SMALL_STEPS) { step ->
            onRoot().performMouseInput { moveTo(pressed + Offset(SMALL_STEP * (step + 1), 0f)) }
            mainClock.advanceTimeBy(FRAME_MS)
        }
        settle()
        val pointer = pressed + Offset(SMALL_STEP * SMALL_STEPS, 0f)
        val lifted = bounds(LIFTED_TILE_TAG)
        assertTrue(lifted != null, "a mouse drag past the slop on a catalog tile lifted nothing")
        val grabbed = (pointer.x - lifted.left) / lifted.width
        assertTrue(
            (grabbed - GRAB_SHARE).absoluteValue < GRAB_TOLERANCE,
            "the tile was grabbed at $GRAB_SHARE of its width and is held at $grabbed of it under the pointer ($lifted)",
        )
        onRoot().performMouseInput { release() }
        settle()
    }

    @Test
    fun aBackDuringACatalogDragCancelsTheDragInsteadOfClosingTheGalleryOrTheEditor() = runBare {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        val back = TestBack()
        var pageBacks = 0
        showEditor(agent, back = back, onPageBack = { pageBacks++ })
        onRoot().performTouchInput { click(grids().row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        assertTrue(galleryShown(), "the gallery did not open")
        val target = grids().detail.cellCenter(col = 1, row = 2, cols = 2, rows = 1)
        dragDate(to = target, release = false)
        assertTrue(onAllNodes(hasTestTag(LIFTED_TILE_TAG)).fetchSemanticsNodes().isNotEmpty(), "a long press and drag on a catalog tile lifted nothing")
        back.back()
        settle()
        assertTrue(onAllNodes(hasTestTag(LIFTED_TILE_TAG)).fetchSemanticsNodes().isEmpty(), "back during the drag left the tile lifted")
        assertTrue(galleryShown(), "back during the drag closed the gallery")
        assertEquals(0, pageBacks, "back during the drag left the editor")
        onRoot().performTouchInput { up() }
        settleAndSave()
        assertEquals(emptyList(), agent.layout().row + agent.layout().detail, "the cancelled drag still added a tile on release")
    }

    private fun runAfterARoomTabSwitch(layoutClass: LayoutClass, detail: List<WireWidget>, block: ComposeUiTest.(EditorState) -> Unit) {
        val phone = layoutClass == LayoutClass.PHONE
        runDesktopOnMainClock(if (phone) PHONE_WIDTH else WIDE_WIDTH, if (phone) PHONE_TALL_HEIGHT else WIDE_HEIGHT) {
            val agent = SampleAgent(DemoClock())
            runBlocking { agent.setLayout(row = emptyList(), detail = detail, commands = emptyList()) }
            mainClock.autoAdvance = false
            lateinit var editor: EditorState
            showCardEditor(agent, layoutClass = layoutClass, start = Sample.friends, onState = { editor = it })
            settle()
            onNodeWithText("All rooms").performClick()
            settle()
            assertEquals(EditorScope.Main, editor.ui.scope, "the All rooms tab did not switch the editor")
            block(editor)
        }
    }

    @Test
    fun aCatalogTileDroppedAfterSwitchingTheRoomTabLandsOnTheCard() = runAfterARoomTabSwitch(LayoutClass.PHONE, detail = emptyList()) { editor ->
        onRoot().performTouchInput { click(grids(wide = true).row.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
        mainClock.advanceTimeBy(HOVER_MS)
        assertTrue(galleryShown(), "the gallery did not open")
        dragDate(to = grids(wide = true).detail.cellCenter(col = 1, row = 1, cols = 2, rows = 1))
        settle()
        assertEquals(1, editor.ui.layout.detail.size, "the catalog tile dropped after the room switch is not on the card")
    }

    @Test
    fun aCardTileCrossesGridsAndDeselectsAfterSwitchingTheRoomTab() = runAfterARoomTabSwitch(
        LayoutClass.DESKTOP,
        detail = listOf(Clock1.at(col = 0, row = 0)),
    ) { editor ->
        val cells = grids(wide = true)
        drag(cells.detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) { cells.row.cellCenter(col = 2, row = 0, cols = 1, rows = 1) }
        settle()
        assertEquals(1, editor.ui.layout.row.size, "the tile carried after the room switch did not cross to the other grid")
        assertTrue(onAllNodesWithContentDescription("Close").fetchSemanticsNodes().isNotEmpty(), "the carried tile is not selected")
        onRoot().performTouchInput { click(Offset(centerX, height - EDGE_INSET)) }
        mainClock.advanceTimeBy(HOVER_MS)
        assertTrue(onAllNodesWithContentDescription("Close").fetchSemanticsNodes().isEmpty(), "a tap beside the tiles kept the tile selected")
    }

    @Test
    fun aHoveredCatalogCellKeepsTheColorOfItsThumbnailAndLabel() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_TALL_HEIGHT) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = emptyList(), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        val home = run {
            openGallery(
                agent,
                object : BarePlatform() {
                    override val hasHover = true
                },
            )
            dateThumb()
        }
        val offer = onNodeWithText("Date").fetchSemanticsNode().boundsInRoot
        val caption = Offset(offer.center.x + offer.width / 4, offer.bottom - EDGE_INSET * 2)
        fun at(p: Offset) = onRoot().captureToImage().toPixelMap()[p.x.toInt(), p.y.toInt()]
        val captionBefore = at(caption)
        val thumbBefore = at(home)
        onRoot().performMouseInput { moveTo(home) }
        mainClock.advanceTimeBy(HOVER_MS)
        assertEquals(thumbBefore, at(home), "the hovered thumbnail changed color")
        assertEquals(captionBefore, at(caption), "the hover lit the label row beside the thumbnail")
    }

    private fun runOverACutTile(
        width: Int = CUT_WIDTH,
        height: Int = CUT_HEIGHT,
        layout: LayoutClass = LayoutClass.PHONE,
        block: ComposeUiTest.(tag: String) -> Unit,
    ) = runDesktopOnMainClock(width, height) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = (0..2).map { Clock1.at(col = it, row = 0) }, detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        showCardEditor(agent, platform = DesktopSourcesPlatform, layoutClass = layout, startBrowsing = true)
        settle()
        if (layout == LayoutClass.DESKTOP) {
            showSection(GallerySection.OWN)
            settle()
        }
        block(cutOffer())
    }

    private fun ComposeUiTest.cutOffer(): String {
        val offers = SemanticsMatcher("a gallery offer") { it.config.getOrNull(SemanticsProperties.TestTag)?.startsWith(OFFER_TILE_TAG) == true }
        val tags = onAllNodes(offers, useUnmergedTree = true).fetchSemanticsNodes().map { it.config[SemanticsProperties.TestTag] }
        return tags.firstOrNull { cell(it).let { cell -> cell.boundsInRoot.height in CUT_SEEN_MIN..cell.size.height - 1f } }
            ?: error("no gallery tile is cut: ${tags.map { cell(it).let { cell -> "$it ${cell.boundsInRoot} of ${cell.size.height}" } }}")
    }

    private fun cellOf(tag: String) = hasRequestFocusAction() and hasAnyDescendant(hasTestTag(tag))

    private fun ComposeUiTest.cell(tag: String) = onNode(cellOf(tag), useUnmergedTree = true).fetchSemanticsNode()

    private fun ComposeUiTest.offer(tag: String) = onNodeWithTag(tag, useUnmergedTree = true).fetchSemanticsNode()

    @Test
    fun aPressOnAPartlyCutGalleryTileMovesNeitherTheSheetNorTheTile() = runOverACutTile { tag ->
        val rest = sheetTop()
        val start = offer(tag).positionInRoot.y
        val finger = offer(tag).boundsInRoot.center
        onRoot().performTouchInput { down(finger) }
        repeat(PRESS_FRAMES) {
            mainClock.advanceTimeByFrame()
            assertEquals(rest to start, sheetTop() to offer(tag).positionInRoot.y, "sheet and tile top at pressed frame $it")
        }
        onRoot().performTouchInput { up() }
        repeat(PRESS_FRAMES) {
            mainClock.advanceTimeByFrame()
            assertEquals(rest, sheetTop(), "sheet top at frame $it after the release")
        }
    }

    @Test
    fun aMousePressOnATileCutByTheSidePanelLeavesItInPlace() = runOverACutTile(WIDE_WIDTH, CUT_WIDE_HEIGHT, LayoutClass.DESKTOP) { tag ->
        val start = offer(tag).positionInRoot.y
        val pointer = offer(tag).boundsInRoot.center
        onRoot().performMouseInput {
            moveTo(pointer)
            press()
        }
        repeat(PRESS_FRAMES) {
            mainClock.advanceTimeByFrame()
            assertEquals(start, offer(tag).positionInRoot.y, "tile top at pressed frame $it")
        }
        onRoot().performMouseInput { release() }
    }

    @Test
    fun aMouseWheelOverTheGalleryScrollsTheListAndLeavesTheSheet() = runOverACutTile { tag ->
        val rest = sheetTop()
        val start = offer(tag).positionInRoot.y
        val pointer = Offset(EDGE_INSET, offer(tag).boundsInRoot.top)
        onRoot().performMouseInput {
            moveTo(pointer)
            scroll(1f)
        }
        settle()
        assertEquals(rest, sheetTop(), "the wheel moved the sheet")
        assertTrue(offer(tag).positionInRoot.y < start, "the wheel did not scroll the list")
    }

    @Test
    fun aFocusedCutGalleryTileScrollsIntoViewUnderASheetThatStays() = runOverACutTile { tag ->
        val rest = sheetTop()
        onNode(cellOf(tag), useUnmergedTree = true).requestFocus()
        repeat(PRESS_FRAMES) {
            mainClock.advanceTimeByFrame()
            assertEquals(rest, sheetTop(), "sheet top at frame $it after the focus")
        }
        assertEquals(cell(tag).size.height.toFloat(), cell(tag).boundsInRoot.height, "the focused tile stays cut")
    }

    @Test
    fun aTapOnTheListWhileTheSheetSettlesEndsAtAStop() = runOverACutTile {
        val open = sheetTop()
        throwSheetTo(0f)
        val tall = sheetTop()
        val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        onRoot().performTouchInput { swipe(handle, handle + Offset(0f, FLICK), durationMillis = FLICK_MS) }
        repeat(2) { mainClock.advanceTimeByFrame() }
        val flying = sheetTop()
        assertTrue(flying != open && flying != tall, "the sheet is not settling: $flying between $tall and $open")
        onRoot().performTouchInput { click(Offset(EDGE_INSET, flying + LIST_DEPTH)) }
        settle()
        assertTrue(sheetTop() == open || sheetTop() == tall, "the tap left the sheet at ${sheetTop()}, its stops are $tall and $open")
    }
}
