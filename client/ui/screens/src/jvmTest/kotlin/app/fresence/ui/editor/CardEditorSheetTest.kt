@file:OptIn(ExperimentalTestApi::class, InternalComposeUiApi::class)

package app.fresence.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.InternalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalPlatformWindowInsets
import androidx.compose.ui.platform.PlatformInsets
import androidx.compose.ui.platform.PlatformWindowInsets
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.down
import androidx.compose.ui.test.hasAnyDescendant
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.moveTo
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.swipe
import androidx.compose.ui.test.up
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.closing
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.card_editor_use_main
import app.fresence.ui.resources.editor_group_activity
import app.fresence.ui.resources.packs_open
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.captureToImage
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.twitch
import app.fresence.uikit.twitchySeed
import app.fresence.uikit.twitchyTouches
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.math.abs
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

class CardEditorSheetTest : MainClockTest() {
    private val packsLabel = runBlocking { getString(Res.string.packs_open) }
    private val useMainLabel = runBlocking { getString(Res.string.card_editor_use_main) }
    private var packsOpened = 0
    private var keyboard by mutableStateOf(0.dp)

    @Test
    fun switchingTheRoomTabDoesNotJumpTheSheet() {
        val agent = SampleAgent(DemoClock())
        val sheetRow = runBlocking { getString(Res.string.editor_group_activity) }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            lateinit var state: EditorState
            setContent {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                state = remember { closing(EditorState(agent, listOf("battery", "cpu"), Sample.weekend)) }
                TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                    MaterialTheme { CardEditor(state, TestPlatform, onBack = {}, startBrowsing = true) }
                }
            }
            waitUntil("the rooms are loaded", UI_WAIT_MS) { state.ui.rooms.isNotEmpty() }
            waitForIdle()
            mainClock.advanceTimeBy(HOVER_MS)
            fun sheetTop() = onAllNodes(hasText(sheetRow)).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top
            state.select(EditorScope.Main)
            mainClock.advanceTimeBy(HOVER_MS)
            val before = sheetTop()
            state.select(EditorScope.Room(Sample.weekend))
            val tops = listOf(before) + (0 until SWITCH_FRAMES).map {
                mainClock.advanceTimeByFrame()
                sheetTop()
            }
            assertTrue(tops.all { it != null }, "the sheet row is missing in some frames: $tops")
            val jumps = tops.zipWithNext { a, b -> abs(b!! - a!!) }
            assertTrue(jumps.max() <= MAX_FRAME_STEP, "the sheet moves $jumps px per frame after the tab switch")
        }
    }

    @Test
    fun theTilePickerNeverPutsTheHeaderUnderTheStatusBar() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        showUnderStatusBar()
        val rest = back().positionInRoot.y
        val grid = onNodeWithTag("$GRID_TAG:${GridKind.DETAIL}").fetchSemanticsNode().boundsInRoot
        mainClock.autoAdvance = false
        onRoot().performTouchInput { click(Offset(grid.left + CELL_INSET, grid.bottom - CELL_INSET)) }
        val frames = (0 until FRAMES).map {
            mainClock.advanceTimeByFrame()
            back().boundsInRoot
        }
        assertTrue(back().positionInRoot.y < rest, "the picker did not move the page: the header rests at $rest")
        val under = frames.firstOrNull { !it.isEmpty && it.top < STATUS_BAR }
        assertTrue(under == null, "the back button is drawn under the status bar at $under")
    }

    private fun ComposeUiTest.back() = onNodeWithContentDescription("Back").fetchSemanticsNode()

    private fun ComposeUiTest.showUnderStatusBar() {
        val phone = object : PlatformWindowInsets {
            override val statusBars = PlatformInsets(top = STATUS_BAR)
            override val systemBars = statusBars
        }
        val agent = SampleAgent(DemoClock())
        setContent {
            val scope = rememberCoroutineScope()
            val runner = rememberRunner(scope)
            val state = remember { closing(EditorState(agent, TestPlatform.builtinSources, null)) }
            TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner, LocalPlatformWindowInsets provides phone) {
                MaterialTheme { CardEditor(state, TestPlatform, onBack = {}) }
            }
        }
        mainClock.advanceTimeBy(HOVER_MS)
    }

    @Test
    fun chooseAPackStaysReachableWithTheTilePanelOpen() = withOpenPanel {
        val button = packsBounds()
        assertTrue(button.top > handleTop() && button.bottom < PHONE_HEIGHT, "the button is at $button, the panel starts at ${handleTop()}")
        onNodeWithText(packsLabel).performClick()
        assertEquals(1, packsOpened)
    }

    @Test
    fun holdingChooseAPackKeepsThePanelInPlaceWhileOtherPacksArePreviewed() = withOpenPanel { state ->
        val layout = state.ui.layout
        val before = handleTop()
        val button = packsBounds()
        val cards = mutableSetOf<Int>()
        onRoot().performTouchInput { down(button.center) }
        mainClock.advanceTimeBy(LONG_PRESS_MS)
        for (x in listOf(0.1f, 0.4f, 0.7f, 0.95f)) {
            onRoot().performTouchInput { moveTo(Offset(PHONE_WIDTH * x, button.center.y)) }
            repeat(HOLD_FRAMES) {
                mainClock.advanceTimeByFrame()
                assertEquals(before, handleTop(), 1f, "the panel moved during the hold at $x of the width")
            }
            val pixels = onRoot().captureToImage().toPixelMap()
            cards += pixels.buffer.copyOf(pixels.width * (button.top - PILL_PX).toInt()).contentHashCode()
        }
        assertTrue(cards.size > 1, "the hold previewed no other pack")
        onRoot().performTouchInput {
            moveTo(button.center - Offset(0f, CANCEL_PX))
            up()
        }
        mainClock.advanceTimeBy(HOVER_MS)
        assertEquals(layout, state.ui.layout, "a cancelled hold changed the card")
        assertEquals(before, handleTop(), 1f, "a cancelled hold moved the panel")
    }

    @Test
    fun aVerticalDragFromChooseAPackMovesThePanel() = withOpenPanel {
        val before = handleTop()
        val from = packsBounds().center
        onRoot().performTouchInput { swipe(from, from + Offset(0f, DRAG_PX), durationMillis = DRAG_MS) }
        mainClock.advanceTimeBy(HOVER_MS)
        assertTrue(handleTop() > before + 1f, "the panel stayed at $before")
        assertTrue(packsBounds().bottom <= PHONE_HEIGHT)
        assertEquals(0, packsOpened, "the drag pressed the button")
    }

    @Test
    fun twitchyTouchesOnChooseAPackLeaveTheButtonAtRestInsideTheWindow() = withOpenPanel {
        val random = Random(twitchySeed(TWITCHY_SEED))
        repeat(twitchyTouches(TWITCHY_TOUCHES)) { index ->
            val press = if (random.nextBoolean()) LONG_PRESS_MS else 0L
            val touch = twitch(onRoot(), random, TWITCHY_REACH, origin = packsBounds(), press = press)
            mainClock.advanceTimeBy(HOVER_MS)
            val rest = packsBounds()
            assertTrue(rest.top >= 0f && rest.bottom <= PHONE_HEIGHT, "touch $index ${touch.text}: the button rests at $rest")
            mainClock.advanceTimeBy(HOVER_MS)
            assertEquals(rest, packsBounds(), "touch $index ${touch.text}: the button still moved after it settled")
        }
    }

    @Test
    fun aTileFieldKeepsFocusAndStaysInSightWhenTheKeyboardOpens() = withOpenPanel("6,240", TALL_PHONE) {
        val field = onNode(hasSetTextAction())
        field.performClick()
        mainClock.advanceTimeByFrame()
        field.assertIsFocused()
        repeat(KEYBOARD_FRAMES) {
            keyboard += KEYBOARD_STEP
            mainClock.advanceTimeByFrame()
        }
        mainClock.advanceTimeBy(HOVER_MS)
        field.assertIsFocused()
        val shown = field.fetchSemanticsNode()
        assertEquals(shown.size.height.toFloat(), shown.boundsInRoot.height, 1f, "the keyboard hides a part of the field")
    }

    @Test
    fun aStretchedTileOffersAnUndoButtonBesideThePacksPill() = withOpenPanel { state ->
        val before = state.ui.layout
        stretchBattery()
        assertNotEquals(before, state.ui.layout, "the tile did not change its size")
        val undo = undoBesidePacks()
        undo.performClick()
        mainClock.advanceTimeBy(HOVER_MS)
        assertEquals(before, state.ui.layout)
        undo.assertDoesNotExist()
    }

    @Test
    fun theUndoButtonKeepsItsOwnRoomBesideThePacksButtonOnceThePanelIsClosed() = withOpenPanel { state ->
        val before = state.ui.layout
        stretchBattery()
        val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        repeat(2) {
            onRoot().performTouchInput { click(handle) }
            mainClock.advanceTimeBy(HOVER_MS)
        }
        val undo = undoBesidePacks()
        val beside = packsBounds()
        undo.performClick()
        mainClock.advanceTimeBy(HOVER_MS)
        assertEquals(before, state.ui.layout)
        assertTrue(packsBounds().right > beside.right, "the packs button did not take its width back from $beside")
    }

    @Test
    fun aRepeatedTapOnUndoDoesNotDropTheCardOfTheRoomThroughUseMainCardComingBackUnderIt() = withOpenPanel { state ->
        state.select(EditorScope.Room(Sample.weekend))
        mainClock.advanceTimeBy(HOVER_MS)
        onAllNodesWithText("81%", substring = true).onFirst().performClick()
        mainClock.advanceTimeBy(HOVER_MS)
        stretchBattery()
        val handle = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
        repeat(2) {
            onRoot().performTouchInput { click(handle) }
            mainClock.advanceTimeBy(HOVER_MS)
        }
        val undo = undoBesidePacks().fetchSemanticsNode().boundsInRoot.center
        repeat(REPEATED_TAPS) {
            onRoot().performTouchInput { click(undo) }
            mainClock.advanceTimeBy(REPEATED_TAP_MS)
        }
        mainClock.advanceTimeBy(HOVER_MS)
        val main = onNodeWithText(useMainLabel).fetchSemanticsNode().boundsInRoot
        assertTrue(undo in main, "Use main card at $main did not come back under the tap at $undo")
    }

    private fun ComposeUiTest.undoBesidePacks() = onNodeWithContentDescription("Undo").also {
        val undo = it.fetchSemanticsNode().boundsInRoot
        val packs = packsBounds()
        assertTrue(undo.left >= packs.right, "the undo button $undo lies on the packs button $packs")
        assertTrue(abs(undo.center.y - packs.center.y) < 1f, "the undo button $undo is off the row of $packs")
    }

    private fun ComposeUiTest.stretchBattery() {
        val tile = onAllNodes(hasTestTag(GRID_TILE_TAG) and hasAnyDescendant(hasText("81%", substring = true)), useUnmergedTree = true)
            .onFirst().fetchSemanticsNode().boundsInRoot
        onRoot().performTouchInput { swipe(tile.centerRight, tile.centerRight + Offset(tile.height, 0f), durationMillis = DRAG_MS) }
        mainClock.advanceTimeBy(HOVER_MS)
    }

    private fun ComposeUiTest.packsBounds() = onNodeWithText(packsLabel).fetchSemanticsNode().boundsInRoot

    private fun ComposeUiTest.handleTop() = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top

    private fun withOpenPanel(tile: String = "81%", height: Int = PHONE_HEIGHT, check: ComposeUiTest.(EditorState) -> Unit) =
        runDesktopOnMainClock(PHONE_WIDTH, height) {
            mainClock.autoAdvance = false
            lateinit var state: EditorState
            val agent = SampleAgent(DemoClock())
            setContent {
                val runner = rememberRunner(rememberCoroutineScope())
                state = remember { closing(EditorState(agent, listOf("battery", "cpu"), null)) }
                TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                    MaterialTheme {
                        Box(Modifier.padding(bottom = keyboard)) { CardEditor(state, TestPlatform, onBack = {}, onPacks = { packsOpened++ }) }
                    }
                }
            }
            mainClock.advanceTimeBy(HOVER_MS)
            val rest = packsBounds()
            onAllNodesWithText(tile, substring = true).onFirst().performClick()
            mainClock.advanceTimeBy(HOVER_MS)
            assertTrue(packsBounds().top < rest.top, "the panel did not open")
            check(state)
        }

    private companion object {
        const val SWITCH_FRAMES = 40
        const val REPEATED_TAPS = 3
        const val REPEATED_TAP_MS = 150L
        const val TALL_PHONE = 890
        const val KEYBOARD_FRAMES = 20
        val KEYBOARD_STEP = 16.dp
        const val MAX_FRAME_STEP = 60f
        const val HOLD_FRAMES = 30
        const val PILL_PX = 40f
        const val CANCEL_PX = 200f
        const val DRAG_PX = 120f
        const val DRAG_MS = 300L
        const val TWITCHY_SEED = 20261222
        const val TWITCHY_TOUCHES = 40
        const val TWITCHY_REACH = 0.6f
    }
}
private const val STATUS_BAR = 64
private const val CELL_INSET = 20f
private const val FRAMES = 60
