package app.fresence.ui.editor

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.click
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.round
import app.fresence.card.tile.gridPlace
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.BackFixture
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestBack
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.uikit.SHEET_HANDLE_TAG
import kotlinx.coroutines.runBlocking
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private const val SETTLE_FRAMES = 90
private const val OPENING_MS = 64L
private const val CARRY_STEPS = 8
private const val CARRY_CELLS = 1.2f
private val PHONES = listOf("23021RAAEG", "PJZ110")
private val FIRST = Clock1.at(col = 0, row = 0, cols = 1, rows = 1)
private val SECOND = Clock1.at(col = 2, row = 0, cols = 1, rows = 1)

@OptIn(ExperimentalTestApi::class)
class EditorBackTest : MainClockTest() {
    private class Rig(val input: TestBack, val agent: SampleAgent, var pageBacks: Int = 0, var rest: Float = 0f, var travel: Float = 0f)

    private fun ComposeUiTest.host(opening: Boolean = false, width: Int = SHEET_WINDOW_WIDTH): Rig {
        val agent = SampleAgent(DemoClock())
        runBlocking { agent.setLayout(detail = listOf(FIRST, SECOND)) }
        mainClock.autoAdvance = false
        val rig = Rig(TestBack(), agent)
        showEditor(agent, back = rig.input, onPageBack = { rig.pageBacks++ })
        if (width != SHEET_WINDOW_WIDTH) return rig
        tap(FIRST)
        mainClock.advanceTimeBy(HOVER_MS)
        rig.rest = assertNotNull(handleTop())
        rig.travel = SHEET_WINDOW_HEIGHT - rig.rest
        if (opening) {
            onRoot().performTouchInput { click(Offset(width - 4f, 60f)) }
            mainClock.advanceTimeBy(HOVER_MS)
            assertNull(handleTop())
            tap(FIRST)
            mainClock.advanceTimeBy(OPENING_MS)
        }
        return rig
    }

    private fun ComposeUiTest.tap(widget: WireWidget, wide: Boolean = false) {
        val p = widget.gridPlace
        onRoot().performTouchInput { click(grids(wide).detail.cellCenter(p.col, p.row, p.cols, p.rows)) }
    }

    private fun ComposeUiTest.handleTop(): Float? =
        runCatching { onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y }.getOrNull()

    private fun ComposeUiTest.tiles(): List<IntOffset> = onAllNodesWithTag(GRID_TILE_TAG).fetchSemanticsNodes().map { it.positionInRoot.round() }

    private fun ComposeUiTest.drawn(rig: Rig): Float? = handleTop()?.let { it - rig.rest }

    private fun ComposeUiTest.frame() {
        mainClock.advanceTimeByFrame()
        waitForIdle()
    }

    private fun ComposeUiTest.play(rig: Rig, phone: String, kind: String, skipStart: Boolean = false, onRelease: () -> Unit = {}): List<Float> {
        val groups = mutableListOf<MutableList<BackFixture.Event>>()
        BackFixture.load("$phone/handler-$kind").events.drop(if (skipStart) 1 else 0).forEach { event ->
            val group = groups.lastOrNull()
            if (group != null && event.atMillis - group.first().atMillis < 8) group += event else groups += mutableListOf(event)
        }
        val frames = mutableListOf<Float>()
        groups.forEachIndexed { at, group ->
            group.forEach {
                if (it.phase == BackFixture.Phase.COMPLETED || it.phase == BackFixture.Phase.CANCELLED) onRelease()
                rig.input.dispatch(it)
            }
            frame()
            drawn(rig)?.let { frames += it }
            val next = groups.getOrNull(at + 1)
            if (next != null) {
                repeat(((next.first().atMillis - group.first().atMillis) / (1000f / 60)).roundToInt().coerceAtLeast(1) - 1) {
                    frame()
                    drawn(rig)?.let { frames += it }
                }
            }
        }
        return frames
    }

    private fun ComposeUiTest.settle(rig: Rig): List<Float> {
        val frames = mutableListOf<Float>()
        repeat(SETTLE_FRAMES) {
            frame()
            drawn(rig)?.let { frames += it }
        }
        return frames
    }

    @Test
    fun commitCarriesTheSheetOffFromTheDrawnPoseAndClearsTheSelection() {
        for (phone in PHONES) {
            for (kind in listOf("commit", "fling", "button")) {
                runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
                    val rig = host()
                    var released = 0f
                    play(rig, phone, kind) { released = drawn(rig) ?: 0f }
                    val after = listOf(released) + settle(rig)
                    if (released < rig.travel - 1f) assertTrue(after.size > 3, "$phone/$kind removed the sheet on release: $after")
                    assertTrue(after.zipWithNext().all { (a, b) -> b >= a - 0.5f }, "$phone/$kind reversed: $after")
                    assertTrue(after.all { it < rig.travel + 1f }, "$phone/$kind overshot: $after")
                    assertNull(handleTop(), "$phone/$kind left the sheet")
                    assertEquals(0, rig.pageBacks)
                }
            }
        }
    }

    @Test
    fun cancelsReturnTheSheetAndKeepTheSelection() {
        for (phone in PHONES) {
            for (kind in listOf("cancel-late", "cancel-5")) {
                runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
                    val rig = host()
                    val frames = play(rig, phone, kind)
                    settle(rig)
                    assertTrue(frames.max() > 5f, "$phone/$kind did not preview: $frames")
                    assertEquals(0f, assertNotNull(drawn(rig), "$phone/$kind closed the sheet"), 0.5f)
                    assertEquals(0, rig.pageBacks)
                }
            }
        }
    }

    @Test
    fun aSwipeDuringTheOpenTakesTheDrawnPose() {
        for (phone in PHONES) {
            runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
                val rig = host(opening = true)
                val before = assertNotNull(drawn(rig))
                assertTrue(before > 1f, "the sheet was not opening: $before")
                rig.input.dispatch(BackFixture.load("$phone/handler-cancel-late").events.first())
                frame()
                val taken = assertNotNull(drawn(rig))
                assertTrue(abs(taken - before) < rig.travel / 4f, "$phone jumped at take: $before to $taken")
                play(rig, phone, "cancel-late", skipStart = true)
                settle(rig)
                assertEquals(0f, assertNotNull(drawn(rig)), 0.5f)
                assertEquals(0, rig.pageBacks)
            }
        }
    }

    @Test
    fun aTapOnAnotherTileDuringTheCloseKeepsThatSelection() {
        for (phone in PHONES) {
            runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
                val rig = host()
                rig.input.back()
                repeat(4) { frame() }
                val closing = assertNotNull(drawn(rig), "$phone closed before the tap")
                assertTrue(closing > 1f && closing < rig.travel - 1f, "$phone was not mid-carry: $closing")
                tap(SECOND)
                frame()
                val tapped = assertNotNull(drawn(rig), "$phone dropped the sheet at the tap")
                assertTrue(tapped < rig.travel - 1f, "$phone let the sheet arrive after the tap: $tapped")
                val back = listOf(tapped) + settle(rig)
                assertTrue(back.size == SETTLE_FRAMES + 1, "$phone lost the sheet after the tap: $back")
                assertTrue(back.zipWithNext().all { (a, b) -> b <= a + 0.5f }, "$phone kept closing after the tap: $back")
                assertTrue(back.zipWithNext().all { (a, b) -> a - b < rig.travel / 4f }, "$phone jumped back: $back")
                assertEquals(0f, back.last(), 0.5f, "$phone lost the new selection")
                assertEquals(0, rig.pageBacks)
            }
        }
    }

    @Test
    fun aBackDuringAReorderCarryPutsTheTileBackInsteadOfClosingTheSheet() = runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
        val rig = host()
        val home = tiles()
        val from = onAllNodesWithTag(GRID_TILE_TAG).fetchSemanticsNodes().minBy { it.positionInRoot.x }.boundsInRoot
        val to = from.center + Offset(from.width * CARRY_CELLS, from.height * CARRY_CELLS)
        onRoot().performTouchInput { down(from.center) }
        for (step in 1..CARRY_STEPS) {
            onRoot().performTouchInput { moveTo(from.center + (to - from.center) * (step / CARRY_STEPS.toFloat())) }
            frame()
        }
        assertTrue(tiles() != home, "the drag did not carry the tile: ${tiles()}")
        rig.input.back()
        settle(rig)
        assertNotNull(handleTop(), "back during the carry closed the sheet")
        assertEquals(home, tiles(), "back left the carried tile off its cell")
        assertEquals(0, rig.pageBacks, "back during the carry left the editor")
        onRoot().performTouchInput { up() }
        settle(rig)
        mainClock.advanceTimeBy(SAVE_MS)
        assertEquals(home, tiles(), "the release after back moved the tile")
        assertNotNull(handleTop(), "the release after back closed the sheet")
        assertEquals(listOf(FIRST, SECOND).map { it.gridPlace }, rig.agent.layout().detail.map { it.gridPlace }, "the cancelled carry still moved the tile")
    }

    @Test
    fun theWidePaneClosesOnReleaseWithNoMove() {
        for (phone in PHONES) {
            runDesktopOnMainClock(1280, SHEET_WINDOW_HEIGHT) {
                val rig = host(width = 1280)
                tap(FIRST, wide = true)
                mainClock.advanceTimeBy(HOVER_MS)
                val title = { runCatching { onNodeWithContentDescription("Close").fetchSemanticsNode().boundsInRoot }.getOrNull() }
                val rest = assertNotNull(title())
                var atRelease = rest
                play(rig, phone, "commit") { atRelease = assertNotNull(title(), "$phone closed before release") }
                assertEquals(rest, atRelease, "$phone moved the pane during the swipe")
                mainClock.advanceTimeBy(HOVER_MS)
                assertNull(title(), "$phone kept the selection")
                assertNull(handleTop())
                assertEquals(0, rig.pageBacks)
            }
        }
    }
}
