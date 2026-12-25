@file:OptIn(ExperimentalTestApi::class)

package app.fresence.ui.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.unit.Density
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.RoomName
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.closing
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.card_editor_scope_own_state
import app.fresence.ui.resources.card_editor_use_main
import app.fresence.ui.resources.home_default_room
import app.fresence.ui.resources.packs_open
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.assertTextsLaidOut
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val NARROW_WIDTH = 360
private const val LARGE_FONT_SCALE = 1.5f
private const val LARGEST_FONT_SCALE = 2f
private const val PILL_LABEL_SCALE = 12f / 14f
private const val ANIMATION_FRAMES = 120
private const val MAX_PACK_STEP_PX = 2f

class CardEditorRoomLineTest : MainClockTest() {
    private fun inRoom(
        unnamed: Boolean = false,
        width: Int = PHONE_WIDTH,
        fontScale: Float = 1f,
        open: () -> Boolean = { true },
        check: androidx.compose.ui.test.ComposeUiTest.(EditorState) -> Unit,
    ) {
        val sample = SampleAgent(DemoClock())
        val agent: Agent = if (!unnamed) {
            sample
        } else {
            object : Agent by sample {
                override val model = MutableStateFlow(sample.model.value.let { m -> m.copy(rooms = m.rooms.map { it.copy(name = RoomName("")) }) })
            }
        }
        runDesktopOnMainClock(width, PHONE_HEIGHT) {
            lateinit var state: EditorState
            setContent {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                state = remember { closing(EditorState(agent, listOf("battery", "cpu"), Sample.friends)) }
                TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        MaterialTheme {
                            if (open()) CardEditor(state, TestPlatform, onBack = {})
                            NoticeHost(LocalRunner.current.notices)
                        }
                    }
                }
            }
            waitForIdle()
            check(state)
        }
    }

    @Test
    fun aRoomWithoutANameStillLabelsItsChipInTheEditorHeader() {
        val fallback = runBlocking { getString(Res.string.home_default_room) }
        inRoom(unnamed = true) {
            onNodeWithText(fallback).assertExists()
        }
    }

    @Test
    fun theSetAppliedNoticeNamesAnUnnamedRoomWithTheFallbackLabel() {
        val fallback = runBlocking { getString(Res.string.home_default_room) }
        inRoom(unnamed = true) { state ->
            waitUntil("the sets load", UI_WAIT_MS) { state.sets.isNotEmpty() }
            mainClock.autoAdvance = false
            state.applySet(state.sets.first().id)
            waitUntil("the set notice names the room as $fallback", UI_WAIT_MS) {
                mainClock.advanceTimeByFrame()
                onAllNodesWithText("$fallback now uses", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
        }
    }

    @Test
    fun aRoomOwnCardMovesNothingAboveTheGridAndOffersUseMainCardNextToChooseAPack() {
        val useMain = runBlocking { getString(Res.string.card_editor_use_main) }
        val ownCard = runBlocking { getString(Res.string.card_editor_scope_own_state) }
        inRoom { state ->
            val packs = packsTop()
            state.select(EditorScope.Main)
            waitForIdle()
            assertEquals(packsTop(), packs, "the room scope starts the grid where All rooms does")

            state.select(EditorScope.Room(Sample.friends))
            waitForIdle()
            assertTrue(onAllNodesWithText(useMain).fetchSemanticsNodes().isEmpty(), "a room on the main card has nothing to reset")
            assertTrue(onAllNodes(hasOwnCard(ownCard)).fetchSemanticsNodes().isEmpty())

            state.editBy { it.copy(row = it.row.drop(1)) }
            waitUntil("the use main button shows", UI_WAIT_MS) { onAllNodesWithText(useMain).fetchSemanticsNodes().isNotEmpty() }
            mainClock.advanceTimeBy(1000)
            assertEquals(packs, packsTop(), "the grid and the pack button stay where they were")
            val button = onNodeWithText(useMain).fetchSemanticsNode().boundsInRoot
            val pack = onNodeWithText(fallbackPacks()).fetchSemanticsNode().boundsInRoot
            assertTrue(button.left >= pack.right && button.top < pack.bottom && button.bottom > pack.top, "the button sits right of Choose a pack")
            onAllNodes(hasOwnCard(ownCard)).assertCountEquals(1)

            onNodeWithText(useMain).performClick()
            waitUntil("the room is back on the main card", UI_WAIT_MS) { state.ui.line == ScopeLine.RoomOnMain }
            mainClock.advanceTimeBy(1000)
            assertTrue(onAllNodesWithText(useMain).fetchSemanticsNodes().isEmpty())
            assertTrue(onAllNodes(hasOwnCard(ownCard)).fetchSemanticsNodes().isEmpty())
        }
    }

    @Test
    fun anOwnCardRoomOpensWithTheSheetButtonsInPlaceInsteadOfSlidingThemIn() {
        val useMain = runBlocking { getString(Res.string.card_editor_use_main) }
        var open by mutableStateOf(true)
        inRoom(width = NARROW_WIDTH, fontScale = LARGE_FONT_SCALE, open = { open }) { state ->
            state.select(EditorScope.Room(Sample.friends))
            waitForIdle()
            state.editBy { it.copy(row = it.row.drop(1)) }
            waitUntil("the use main button shows", UI_WAIT_MS) { onAllNodesWithText(useMain).fetchSemanticsNodes().isNotEmpty() }
            open = false
            waitForIdle()

            mainClock.autoAdvance = false
            open = true
            val sheetTops = mutableListOf<Float>()
            val frames = (1..ANIMATION_FRAMES).mapNotNull {
                mainClock.advanceTimeByFrame()
                onAllNodesWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNodes().singleOrNull()
                    ?.let { sheetTops += it.boundsInRoot.top }
                val pack = onAllNodesWithText(fallbackPacks()).fetchSemanticsNodes().singleOrNull()
                val main = onAllNodesWithText(useMain).fetchSemanticsNodes().singleOrNull()?.takeIf { it.layoutInfo.isPlaced }
                if (pack == null) {
                    assertTrue(main == null, "Use main card shows before Choose a pack")
                    return@mapNotNull null
                }
                pack.boundsInRoot to main?.boundsInRoot
            }
            assertTrue(frames.isNotEmpty(), "the pack button shows")
            assertEquals(1, sheetTops.distinct().size, "the sheet moved while the editor opened: $sheetTops")
            assertEquals(1, frames.distinct().size, "the sheet buttons changed while the editor opened: ${frames.distinct()}")
            val (pack, main) = frames.first()
            assertTrue(main != null && main.top >= pack.bottom, "Use main card is there under Choose a pack: $pack $main")
        }
    }

    @Test
    fun useMainCardAndChooseAPackAreNotCutAtALargeFontScaleAndWrapToTwoLines() {
        val useMain = runBlocking { getString(Res.string.card_editor_use_main) }
        inRoom(width = NARROW_WIDTH, fontScale = LARGE_FONT_SCALE) { state ->
            state.editBy { it.copy(row = it.row.drop(1)) }
            waitUntil("the use main button shows", UI_WAIT_MS) { onAllNodesWithText(useMain).fetchSemanticsNodes().isNotEmpty() }
            mainClock.advanceTimeBy(1000)
            assertTextsLaidOut(hasText(useMain) or hasText(fallbackPacks()))
            val button = onNodeWithText(useMain).fetchSemanticsNode().boundsInRoot
            val pack = onNodeWithText(fallbackPacks()).fetchSemanticsNode().boundsInRoot
            assertTrue(button.top >= pack.bottom, "the second button wraps under the first when both do not fit")
        }
    }

    @Test
    fun chooseAPackStaysPutWhileUseMainCardWrapsInAndOutAtALargeFontScale() {
        val useMain = runBlocking { getString(Res.string.card_editor_use_main) }
        inRoom(width = NARROW_WIDTH, fontScale = LARGE_FONT_SCALE) { state ->
            mainClock.autoAdvance = false
            fun packLeft() = onNodeWithText(fallbackPacks()).fetchSemanticsNode().boundsInRoot.left
            val rest = packLeft()
            val lefts = mutableListOf(rest)
            repeat(ANIMATION_FRAMES) {
                if (it == 0) state.editBy { c -> c.copy(row = c.row.drop(1)) }
                mainClock.advanceTimeByFrame()
                lefts += packLeft()
            }
            assertTrue(onAllNodesWithText(useMain).fetchSemanticsNodes().isNotEmpty())
            repeat(ANIMATION_FRAMES) {
                if (it == 0) state.useMainCard()
                mainClock.advanceTimeByFrame()
                lefts += packLeft()
            }
            assertTrue(onAllNodesWithText(useMain).fetchSemanticsNodes().isEmpty())
            val jump = lefts.zipWithNext { a, b -> kotlin.math.abs(a - b) }.max()
            assertTrue(jump <= MAX_PACK_STEP_PX, "Choose a pack moved $jump px in one frame, positions ${lefts.distinct()}")
        }
    }

    @Test
    fun chooseAPackIsNotCutInThePillAboveAnOpenTilePanelAtTheLargestFontScale() {
        inRoom(width = NARROW_WIDTH, fontScale = LARGEST_FONT_SCALE) {
            fun label() = onNodeWithText(fallbackPacks(), useUnmergedTree = true).fetchSemanticsNode()
            onAllNodesWithTag(GRID_TILE_TAG).onFirst().performClick()
            waitForIdle()
            val drawnHeight = label().size.height * PILL_LABEL_SCALE
            assertTrue(label().boundsInRoot.width < label().size.width, "the button is a pill")
            assertTrue(label().boundsInRoot.height >= drawnHeight - 1, "the pill shows ${label().boundsInRoot.height} px of a $drawnHeight px label")
        }
    }

    private fun hasOwnCard(label: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, label)

    private fun androidx.compose.ui.test.ComposeUiTest.packsTop(): Float = onNodeWithText(fallbackPacks()).fetchSemanticsNode().boundsInRoot.top

    private fun fallbackPacks(): String = runBlocking { getString(Res.string.packs_open) }
}
