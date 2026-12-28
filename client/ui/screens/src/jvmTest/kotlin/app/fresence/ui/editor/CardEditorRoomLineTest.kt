@file:OptIn(ExperimentalTestApi::class)

package app.fresence.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.AccountContent
import app.fresence.model.Agent
import app.fresence.model.RoomName
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.closing
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.onboarding.sample.SampleAvatar
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.avatar_title
import app.fresence.ui.resources.card_editor_scope_own_state
import app.fresence.ui.resources.card_editor_use_main
import app.fresence.ui.resources.devices_scope_all
import app.fresence.ui.resources.home_default_room
import app.fresence.ui.resources.packs_open
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.assertTextsLaidOut
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import okio.ByteString
import org.jetbrains.compose.resources.getString
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

private const val NARROW_WIDTH = 360
private const val LARGE_FONT_SCALE = 1.5f
private const val LARGEST_FONT_SCALE = 2f
private const val PILL_LABEL_SCALE = 12f / 14f
private const val ANIMATION_FRAMES = 120
private const val MAX_PACK_STEP_PX = 2f
private val SWITCH_WIDTHS = listOf(320, 360, 411)
private const val SWITCH_FRAMES = 45
private const val MAX_SWITCH_STEP_PX = 16f
private const val LONG_NAME = 30

class CardEditorRoomLineTest : MainClockTest() {
    private fun unnamedRooms(sample: SampleAgent) = sample.model.value.let { m -> m.copy(rooms = m.rooms.map { it.copy(name = RoomName("")) }) }

    private fun inRoom(
        unnamed: Boolean = false,
        width: Int = PHONE_WIDTH,
        fontScale: Float = 1f,
        open: () -> Boolean = { true },
        sample: SampleAgent = SampleAgent(DemoClock()),
        check: androidx.compose.ui.test.ComposeUiTest.(EditorState) -> Unit,
    ) {
        val agent: Agent = if (!unnamed) {
            sample
        } else {
            object : Agent by sample {
                override val model = MutableStateFlow(unnamedRooms(sample))

                override suspend fun editAccount(basedOn: AccountContent?, edit: (AccountContent) -> AccountContent) {
                    sample.editAccount(basedOn, edit)
                    model.value = unnamedRooms(sample)
                }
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
    fun theAvatarButtonKeepsItsPictureInsteadOfALetterWhileItLeavesForAllRooms() {
        val label = runBlocking { getString(Res.string.avatar_title) }
        val sample = SampleAgent(DemoClock())
        runBlocking {
            sample.setAvatar(null, ByteString.EMPTY)
            sample.setAvatar(Sample.friends, SampleAvatar)
        }
        inRoom(sample = sample) { state ->
            fun buttons() = onAllNodes(hasContentDescription(label)).fetchSemanticsNodes().size
            fun letters() = onAllNodes(
                SemanticsMatcher.keyIsDefined(SemanticsProperties.Text) and hasAnyAncestor(hasContentDescription(label)),
                useUnmergedTree = true,
            ).fetchSemanticsNodes().size
            assertEquals(1, buttons())
            assertEquals(0, letters(), "the room has a picture")

            mainClock.autoAdvance = false
            state.select(EditorScope.Main)
            var leaving = 0
            repeat(ANIMATION_FRAMES) {
                mainClock.advanceTimeByFrame()
                leaving += buttons()
                assertEquals(0, letters(), "a letter replaced the picture of the leaving button, frame $it")
            }
            assertTrue(leaving > 0, "the button leaves over several frames")
            assertEquals(0, buttons(), "the button is gone in All rooms")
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

    @Test
    fun theRoomSwitchStaysInOneRowWhenTheAvatarButtonTakesItsWidth() {
        val main = runBlocking { getString(Res.string.devices_scope_all) }
        val sample = SampleAgent(DemoClock())
        val agent = object : Agent by sample {
            override val model = MutableStateFlow(sample.model.value)
        }
        var width by mutableStateOf(SWITCH_WIDTHS.last())
        var fontScale by mutableFloatStateOf(1f)
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT, testTimeout = 3.minutes) {
            lateinit var state: EditorState
            setContent {
                val runner = rememberRunner(rememberCoroutineScope())
                state = remember { closing(EditorState(agent, listOf("battery", "cpu"), Sample.friends)) }
                TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                    CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                        MaterialTheme {
                            Box(Modifier.width(width.dp)) { CardEditor(state, TestPlatform, onBack = {}) }
                        }
                    }
                }
            }
            waitForIdle()
            state.editBy { it.copy(row = it.row.drop(1)) }
            waitForIdle()
            assertTrue(sample.model.value.me!!.content.room_cards.isNotEmpty(), "the room has its own card")
            val broken = mutableListOf<String>()
            for (name in listOf("Fresence forever", "Friends of the very long and narrow lane", "A")) {
                agent.model.value = sample.model.value.let { m -> m.copy(rooms = m.rooms.map { it.copy(name = RoomName(name)) }) }
                for (scale in listOf(1f, LARGEST_FONT_SCALE)) {
                    for (dp in SWITCH_WIDTHS) {
                        mainClock.autoAdvance = true
                        width = dp
                        fontScale = scale
                        state.select(EditorScope.Room(Sample.friends))
                        waitForIdle()
                        state.select(EditorScope.Main)
                        waitForIdle()
                        val case = "$dp dp, font $scale, '$name'"
                        val rest = switchFrame(main, name)
                        if (rest.main.top != rest.room.top) broken += "$case: two rows in All rooms"
                        mainClock.autoAdvance = false
                        for (scope in listOf(EditorScope.Room(Sample.friends), EditorScope.Main)) {
                            state.select(scope)
                            var last = switchFrame(main, name)
                            for (frame in 1..SWITCH_FRAMES) {
                                mainClock.advanceTimeByFrame()
                                val now = switchFrame(main, name)
                                val oneRow = now.main.top == rest.main.top && now.room.top == rest.main.top
                                if (!oneRow) broken += "$case: cells left the row, frame $frame to $scope"
                                if (now.tileTop != rest.tileTop) broken += "$case: the card moved ${now.tileTop - rest.tileTop} px, frame $frame to $scope"
                                val step = maxOf(abs(now.room.right - last.room.right), abs(now.room.left - last.room.left))
                                if (step > MAX_SWITCH_STEP_PX) broken += "$case: the switch jumped $step px, frame $frame to $scope"
                                last = now
                            }
                            if (scope is EditorScope.Room) {
                                val whole = scale == 1f || dp == SWITCH_WIDTHS.last()
                                if (whole && cut(main)) broken += "$case: All rooms is cut"
                                if (name == "Fresence forever" && scale == 1f && dp == SWITCH_WIDTHS.last() && cut(name)) {
                                    broken += "$case: the room name is cut"
                                }
                                val ends = textLayout(labelNode(name)).layoutInput.overflow
                                if (name.length > LONG_NAME && !(cut(name) && ends == TextOverflow.Ellipsis)) {
                                    broken += "$case: the long room name does not end in an ellipsis"
                                }
                                val dot = last.room.right - (OwnCardDotInset + OwnCardDotRadius).value * density.density
                                val label = labelNode(name).boundsInRoot
                                if (label.right > dot) broken += "$case: the dot covers the label by ${label.right - dot} px"
                            }
                        }
                    }
                }
            }
            assertTrue(broken.isEmpty(), "${broken.size} problems, first of each case: ${broken.distinctBy { it.substringBefore(':') }}")
        }
    }

    private data class SwitchFrame(val main: Rect, val room: Rect, val tileTop: Float)

    private fun ComposeUiTest.switchFrame(main: String, room: String): SwitchFrame {
        fun cell(label: String) = onNode(hasText(label) and isSelectable()).fetchSemanticsNode().boundsInRoot
        return SwitchFrame(cell(main), cell(room), onAllNodesWithTag(GRID_TILE_TAG).onFirst().fetchSemanticsNode().boundsInRoot.top)
    }

    private fun ComposeUiTest.labelNode(text: String) = onNode(hasText(text) and hasAnyAncestor(isSelectable()), useUnmergedTree = true).fetchSemanticsNode()

    private fun ComposeUiTest.textLayout(node: SemanticsNode): TextLayoutResult {
        val layouts = mutableListOf<TextLayoutResult>()
        node.config[SemanticsActions.GetTextLayoutResult].action?.invoke(layouts)
        return layouts.single()
    }

    private fun ComposeUiTest.cut(text: String): Boolean {
        val node = labelNode(text)
        return textLayout(node).multiParagraph.intrinsics.maxIntrinsicWidth > node.size.width + 0.5f
    }

    private fun hasOwnCard(label: String) = SemanticsMatcher.expectValue(SemanticsProperties.StateDescription, label)

    private fun androidx.compose.ui.test.ComposeUiTest.packsTop(): Float = onNodeWithText(fallbackPacks()).fetchSemanticsNode().boundsInRoot.top

    private fun fallbackPacks(): String = runBlocking { getString(Res.string.packs_open) }
}
