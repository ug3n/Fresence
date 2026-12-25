@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.uikit.jumpProblem
import app.fresence.uikit.retreatProblem
import kotlinx.coroutines.runBlocking
import kotlin.math.absoluteValue
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.fail

private const val PHONE_PX_WIDTH = 393
private const val PHONE_PX_HEIGHT = 864
private const val FRAMES_PER_STEP = 3
private const val REST_TOLERANCE = 2f
private const val LANDED_TOLERANCE = 40f
private const val SHEET_HALF = 0.45f
private const val OVER_THE_SHEET = 60f
private const val FREE_ROW = 3
private const val RETURN_FRAMES = 130

private enum class Exit { LAND, REFUSE_OVER_SHEET, BACK, CROSS_GRID }

@OptIn(ExperimentalTestApi::class)
class EditorCarryMatrixTest : EditorCatalogScenes() {
    private class Trace {
        val cardTop = mutableListOf<Float>()
        val lifted = mutableListOf<Rect>()
    }

    private fun agent(): SampleAgent = SampleAgent(DemoClock()).also {
        runBlocking {
            it.setLayout(
                row = (0 until FREE_ROW).map { c -> Clock1.at(col = c, row = 0) },
                detail = (0 until 2).flatMap { r -> (0 until 4).map { c -> Clock1.at(col = c, row = r) } },
                commands = emptyList(),
            )
        }
    }

    private fun ComposeUiTest.frame(trace: Trace, lift: Boolean = true) {
        mainClock.advanceTimeBy(FRAME_MS)
        trace.cardTop += tileBounds().minOf { it.top }
        if (lift) onAllNodesWithTag(LIFTED_TILE_TAG).fetchSemanticsNodes().lastOrNull()?.let { trace.lifted += it.boundsInRoot }
    }

    private fun ComposeUiTest.tracedGlide(trace: Trace, from: Offset, to: Offset) {
        for (step in 1..MOVE_STEPS) {
            onRoot().performTouchInput { moveTo(from + (to - from) * (step / MOVE_STEPS.toFloat()), delayMillis = FRAME_MS) }
            repeat(FRAMES_PER_STEP) { frame(trace, lift = it == FRAMES_PER_STEP - 1) }
        }
    }

    private fun ComposeUiTest.rowFreeCell() = grids().row.cellCenter(col = FREE_ROW, row = 0, cols = 1, rows = 1)

    private fun ComposeUiTest.detailFreeCell() = detailCell(col = 1, row = 2, cols = 1)

    private fun ComposeUiTest.carry(entry: String, exit: Exit, target: (ComposeUiTest) -> Offset, origin: (ComposeUiTest) -> Offset): Pair<Trace, List<Rect>> {
        val back = TestBack()
        val agent = agent()
        mainClock.autoAdvance = false
        showEditor(agent, back = back)
        if (entry == "catalog") {
            onRoot().performTouchInput { click(rowFreeCell()) }
            settle()
            check(galleryShown()) { "the gallery did not open" }
        } else {
            onRoot().performTouchInput { click(detailCell(col = 1, row = 1, cols = 1)) }
            settle()
        }
        throwSheetTo(PHONE_PX_HEIGHT * SHEET_HALF)
        val tilesBefore = tileBounds()
        val from = origin(this)
        val trace = Trace()
        onRoot().performTouchInput { down(from) }
        mainClock.advanceTimeBy(CATALOG_HOLD_MS)
        val over = target(this)
        tracedGlide(trace, from, over)
        when (exit) {
            Exit.BACK -> {
                back.back()
                repeat(FRAMES_PER_STEP) { frame(trace) }
                onRoot().performTouchInput { up() }
            }
            Exit.REFUSE_OVER_SHEET -> {
                val first = Offset(over.x, sheetTop() + OVER_THE_SHEET)
                tracedGlide(trace, over, first)
                val sheet = Offset(over.x, sheetTop() + OVER_THE_SHEET)
                tracedGlide(trace, first, sheet)
                onRoot().performTouchInput { up() }
            }
            Exit.LAND, Exit.CROSS_GRID -> onRoot().performTouchInput { up() }
        }
        repeat(RETURN_FRAMES) { frame(trace) }
        settleAndSave()
        return trace to tilesBefore
    }

    private fun ComposeUiTest.judge(entry: String, exit: Exit, trace: Trace, before: List<Rect>, goal: Offset, startedAt: Offset) {
        val label = "$entry carried, exit $exit"
        jumpProblem("$label: card top", trace.cardTop.zipWithNext { a, b -> (b - a).absoluteValue })?.let { fail(it) }
        retreatProblem("$label: card top", trace.cardTop)?.let { fail(it) }
        if (trace.lifted.size > 1) {
            jumpProblem("$label: lifted tile", trace.lifted.zipWithNext { a, b -> (b.center - a.center).getDistance() })?.let { fail(it) }
        }
        val now = tileBounds()
        when (exit) {
            Exit.LAND, Exit.CROSS_GRID -> {
                assertTrue(now.any { it.inflate(LANDED_TOLERANCE).contains(goal) }, "$label: no tile rests at the target $goal: $now")
            }
            Exit.REFUSE_OVER_SHEET, Exit.BACK -> {
                assertEquals(before.size, now.size, "$label: the tile count changed")
                if (entry == "catalog") {
                    val end = trace.lifted.lastOrNull()?.center
                    val home = end != null && (end - startedAt).getDistance() < LANDED_TOLERANCE
                    assertTrue(home, "$label: the tile ended at $end, its thumbnail is at $startedAt")
                } else {
                    val shift = now.minOf { it.top } - before.minOf { it.top }
                    val moved = before.maxOf { b -> now.minOf { (it.center - b.center - Offset(0f, shift)).getDistance() } }
                    assertTrue(moved < REST_TOLERANCE, "$label: a tile rests $moved px from where it started")
                }
            }
        }
    }

    private fun matrix(entry: String, exit: Exit, cross: Boolean) = runDesktopOnMainClock(PHONE_PX_WIDTH, PHONE_PX_HEIGHT) {
        var goal = Offset.Zero
        var start = Offset.Zero
        val catalog = entry == "catalog"
        val target: (ComposeUiTest) -> Offset = { t ->
            with(t) {
                val inRow = if (catalog) !cross else cross
                (if (inRow) rowFreeCell() else detailFreeCell()).also { goal = it }
            }
        }
        val origin: (ComposeUiTest) -> Offset = { t ->
            with(t) { (if (catalog) dateThumb() else detailCell(col = 1, row = 1, cols = 1)).also { start = it } }
        }
        val (trace, before) = carry(entry, exit, target, origin)
        judge(entry, exit, trace, before, goal, start)
    }

    @Test
    fun aCatalogTileLandedOnTheCardRestsWhereItLandedWithoutAPop() = matrix("catalog", Exit.LAND, cross = false)

    @Test
    fun aCatalogTileRefusedOverTheSheetReturnsToItsThumbnailWithoutAPop() = matrix("catalog", Exit.REFUSE_OVER_SHEET, cross = false)

    @Test
    fun aCatalogTileCancelledByBackReturnsToItsThumbnailWithoutAPop() = matrix("catalog", Exit.BACK, cross = false)

    @Test
    fun aCatalogTileCarriedToTheOtherGridRestsWhereItLandedWithoutAPop() = matrix("catalog", Exit.CROSS_GRID, cross = true)

    @Test
    fun aGridTileMovedInItsGridRestsWhereItLandedWithoutAPop() = matrix("grid", Exit.LAND, cross = false)

    @Test
    fun aGridTileRefusedOverTheSheetRestsWhereItStartedWithoutAPop() = matrix("grid", Exit.REFUSE_OVER_SHEET, cross = false)

    @Test
    fun aGridTileCancelledByBackRestsWhereItStartedWithoutAPop() = matrix("grid", Exit.BACK, cross = false)

    @Test
    fun aGridTileCarriedToTheOtherGridRestsWhereItLandedWithoutAPop() = matrix("grid", Exit.CROSS_GRID, cross = true)
}
