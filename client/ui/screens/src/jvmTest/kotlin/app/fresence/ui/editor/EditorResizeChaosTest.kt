@file:Suppress("ktlint:standard:max-line-length")

package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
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
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.uikit.retreatProblem
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertTrue
import kotlin.test.fail

private const val TOUCHES = 120
private const val SLOW_TOUCH_FACTOR = 5
private const val SEED = 20261201
private const val MAX_WAIT_FRAMES = 40
private const val STABLE_FRAMES = 3
private const val SETTLE_MS = 3_000L
private const val FRAME_MS = 16L
private const val REACH = 260f
private const val HANDLE_GRAB = 14f
private const val REST_SLACK = 1.5f
private const val PASS_DP = 1f
private const val MIN_RESIZED = 10
private const val EDGE_STILL = 1f

private const val SETTLING_RESIDUAL_DP = 4f
private const val FIRST_FRAME_SHARE = 0.5f

private fun snapProblem(name: String, path: List<Float?>): String? {
    val released = path.firstOrNull() ?: return null
    val next = path.getOrNull(1) ?: return null
    val rest = path.last() ?: return null
    val residual = abs(released - rest)
    if (residual < SETTLING_RESIDUAL_DP || abs(next - released) <= FIRST_FRAME_SHARE * residual) return null
    return "$name covered ${"%.1f".format(abs(next - released))} of its ${"%.1f".format(residual)} dp residual in the first frame after release: ${path.map {
        it?.let { v -> "%.1f".format(v) }
    }}"
}

private val Lone = Clock1.at(col = 1, row = 0, cols = 1, rows = 1)

@OptIn(ExperimentalTestApi::class)
class EditorResizeChaosTest : MainClockTest() {
    @Test
    fun twitchyHandleDragsSettleTheEdgeOnItsCellWithoutPassingIt() {
        val touches = twitchyTouches(TOUCHES)
        runSkikoOnMainClock(Size(SHEET_WINDOW_WIDTH.toFloat(), SHEET_WINDOW_HEIGHT.toFloat()), testTimeout = twitchyTimeout(touches * SLOW_TOUCH_FACTOR)) {
            twitchyResize(touches)
        }
    }

    private fun ComposeUiTest.twitchyResize(touches: Int) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(row = listOf(Lone)) }
        mainClock.autoAdvance = false
        showEditor(agent)
        val seed = twitchySeed(SEED)
        val random = Random(seed)
        val grid = grids().row
        val dp = density.density
        var resized = 0

        fun frames(count: Int) = repeat(count) { mainClock.advanceTimeBy(FRAME_MS) }

        fun drawn(): Rect? = onAllNodesWithTag(GRID_TILE_TAG, useUnmergedTree = true).fetchSemanticsNodes(atLeastOneRootRequired = false)
            .map { it.boundsInRoot.takeIf { bounds -> bounds.height >= grid.cell - 1f } }
            .firstOrNull()

        fun cell(): Rect {
            val place = agent.rowNow().single().gridPlace
            val left = grid.topLeft.x + grid.step * place.col
            return Rect(left, grid.topLeft.y, left + grid.step * place.cols - (grid.step - grid.cell), grid.topLeft.y + grid.cell)
        }

        fun selected() = onAllNodesWithContentDescription("Remove").fetchSemanticsNodes(atLeastOneRootRequired = false).isNotEmpty()

        fun checkRest(what: String) {
            mainClock.advanceTimeBy(EDITOR_SAVE_DELAY_MS + FRAME_MS)
            if (agent.layout().let { it.row.size != 1 || it.detail.isNotEmpty() }) return
            val rect = drawn() ?: return
            val model = cell()
            if (rect.height < model.height - REST_SLACK * dp) return
            val off = listOf(rect.left - model.left, rect.right - model.right).maxOf { abs(it) }
            assertTrue(off <= REST_SLACK * dp, "$what: the tile rests at $rect, its cell ${agent.rowNow().single().gridPlace} is at $model")
        }

        fun resetIfTheTileLeftTheRow(): Boolean {
            val layout = agent.layout()
            if (layout.row.size == 1 && layout.detail.isEmpty()) return false
            runBlocking { agent.setLayout(row = listOf(Lone)) }
            mainClock.advanceTimeBy(SETTLE_MS)
            return true
        }

        repeat(touches) { touch ->
            resetIfTheTileLeftTheRow()
            if (!selected()) {
                onRoot().performTouchInput { click(cell().center) }
                mainClock.advanceTimeBy(HOVER_MS)
            }
            val before = agent.rowNow().single().gridPlace
            val at = cell()
            val handle = if (random.nextBoolean()) Offset(at.right, at.center.y) else Offset(at.left, at.center.y)
            val origin = Rect(handle, HANDLE_GRAB)
            val start = drawn()
            var carried = false
            var lastDragFrame: Rect? = start
            fun watchBothEdges() {
                frames(1)
                val now = drawn() ?: return
                lastDragFrame = now
                if (start != null && abs(now.left - start.left) > EDGE_STILL && abs(now.right - start.right) > EDGE_STILL) carried = true
                if (now.height > grid.cell + EDGE_STILL) carried = true
            }
            val gesture = try {
                twitch(onRoot(), random, REACH, origin, cancels = true, each = ::watchBothEdges)
            } catch (
                e: Throwable,
            ) {
                throw AssertionError("touch $touch of seed $seed: ${e.message}", e)
            }
            val what = "touch $touch of seed $seed, ${gesture.text}"
            val path = mutableListOf(lastDragFrame)
            var still = 0
            repeat(1 + random.nextInt(0, MAX_WAIT_FRAMES)) {
                frames(1)
                val now = drawn()
                still = if (now == path.lastOrNull()) still + 1 else 0
                path += now
            }
            if (resetIfTheTileLeftTheRow()) return@repeat
            val after = agent.rowNow().single().gridPlace
            val stretched = !carried && (after.col == before.col || after.col + after.cols == before.col + before.cols)
            if (stretched) {
                retreatProblem("left edge after $what", path.map { it?.left?.div(dp) }, PASS_DP)?.let { fail(it) }
                retreatProblem("right edge after $what", path.map { it?.right?.div(dp) }, PASS_DP)?.let { fail(it) }
                if (still >= STABLE_FRAMES) {
                    snapProblem("left edge after $what", path.map { it?.left?.div(dp) })?.let { fail(it) }
                    snapProblem("right edge after $what", path.map { it?.right?.div(dp) })?.let { fail(it) }
                }
            }
            if (still >= STABLE_FRAMES) checkRest(what)
            val end = path.lastOrNull()
            if (!carried && start != null && end != null && abs(end.width - start.width) > grid.step / 2) resized++
        }
        mainClock.advanceTimeBy(SETTLE_MS)
        checkRest("after the last touch of seed $seed")
        if (seed == SEED) assertTrue(resized >= MIN_RESIZED, "only $resized of $touches touches resized the tile")
    }
}
