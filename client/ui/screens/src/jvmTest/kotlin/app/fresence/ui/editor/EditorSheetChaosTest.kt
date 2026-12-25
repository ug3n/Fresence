package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.advanceEventTime
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.up
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.uikit.RestCheck
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.chaos
import app.fresence.uikit.twitchyTimeout
import app.fresence.uikit.twitchyTouches
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.sign
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val TWITCHY_SEED = 20261119
private const val TWITCHY_TOUCHES = 30
private const val SLOW_TOUCH_FACTOR = 5
private const val PREVIOUS_STEPS = 12
private const val TWITCHY_MAX_WAIT_FRAMES = 45
private const val TWITCHY_REACH = 0.8f
private const val TWITCHY_MIN_PLAYED = 1
private const val RESTORE_TRIES = 6
private const val RESTORE_MS = 400L
private const val PROBE_MS = 300
private const val LIST_JUMP = 250f
private const val END_SLACK = 1f
private const val COLLAPSED_TAIL_PX = 3f
private const val PASS_SLACK = 1f
private const val MOVED_PX = 20f
private const val CLICK_REACH = 10f
private const val SIDE_MARGIN = 10f
private const val SWIPE_PX = 242f
private const val SWIPE_DRIFT_PX = 10f
private const val SWIPE_MS = 21L
private const val SWIPE_HOLD_MS = 88L
private const val THROW_MS = 40L
private const val THROW_PX = 60f
private const val LIST_FLICK_PX = 200f
private const val THROW_FRAMES = 3

private class Look(val top: Float?, val grab: Offset?, val pane: Rect?, val title: String?, val list: Pair<Float, Float>?)

@OptIn(ExperimentalTestApi::class)
class EditorSheetChaosTest : MainClockTest() {
    @Test
    fun twitchyTouchesLeaveTheSheetInsideItsRangeNeverPassItAndMoveTheListOrTheSheetNotBoth() {
        val touches = twitchyTouches(TWITCHY_TOUCHES)
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0, cols = 1, rows = 1))) }
        val window = Size(SHEET_WINDOW_WIDTH.toFloat(), SHEET_WINDOW_HEIGHT.toFloat())
        runSkikoOnMainClock(window, testTimeout = twitchyTimeout(touches * SLOW_TOUCH_FACTOR)) { twitchySheet(agent, touches) }
    }

    @Test
    fun aSwipeOrATapOnTheGallerySideMarginLeavesTheSheetOpen() = openGallery { pane ->
        val from = Offset(pane.right - SIDE_MARGIN, pane.bottom - SIDE_MARGIN)
        onRoot().performTouchInput {
            down(from)
            moveTo(from + Offset(-SWIPE_PX, SWIPE_DRIFT_PX), delayMillis = SWIPE_MS)
            advanceEventTime(SWIPE_HOLD_MS)
            up()
        }
        mainClock.advanceTimeBy(HOVER_MS)
        assertTrue(look().top != null, "a swipe across the gallery from its side margin closed the sheet")
        onRoot().performTouchInput { click(Offset(pane.right - SIDE_MARGIN, pane.bottom - SIDE_MARGIN)) }
        mainClock.advanceTimeBy(HOVER_MS)
        assertTrue(look().top != null, "a tap on the gallery side margin closed the sheet")
    }

    @Test
    fun aHandleDragStopsTheCoastingListAndAFingerOnTheListHoldsTheSettlingSheet() = openGallery { pane ->
        val open = look().top
        val top = checkNotNull(look().grab)
        onRoot().performTouchInput { swipe(top, Offset(top.x, 0f), durationMillis = PROBE_MS.toLong()) }
        mainClock.advanceTimeBy(HOVER_MS)
        val tall = look().top
        val coast = Offset(pane.center.x, pane.bottom - 100f)
        onRoot().performTouchInput { swipe(coast, coast - Offset(0f, LIST_FLICK_PX), durationMillis = THROW_MS) }
        repeat(THROW_FRAMES) { mainClock.advanceTimeByFrame() }
        val handle = checkNotNull(look().grab)
        onRoot().performTouchInput { down(handle) }
        mainClock.advanceTimeByFrame()
        val stopped = checkNotNull(look().list).first
        onRoot().performTouchInput { moveTo(handle + Offset(0f, LIST_FLICK_PX), delayMillis = PROBE_MS.toLong()) }
        mainClock.advanceTimeByFrame()
        assertEquals(stopped, checkNotNull(look().list).first, "the list coasted on under a drag of the handle")
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(HOVER_MS)

        val grab = checkNotNull(look().grab)
        onRoot().performTouchInput { swipe(grab, grab - Offset(0f, THROW_PX), durationMillis = THROW_MS) }
        repeat(THROW_FRAMES) { mainClock.advanceTimeByFrame() }
        val list = Offset(pane.right - SIDE_MARGIN, pane.bottom - SIDE_MARGIN)
        onRoot().performTouchInput { down(list) }
        mainClock.advanceTimeByFrame()
        val caught = checkNotNull(look().top)
        mainClock.advanceTimeBy(HOVER_MS)
        assertEquals(caught, checkNotNull(look().top), absoluteTolerance = 1f, "the sheet went on under a finger on the list")
        onRoot().performTouchInput { up() }
        mainClock.advanceTimeBy(HOVER_MS)
        val rest = look().top
        assertTrue(rest == open || rest == tall, "the sheet let go at $caught rests at $rest, its stops are $tall and $open")
    }

    @Test
    fun aSecondFingerTappingTheChosenCellOrTheHandleWhileTheFirstDragsTheGalleryListChangesNothing() = openGallery { pane ->
        val title = checkNotNull(look().title)
        val cell = grids().detail.cellCenter(col = 1, row = 0, cols = 1, rows = 1)
        val list = Offset(pane.center.x, pane.bottom - 100f)
        fun dragWithSecondFingerAt(second: Offset) = onRoot().performTouchInput {
            down(0, list)
            moveTo(0, list + Offset(0f, -40f), delayMillis = 40L)
            moveTo(0, list + Offset(0f, -80f), delayMillis = 40L)
            down(1, second)
            advanceEventTime(60L)
            up(1)
            moveTo(0, list + Offset(0f, -120f), delayMillis = 40L)
            up(0)
        }
        dragWithSecondFingerAt(cell)
        mainClock.advanceTimeBy(HOVER_MS)
        assertEquals(title, look().title, "a second finger tapping the chosen cell during a list drag closed the gallery")
        val grab = checkNotNull(look().grab)
        onRoot().performTouchInput { swipe(grab, Offset(grab.x, 0f), durationMillis = PROBE_MS.toLong()) }
        mainClock.advanceTimeBy(HOVER_MS)
        val highest = checkNotNull(look().top)
        dragWithSecondFingerAt(checkNotNull(look().grab))
        mainClock.advanceTimeBy(HOVER_MS)
        assertEquals(highest, checkNotNull(look().top), absoluteTolerance = 1f, "a second finger tapping the handle during a list drag moved the sheet")
    }

    private fun openGallery(block: ComposeUiTest.(Rect) -> Unit) {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(detail = listOf(Clock1.at(col = 0, row = 0, cols = 1, rows = 1))) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            onRoot().performTouchInput { click(grids().detail.cellCenter(col = 1, row = 0, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            block(checkNotNull(look().pane))
        }
    }

    private fun ComposeUiTest.look(): Look {
        val nodes = onAllNodes(
            hasTestTag(SHEET_HANDLE_TAG) or
                SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange) or
                SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle),
            useUnmergedTree = true,
        ).fetchSemanticsNodes()
        val handle = nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.TestTag) == SHEET_HANDLE_TAG }?.boundsInRoot
        val top = handle?.top
        val pane = top?.let { t -> nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.PaneTitle) != null && it.boundsInRoot.top == t } }
        val list = top?.let { t ->
            nodes.firstOrNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null && it.boundsInRoot.top > t }
        }?.config?.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.let { it.value() to it.maxValue() }
        return Look(top, handle?.center, pane?.boundsInRoot, pane?.config?.getOrNull(SemanticsProperties.PaneTitle), list)
    }

    private fun ComposeUiTest.tiles(): Int = onAllNodes(hasTestTag(GRID_TILE_TAG)).fetchSemanticsNodes().size

    private fun pixels(jump: Float): Float = if (abs(jump) > LIST_JUMP) sign(jump) else jump

    private fun atEnd(list: Pair<Float, Float>?) = list == null || list.first <= 0f || list.second <= list.first

    private fun ComposeUiTest.twitchySheet(agent: SampleAgent, touches: Int) {
        mainClock.autoAdvance = false
        showEditor(agent, pressFocus = false)
        val cell = grids().detail.cellCenter(col = 1, row = 0, cols = 1, rows = 1)
        val windowHeight = onRoot().fetchSemanticsNode().boundsInRoot.height
        onRoot().performTouchInput { click(cell) }
        mainClock.advanceTimeBy(HOVER_MS)
        val galleryTitle = checkNotNull(look().title) { "the gallery sheet is not open" }
        val startTiles = tiles()

        fun swipeTo(y: Float): Float {
            val grab = checkNotNull(look().grab)
            onRoot().performTouchInput { swipe(grab, Offset(grab.x, y), durationMillis = PROBE_MS.toLong()) }
            mainClock.advanceTimeBy(HOVER_MS)
            return checkNotNull(look().top)
        }
        val highest = swipeTo(0f)
        val lowest = swipeTo(windowHeight - 1f)
        assertTrue(lowest - highest > 100f, "the sheet range is $highest to $lowest")

        fun placed(now: Look) = now.top != null && now.title == galleryTitle && now.top <= lowest + END_SLACK && tiles() == startTiles

        fun bringBack(): Boolean {
            var restored = false
            repeat(RESTORE_TRIES) {
                if (placed(look())) return restored
                restored = true
                mainClock.advanceTimeBy(RESTORE_MS)
                val added = onAllNodes(hasTestTag(GRID_TILE_TAG)).fetchSemanticsNodes().map { it.boundsInRoot }.drop(startTiles).firstOrNull()
                when {
                    placed(look()) -> Unit
                    onAllNodesWithContentDescription("Remove").fetchSemanticsNodes().isNotEmpty() -> onNodeWithContentDescription("Remove").performClick()
                    added != null -> onRoot().performTouchInput { click(added.center) }
                    else -> onRoot().performTouchInput { click(cell) }
                }
                mainClock.advanceTimeBy(RESTORE_MS)
            }
            check(placed(look())) { look().let { "the gallery sheet did not come back: top ${it.top}, title ${it.title}, ${tiles()} tiles of $startTiles" } }
            return restored
        }

        fun restore(): Boolean {
            val restored = bringBack()
            if (restored) {
                onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).performTouchInput { click() }
                mainClock.advanceTimeBy(RESTORE_MS)
                check(placed(look())) { "the gallery sheet did not collapse" }
            }
            return restored
        }

        val rests = mutableSetOf<String>()
        var previousSteps = listOf<String>()
        var settleDir = 0f
        var lastSheetDir = 0f
        var lastSheetMoved = 0f
        val kinds = listOf("sheet", "list", "dismissed", "second", "drifted")
        val liftedTile = RestCheck("lifted tile") { "drawn".takeIf { onAllNodes(hasTestTag(LIFTED_TILE_TAG)).fetchSemanticsNodes().isNotEmpty() } }
        val run = chaos(TWITCHY_SEED, touches, kinds, TWITCHY_MIN_PLAYED, cancels = true, rest = listOf(liftedTile), restore = { restore() }) {
            val start = look()
            val y0 = checkNotNull(start.top)
            val pane = checkNotNull(start.pane)
            val origin = Rect(pane.left, pane.top, pane.right - 1f, pane.bottom - 1f)
            val startedRested = !caught
            var topAt = y0
            var listAt = start.list
            var sheetTravel = 0f
            var listTravel = 0f
            var sheetMovedPx = 0f
            var listMovedPx = 0f
            var closing = false
            var first = true
            val faults = mutableListOf<String>()
            val steps = mutableListOf("t=${mainClock.currentTime} start y=$y0 l=${start.list} rested=$startedRested")

            fun observe(now: Look, finger: Boolean) {
                val top = now.top ?: return
                steps += "y=$top l=${now.list}"
                if (top > lowest + END_SLACK && !closing) {
                    closing = true
                    steps += "CLOSING t=${mainClock.currentTime} finger=$finger"
                }
                if (!closing && top < highest - PASS_SLACK) faults += "the sheet is $top, past the highest $highest"
                val sheetMoved = if (closing) 0f else top - topAt
                val listMoved = pixels((now.list?.first ?: 0f) - (listAt?.first ?: 0f))
                val atBound = topAt <= highest + END_SLACK || topAt >= lowest - END_SLACK || top <= highest + END_SLACK || top >= lowest - END_SLACK
                val listEnd = atEnd(listAt) || atEnd(now.list)
                val decaying = abs(sheetMoved) <= abs(lastSheetMoved)
                val settleCarry = decaying || (!startedRested && sign(sheetMoved) == settleDir)
                if (abs(sheetMoved) > END_SLACK && listMoved != 0f && !atBound && !listEnd && !settleCarry) {
                    faults += "the list moved $listMoved px to ${now.list} while the sheet moved $sheetMoved px to $top"
                }
                if (!closing && abs(sheetMoved) > END_SLACK) lastSheetDir = sign(sheetMoved)
                lastSheetMoved = sheetMoved
                if (finger) {
                    if (!closing) sheetTravel += abs(sheetMoved)
                    listTravel += abs(listMoved)
                }
                sheetMovedPx = maxOf(sheetMovedPx, abs(top - y0))
                listMovedPx += abs(listMoved)
                if (first && startedRested && abs(top - y0) > END_SLACK) faults += "a finger landing on the rested sheet moved it from $y0 to $top"
                first = false
                topAt = top
                listAt = now.list
            }

            val gesture = twitch(onRoot(), windowHeight * TWITCHY_REACH, origin) { observe(look(), finger = true) }
            val up = look()
            val what = "${what()}, let go at ${up.top}, the last steps of the touch before $previousSteps"
            val samples = mutableListOf(up.top)
            val lists = mutableListOf(up.list?.first)
            wait(TWITCHY_MAX_WAIT_FRAMES) {
                val now = look()
                samples += now.top
                lists += now.list?.first
                observe(now, finger = false)
            }
            val settled = samples.size >= 3 && samples.takeLast(2).distinct().size == 1 && lists.takeLast(2).distinct().size == 1
            settleDir = if (settled) 0f else lastSheetDir
            if (up.top == null || samples.last() == null) closing = true
            val shown = look()
            if (shown.top != null && (shown.title != galleryTitle || tiles() != startTiles) || closing && gesture.text.contains("second finger")) {
                played("drifted")
                return@chaos false
            }
            if (closing) {
                val clicked = gesture.farthest <= CLICK_REACH
                played(if (clicked) "drifted" else "dismissed")
                val allowed = y0 >= lowest - COLLAPSED_TAIL_PX || !startedRested || gesture.text.contains("second finger") || clicked
                val reach = gesture.farthest
                assertTrue(allowed, "$what closed the sheet from $y0 with the finger $reach px at most from its down, not from $lowest; steps $steps")
            } else {
                val rest = samples.last()
                if (settled && rest != null) {
                    assertTrue(rest in (highest - PASS_SLACK)..(lowest + PASS_SLACK), "$what rests at $rest outside $highest to $lowest; steps $steps")
                    val toward = sign(rest - (up.top ?: rest))
                    if (toward != 0f) {
                        val past = samples.filterNotNull().maxOf { (it - rest) * toward }
                        assertTrue(past <= PASS_SLACK, "$what passes its rest $rest by $past px after the up; samples $samples")
                    }
                    rests += when {
                        rest <= highest + END_SLACK -> "highest"
                        rest >= lowest - END_SLACK -> "lowest"
                        else -> "between"
                    }
                }
            }
            if (sheetMovedPx >= MOVED_PX) played("sheet")
            if (listMovedPx >= 1f) played("list")
            if (gesture.text.contains("second finger down")) played("second")
            assertEquals(listOf(), faults, "$what; steps $steps")
            if (gesture.sideways && startedRested && !closing) {
                assertTrue(
                    sheetTravel + listTravel <= gesture.vertical + 2f,
                    "$what started sideways moves ${sheetTravel + listTravel} px vertically for ${gesture.vertical} px of the finger; steps $steps",
                )
            }
            previousSteps = steps.takeLast(PREVIOUS_STEPS)
            settled && !closing
        }
        mainClock.advanceTimeBy(HOVER_MS * 2)
        restore()
        if (run.fixed) assertEquals(setOf("highest", "between", "lowest"), rests, "every kind of rest is played")
    }
}
