@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridKind
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlinx.coroutines.runBlocking
import kotlin.math.absoluteValue
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue

private const val PHONE_TOUCHES = 120
private const val PHONE_SEED = 20261214
private const val PHONE_REACH = 600f

@OptIn(ExperimentalTestApi::class)
class EditorCatalogPhoneChaosTest : EditorCatalogScenes() {
    @Test
    fun twitchyTouchesOnACatalogTileAtPhoneWidthKeepTheFocusAboveTheSheetAndTheCardStillWhileCarried() {
        val touches = twitchyTouches(PHONE_TOUCHES)
        runSkikoOnMainClock(Size(PHONE_WIDTH.toFloat(), PHONE_TALL_HEIGHT.toFloat()), testTimeout = twitchyTimeout(touches)) { twitchyPhoneCatalog(touches) }
    }

    @OptIn(ExperimentalTestApi::class)
    private fun ComposeUiTest.twitchyPhoneCatalog(touches: Int) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = listOf(Clock1.at(col = 3, row = 0)), detail = emptyList(), commands = emptyList()) }
        mainClock.autoAdvance = false
        showEditor(agent)
        mainClock.advanceTimeBy(HOVER_MS)
        val random = Random(twitchySeed(PHONE_SEED))
        val static = grids()
        fun shift() = tileBounds().minOf { it.top } - static.row.topLeft.y
        fun rect(f: Focus): Rect {
            val grid = static.of(f.kind)
            val topLeft = grid.topLeft + Offset(grid.step * f.col, grid.step * f.row + shift())
            return Rect(topLeft, Size(grid.step * (f.cols - 1) + grid.cell, grid.step * (f.rows - 1) + grid.cell))
        }
        fun sheetTopOrNull() = onAllNodesWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()?.boundsInRoot?.top
        var focus: Focus? = null
        var count = 1
        var dropped = 0
        var lifts = 0
        repeat(touches) { touch ->
            onAllNodes(isRoot()).fetchSemanticsNodes().drop(1).forEach { _ ->
                onAllNodes(isRoot())[1].performTouchInput { click(Offset(EDGE_INSET, EDGE_INSET)) }
                settle()
            }
            if (!galleryShown()) {
                val taken = agent.layout().detail.flatMap { w ->
                    (0 until w.gridPlace.cols).flatMap { c ->
                        (0 until w.gridPlace.rows).map { r ->
                            w.gridPlace.col +
                                c to
                                w.gridPlace.row + r
                        }
                    }
                }.toSet()
                val limit = sheetTopOrNull() ?: Float.MAX_VALUE
                val free = (0 until GridKind.DETAIL.rows).flatMap { r -> (0 until GRID_COLUMNS).map { c -> c to r } }
                    .map { (c, r) -> Focus(GridKind.DETAIL, c, r, 1, 1) }
                    .firstOrNull { (it.col to it.row) !in taken && rect(it).bottom < limit } ?: return@repeat
                onRoot().performTouchInput { click(rect(free).center) }
                settle()
                assertTrue(galleryShown(), "touch $touch: the gallery did not open for the free cell ${free.col}, ${free.row}")
                focus = free
            }
            val before = agent.layout()
            val thumb = dateThumb()
            val origin = Rect(thumb - Offset(ORIGIN_HALF, ORIGIN_HALF / 2), thumb + Offset(ORIGIN_HALF, ORIGIN_HALF / 2))
            val carried = mutableListOf<Float>()
            val played = twitch(onRoot(), random, PHONE_REACH, origin, press = CATALOG_HOLD_MS, cancels = true) {
                if (onAllNodesWithTag(LIFTED_TILE_TAG).fetchSemanticsNodes().isNotEmpty()) carried += tileBounds().minOf { it.top }
            }
            settle(saved = agent)
            val what = "touch $touch (${played.text})"
            assertTrue(onAllNodes(hasTestTag(LIFTED_TILE_TAG)).fetchSemanticsNodes().isEmpty(), "$what: a lifted tile is still drawn at rest")
            val moved = carried.maxOfOrNull { (it - carried.first()).absoluteValue } ?: 0f
            assertTrue(moved < 1f, "$what: the card moved by $moved while the tile was carried: ${carried.map { "%.1f".format(it) }}")
            val saved = agent.layout()
            val tiles = saved.row.size + saved.detail.size
            assertTrue(tiles - count in 0..1, "$what: the card went from $count to $tiles tiles")
            if (tiles > count && !played.tapped) dropped++
            if (carried.isNotEmpty()) lifts++
            count = tiles
            val grown = GridKind.entries.firstOrNull { k ->
                (if (k == GridKind.ROW) saved.row else saved.detail).size >
                    (if (k == GridKind.ROW) before.row else before.detail).size
            }
            focus = when {
                played.text.contains("second finger") -> null
                grown != null -> (
                    if (grown ==
                        GridKind.ROW
                    ) {
                        saved.row
                    } else {
                        saved.detail
                    }
                    ).last().gridPlace.let { Focus(grown, it.col, it.row, it.cols, it.rows) }
                saved == before -> focus
                else -> null
            }
            val top = sheetTopOrNull()
            focus?.let { f -> if (top != null) assertTrue(rect(f).bottom <= top + 1f, "$what: the focus at ${rect(f)} rests under the sheet top $top") }
        }
        assertTrue(dropped >= MIN_DROPPED, "no touch dragged a tile onto the card, the run did not reach the drop: $lifts lifts, $count tiles")
    }
}

private class Focus(val kind: GridKind, val col: Int, val row: Int, val cols: Int, val rows: Int)
