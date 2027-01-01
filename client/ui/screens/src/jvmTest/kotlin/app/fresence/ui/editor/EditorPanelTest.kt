package app.fresence.ui.editor

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.platform.NativeClipboard
import androidx.compose.ui.platform.WindowInfo
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotSelected
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performImeAction
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import androidx.compose.ui.test.swipeDown
import androidx.compose.ui.test.swipeUp
import androidx.compose.ui.test.withKeyDown
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.fresence.card.geometry.GridKind
import app.fresence.demo.DEMO_START
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.CustomTiles
import app.fresence.model.scene.CustomTilesView
import app.fresence.model.scene.TileAgentHost
import app.fresence.model.scene.TileAgentModel
import app.fresence.model.scene.TileAgentModels
import app.fresence.model.scene.TileAgentProgram
import app.fresence.model.scene.TileAgentState
import app.fresence.model.scene.TileLook
import app.fresence.model.scene.TileRun
import app.fresence.model.scene.TileSetup
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileWishView
import app.fresence.model.scene.UnnamedRequest
import app.fresence.model.tiles.TileJournal
import app.fresence.protocol.SAVED_CARDS_MAX
import app.fresence.ui.app.AppState
import app.fresence.ui.app.BarePlatform
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TestShell
import app.fresence.ui.app.closing
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.editor.sets.PanelSets
import app.fresence.ui.editor.sets.SetsState
import app.fresence.ui.editor.shell.ASK_FIELD_TAG
import app.fresence.ui.editor.shell.ASK_SUBJECT_TAG
import app.fresence.ui.editor.shell.QUESTION_DOTS_TAG
import app.fresence.ui.editor.shell.questionOptionTag
import app.fresence.ui.factory.ASK_MENU_TAG
import app.fresence.ui.factory.AskState
import app.fresence.ui.factory.KeptPictures
import app.fresence.ui.factory.Pictured
import app.fresence.ui.factory.Records
import app.fresence.ui.factory.glass
import app.fresence.ui.factory.tileVersionTag
import app.fresence.ui.journal.JOURNAL_ENTRY_TAG
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.ClipMaker
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.platform.MediaPicker
import app.fresence.ui.platform.TakenMedia
import app.fresence.ui.platform.VideoFile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.card_editor_use_main
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.captureToImage
import app.fresence.uikit.clipEntryOf
import app.fresence.uikit.popProblem
import app.fresence.uikit.retreatProblem
import fresence.content.v1.Card
import fresence.content.v1.CardPlan
import fresence.content.v1.ElementRef
import fresence.content.v1.Layout
import fresence.content.v1.MeasureTile
import fresence.content.v1.SavedCard
import fresence.content.v1.SceneTile
import fresence.content.v1.TextTile
import fresence.content.v1.WishAnswer
import fresence.content.v1.WishOption
import fresence.content.v1.WishQuestion
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.jetbrains.compose.resources.getString
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val QUICK_SLIDE_SHARE = 0.8f
private const val QUICK_STEP_SHARE = 0.3f
private const val QUICK_LEAVE_DP = 120
private const val SWAP_FRAMES = 60
private const val PANE_WIDTH = 1200
private const val PANE_HEIGHT = 800
private const val LOW_PANE_HEIGHT = 420
private const val OVER_THE_LIMIT = "huge"
private const val NARROW_WIDTH = 600
private const val SWIPE = 30f
private const val SWIPE_MS = 100L
private const val MID_RETURN_MS = 48L
private const val NOTE = "Back at six"
private const val LINK = "https://example.com/cat.png"
private const val SHARE_LINK = "https://photos.app.goo.gl/UbRo2PEzKSsNgxVw5"
private const val SHARED_PICTURE = "https://lh3.googleusercontent.com/pw/AP1Gcz=w1080"

private const val SETTLE_MS = 2_000L
private const val HELD_MS = 600L
private const val MENU_FRAME_MS = 16L
private const val MENU_FRAMES = 45
private const val MENU_STEP_SHARE = 0.2f
private const val HALF_WAY_MS = 96L
private const val CLOSING_FRAMES = 3
private const val MADE = "made"
private const val WISH = "a cup of tea"
private const val MADE_NOTE = "Made by the agent"
private const val NOTE_ID = "note"

private val askLine = hasTestTag(ASK_FIELD_TAG)
private val inAskLine = hasAnyAncestor(askLine)
private val askField = hasSetTextAction() and inAskLine
private val stopAsked = hasContentDescription("Stop") and inAskLine
private val setsButton = hasContentDescription("Choose a pack") and inAskLine

private class MenuAgents : TileAgentHost {
    private var picked = "codex"
    override val state = MutableStateFlow<TileAgentState>(TileAgentState.Off)
    override val run = MutableStateFlow<TileRun?>(null)

    override suspend fun connect() = Unit

    override suspend fun disconnect() = Unit

    override suspend fun agents() = listOf("opencode" to "OpenCode", "codex" to "Codex", "claude" to "Claude Code")
        .map { (id, name) -> TileAgentProgram(id, name, starts = true, picked = id == picked) }

    override suspend fun models(agent: String): TileAgentModels {
        val names = when (agent) {
            "codex" -> listOf("GPT-6.3-Astra", "GPT-6.2-Sol", "GPT-6.1 Terra", "GPT-6-Luna", "GPT-5.9", "GPT-5.8", "GPT-5.7")
            "claude" -> listOf("Opus", "Sonnet", "Haiku")
            else -> return TileAgentModels()
        }
        return TileAgentModels(names.map { TileAgentModel(it, it, listOf("low", "high"), more = "GPT-5" in it) }, names[1], "high")
    }

    override suspend fun pick(agent: String, model: String?, effort: String?) {
        picked = agent
    }

    override suspend fun start(tile: String, agent: String) = false

    override suspend fun stop() = Unit

    override fun said() = ""
}

private class MadeCards(made: CustomCard, others: List<CustomCard>, private val account: Agent) : CustomCards by CustomCards.None {
    override val cards = MutableStateFlow(others + made)
    val planWords = mutableListOf<String>()

    override suspend fun drawPlan(card: String, struck: Set<String>, words: String) {
        planWords += words
    }

    override suspend fun removeCard(card: String) {
        account.editAccount(null) { it.copy(saved_cards = it.saved_cards - card) }
        cards.value = cards.value.filter { it.id != card }
    }
}

private class TextClipboard(private val text: String) : Clipboard {
    override val nativeClipboard: NativeClipboard get() = error("not used")

    override suspend fun getClipEntry() = clipEntryOf(text)

    override suspend fun setClipEntry(clipEntry: ClipEntry?) = error("not used")
}

private class PastingPicker : MediaPicker {
    var holds: TakenMedia? = null
    var claims = 0
    var releases = 0
    override val takesDrops = false
    override val taken = emptyFlow<TakenMedia>()
    override val recovered = emptyFlow<TakenMedia>()

    override suspend fun pick(): TakenMedia? = null

    override suspend fun readPicture(path: String, atMost: Int) = path.encodeToByteArray().takeIf { path != OVER_THE_LIMIT }

    override fun paste(into: (TakenMedia) -> Unit) = holds?.also(into) != null

    override fun claim(field: (TakenMedia) -> Unit): () -> Unit {
        claims++
        return { releases++ }
    }
}

private object FilePlatform : BarePlatform() {
    override val clipMaker = object : ClipMaker {
        override suspend fun open(file: String): VideoFile? = null

        override suspend fun <T> make(video: VideoFile, cut: ClipCut, progress: (Float) -> Unit, use: suspend (clip: String) -> T): T = error("not used")

        override fun frames(file: String, times: List<Duration>, side: Int): Flow<ImageBitmap?> = emptyFlow()
    }
}

private class SizedWindow(width: Int, private val height: Int) : WindowInfo {
    var width by mutableIntStateOf(width)
    override val isWindowFocused = true
    override val containerSize get() = IntSize(width, height)
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.showEditorOfTheShell(agent: Agent, width: Int, height: Int = PANE_HEIGHT, picker: MediaPicker? = null): SizedWindow {
    val window = SizedWindow(width, height)
    val computer = object : BarePlatform() {
        override val hasHover = true
        override val mediaPicker = picker
    }
    val editCards = flowOf(Unit)
    setContent {
        val actions = rememberCoroutineScope()
        val state = remember { AppState(agent, "0.9.0", actions) {} }
        CompositionLocalProvider(LocalWindowInfo provides window) {
            TestShell(state, computer, actions, computer = true, modifier = Modifier.width(window.width.dp), editCards = editCards)
        }
    }
    waitForIdle()
    return window
}

private fun sampleWithNote(agent: SampleAgent): SampleAgent {
    val note = WireWidget(id = NOTE_ID, text = TextTile(text = NOTE)).at(col = 0, row = 0)
    runBlocking { agent.setLayout(row = emptyList(), detail = listOf(note, Clock1.at(col = 0, row = 1))) }
    return agent
}

private fun sampleWithCup(agent: SampleAgent): SampleAgent {
    runBlocking {
        val ref = agent.customTiles.placeTile(TileLook("coffee", null, TileSize(2, 2), null, TileSetup()), approvedLines = emptyList())
        val cup = WireWidget(id = "cup", scene = SceneTile(ref = ref)).at(col = 0, row = 0, cols = 2, rows = 2)
        agent.setLayout(row = emptyList(), detail = listOf(cup))
    }
    return agent
}

private class WithJournal(sample: SampleAgent, override val tileJournal: TileJournal) : Agent by sample

private fun tile(id: String) = SemanticsMatcher.expectValue(RememberedTileId, id)

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.settle() {
    mainClock.advanceTimeBy(SETTLE_MS)
    waitForIdle()
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.tapTile(id: String) {
    onNode(tile(id), useUnmergedTree = true).performTouchInput { click() }
    settle()
}

@OptIn(ExperimentalTestApi::class)
private fun ComposeUiTest.write(words: String) {
    onNode(askField).performClick()
    onNode(askField).performTextInput(words)
    settle()
}

@OptIn(ExperimentalTestApi::class)
private fun inNarrowWindow(agent: Agent, height: Int = PANE_HEIGHT, picker: MediaPicker? = null, test: ComposeUiTest.() -> Unit) =
    runDesktopOnMainClock(NARROW_WIDTH, height) {
        showEditorOfTheShell(agent, NARROW_WIDTH, height, picker)
        settle()
        test()
    }

@OptIn(ExperimentalTestApi::class)
class EditorPanelTest : MainClockTest() {
    @Test
    fun aNarrowComputerWindowWithoutAnAgentShowsTheCardAndNoAskField() {
        val agent = SampleAgent(DemoClock(), servesAgent = false)
        runDesktopOnMainClock(NARROW_WIDTH, PANE_HEIGHT) {
            showEditorOfTheShell(agent, NARROW_WIDTH)
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
            onNodeWithTag("$GRID_TAG:${GridKind.DETAIL}").assertExists()
            onNodeWithTag(ASK_FIELD_TAG).assertDoesNotExist()
        }
    }

    @Test
    fun aWideWindowWithAPointerAndNoAgentOfItsOwnStillShowsTheAskField() {
        val agent = SampleAgent(DemoClock(), servesAgent = false)
        runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
            showEditorOfTheShell(agent, PANE_WIDTH)
            settle()
            onNodeWithTag(ASK_FIELD_TAG).assertExists()
        }
    }

    @Test
    fun theLineOfANarrowWindowTakesPicturesAndStaysOpenWhileItsButtonsAreHeld() {
        val sample = SampleAgent(DemoClock())
        val picker = PastingPicker()
        val agent = object : Agent by sample {
            override val customTiles = Pictured(sample.customTiles, KeptPictures())
        }
        inNarrowWindow(agent, picker = picker) {
            val inLine = hasAnyAncestor(hasTestTag(ASK_FIELD_TAG))
            val photo = hasContentDescription("Photo for the style", substring = true) and hasClickAction() and inLine
            val removes = hasContentDescription("Remove", substring = true) and hasClickAction() and inLine
            val sets = hasContentDescription("Choose a pack") and inLine
            fun middle(node: SemanticsNodeInteraction) = node.fetchSemanticsNode().boundsInRoot.center.y
            onNode(photo).assertDoesNotExist()
            onNode(sets).assertExists()

            onNode(askField).performClick()
            settle()
            val plate = onNodeWithTag(ASK_FIELD_TAG).fetchSemanticsNode().boundsInRoot
            assertEquals(middle(onNode(hasContentDescription("Send") and inLine)), middle(onNode(photo)), 1f)
            onNode(photo).performMouseInput {
                moveTo(center)
                press()
            }
            mainClock.advanceTimeBy(HELD_MS)
            onNode(photo).assertExists()
            onNode(sets).assertDoesNotExist()
            onNode(photo).performMouseInput { release() }

            onNode(askField).performClick()
            for (picture in listOf("cat", "sky")) {
                picker.holds = TakenMedia.Photo(picture)
                pressCtrlV(onNode(askField))
                settle()
            }
            onAllNodes(removes).assertCountEquals(2)
            assertEquals(plate, onNodeWithTag(ASK_FIELD_TAG).fetchSemanticsNode().boundsInRoot, "pictures change the size of the line")
        }
    }

    @Test
    fun typedWordsInTheAskFieldSurviveTheSheetOpeningOnATileAndClosing() {
        inNarrowWindow(sampleWithNote(SampleAgent(DemoClock()))) {
            write(WISH)
            fun assertStillWritten() = onNode(askField).assertTextContains(WISH)
            val noteText = hasSetTextAction() and hasText(NOTE)
            tapTile(NOTE_ID)
            onNode(noteText).assertExists()
            assertStillWritten()
            repeat(2) {
                onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).performClick()
                settle()
            }
            onNode(noteText).assertDoesNotExist()
            assertStillWritten()
        }
    }

    @Test
    fun undoAndSendBesideTypedWordsEachTakeAClickAtTheirOwnCentre() {
        val agent = sampleWithNote(SampleAgent(DemoClock(), agentScope = CoroutineScope(StandardTestDispatcher())))
        inNarrowWindow(agent) {
            val undo = hasContentDescription("Undo") and hasClickAction()
            val send = hasContentDescription("Send") and inAskLine
            fun clickAtCentreOf(node: SemanticsMatcher) {
                val centre = onNode(node).fetchSemanticsNode().boundsInRoot.center
                onRoot().performTouchInput { click(centre) }
                mainClock.advanceTimeBy(HOVER_MS)
                waitForIdle()
            }
            tapTile(NOTE_ID)
            onRoot().performKeyInput { pressKey(Key.Delete) }
            mainClock.advanceTimeBy(HOVER_MS)
            waitForIdle()
            onNode(tile(NOTE_ID), useUnmergedTree = true).assertDoesNotExist()
            write(WISH)

            clickAtCentreOf(send)
            onNode(stopAsked).assertExists()
            onNode(tile(NOTE_ID), useUnmergedTree = true).assertDoesNotExist()

            clickAtCentreOf(stopAsked)
            onNode(askField).assertTextContains(WISH)
            clickAtCentreOf(undo)
            onNode(tile(NOTE_ID), useUnmergedTree = true).assertExists()
            onNode(askField).assertTextContains(WISH)
            onNode(stopAsked).assertDoesNotExist()
        }
    }

    @Test
    fun aHoldOnTheSetsButtonPicksAQuickSetAndAPressOpensTheSetsPage() {
        val agent = SampleAgent(DemoClock())
        inNarrowWindow(agent) {
            fun saved() = agent.model.value.me?.content
            val before = saved()
            var holdMs = 0L
            onNode(setsButton).performTouchInput {
                holdMs = viewConfiguration.longPressTimeoutMillis
                down(center)
            }
            mainClock.advanceTimeBy(holdMs + HOVER_MS)
            val button = onNode(setsButton, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.center
            onRoot().performTouchInput {
                moveTo(Offset(width - 1f, button.y))
                up()
            }
            settle()
            assertNotEquals(before, saved())
            onNode(askField).assertExists()

            onNode(setsButton).performClick()
            settle()
            onNode(askLine).assertDoesNotExist()
            onNodeWithContentDescription("Friends").assertExists()
        }
    }

    @Test
    fun useMainCardStandsAboveTheAskLineOnlyInARoomWithItsOwnCard() {
        val agent = SampleAgent(DemoClock())
        inNarrowWindow(agent) {
            val useMain = hasText("Use main card")
            fun bounds(node: SemanticsMatcher) = onNode(node).fetchSemanticsNode().boundsInRoot
            fun handleToLine() = bounds(askLine).top - onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.top
            onNode(useMain).assertDoesNotExist()
            val without = handleToLine()

            val rooms = agent.model.value.rooms.map { it.id.bytes.hex() }
            onNodeWithText(agent.model.value.rooms.first().name.value).performClick()
            settle()
            onNode(useMain).assertDoesNotExist()
            assertEquals(without, handleToLine(), "a room without a card of its own takes a row")
            val own = Card(layout = Layout(detail = listOf(Clock1.at(col = 0, row = 0))))
            runBlocking { agent.editAccount(null) { it.copy(room_cards = it.room_cards + rooms.associateWith { own }) } }
            settle()
            val button = bounds(useMain)
            assertTrue(button.bottom <= bounds(askLine).top, "the button $button is not above the line ${bounds(askLine)}")
            assertTrue(handleToLine() >= without + button.height, "the row of the button took no height")

            onNode(useMain).performClick()
            settle()
            onNode(useMain).assertDoesNotExist()
            assertEquals(rooms.size - 1, agent.model.value.me?.content?.room_cards?.size, "the room keeps its own card")
            assertEquals(without, handleToLine())
        }
    }

    @Test
    fun theAskLineStaysWholeAndInPlaceInEveryFrameWhileTheSheetGrowsForIt() {
        val agent = SampleAgent(DemoClock())
        inNarrowWindow(agent) {
            fun line() = onNode(askLine).fetchSemanticsNode()
            fun listTop() = onNode(hasScrollToIndexAction()).fetchSemanticsNode().positionInRoot.y
            fun handleTop() = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
            fun gap() = listTop() - (line().positionInRoot.y + line().size.height)
            fun assertHeldWhile(change: String, grow: () -> Unit) {
                val rest = gap()
                val before = handleTop()
                mainClock.autoAdvance = false
                grow()
                val frames = List(SWAP_FRAMES) {
                    mainClock.advanceTimeByFrame()
                    Triple(line().size.height - line().boundsInRoot.height, gap() - rest, handleTop())
                }
                mainClock.autoAdvance = true
                settle()
                assertTrue(frames.any { it.third != before }, "$change did not raise the sheet")
                val broken = frames.withIndex().filter { it.value.first != 0f || it.value.second != 0f }
                    .map { "frame ${it.index}: cut ${it.value.first}, moved against the list ${it.value.second}" }
                assertEquals(emptyList(), broken, change)
            }
            val rooms = agent.model.value.rooms.map { it.id.bytes.hex() }
            onNodeWithText(agent.model.value.rooms.first().name.value).performClick()
            settle()
            val own = Card(layout = Layout(detail = listOf(Clock1.at(col = 0, row = 0))))
            assertHeldWhile("the row above the line") {
                runBlocking { agent.editAccount(null) { it.copy(room_cards = it.room_cards + rooms.associateWith { own }) } }
            }
            write(WISH)
            assertHeldWhile("a second row of words") { onNode(askField).performTextInput(" $WISH".repeat(4)) }
        }
    }

    @Test
    fun theAskLineKeepsItsPlaceAndHeightWhileTheAgentWorksAndStopGivesTheWordsBack() {
        val agent = SampleAgent(DemoClock(), agentScope = CoroutineScope(StandardTestDispatcher()))
        inNarrowWindow(agent) {
            fun line() = onNode(askLine).fetchSemanticsNode().boundsInRoot
            write(WISH)
            val written = line()
            onNode(askField).performImeAction()
            settle()
            onNode(stopAsked).assertExists()
            onNode(askField).assertDoesNotExist()
            assertEquals(written, line())

            onNode(stopAsked).performClick()
            settle()
            onNode(stopAsked).assertDoesNotExist()
            onNode(askField).assertTextContains(WISH)
            assertEquals(written, line())
        }
    }

    @Test
    fun aNarrowWindowWithAllSetsTakenMakesRoomAndUsesTheCardOfTheAgent() {
        val agent = accountWithMadeCard(others = SAVED_CARDS_MAX - 1)
        fun worn() = agent.model.value.me?.content
            ?.let { account -> listOfNotNull(account.main_card) + account.room_cards.values }
            .orEmpty().flatMap { it.layout?.detail.orEmpty() }.mapNotNull { it.text?.text }
        inNarrowWindow(agent) {
            fun press(node: SemanticsNodeInteraction) {
                node.performClick()
                settle()
            }
            assertFalse(MADE_NOTE in worn(), "the card is worn before it was used")
            press(onNodeWithText("Use"))
            press(onNodeWithText("Open sets"))
            press(onAllNodesWithContentDescription("More options").onFirst())
            press(onNodeWithText("Throw away"))
            press(onNodeWithText("Throw away"))
            press(onNodeWithContentDescription("Back"))
            press(onNodeWithText("Use"))
            onNodeWithText("Keep mine").assertDoesNotExist()
            assertTrue(MADE_NOTE in worn(), "the card of the agent is not worn")
        }
    }

    @Test
    fun aComputerWindowMadeNarrowAndWideAgainKeepsTheWishTheRequestAtWorkAndTheChosenTile() {
        val agent = SampleAgent(DemoClock(), agentScope = CoroutineScope(StandardTestDispatcher()))
        val note = WireWidget(id = "note", text = TextTile(text = NOTE)).at(col = 0, row = 0)
        runBlocking { agent.setLayout(row = emptyList(), detail = listOf(note)) }
        runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
            val window = showEditorOfTheShell(agent, PANE_WIDTH)
            fun settle() {
                mainClock.advanceTimeBy(SETTLE_MS)
                waitForIdle()
            }
            fun inNarrowAndWideAgain(check: (narrow: Boolean) -> Unit) {
                for (width in listOf(NARROW_WIDTH, PANE_WIDTH)) {
                    window.width = width
                    settle()
                    check(width == NARROW_WIDTH)
                }
            }
            settle()
            val field = hasSetTextAction() and hasAnyAncestor(hasTestTag(ASK_FIELD_TAG))
            onNode(field).performClick()
            onNode(field).performTextInput(WISH)
            settle()
            inNarrowAndWideAgain { onNode(field).assertTextContains(WISH) }

            onNode(field).performImeAction()
            settle()
            val stop = hasContentDescription("Stop") and hasAnyAncestor(hasTestTag(ASK_FIELD_TAG))
            fun assertAtWork() {
                onNode(stop, useUnmergedTree = true).assertExists()
                onNode(hasText(WISH) and hasAnyAncestor(hasTestTag(ASK_FIELD_TAG)), useUnmergedTree = true).assertExists()
            }
            assertAtWork()
            inNarrowAndWideAgain { assertAtWork() }

            val noteText = hasSetTextAction() and hasText(NOTE)
            onNode(noteText).assertDoesNotExist()
            onRoot().performTouchInput { click(grids(wide = true).detail.cellCenter(col = 0, row = 0, cols = 1, rows = 1)) }
            settle()
            onNode(noteText).assertExists()
            onNodeWithTag(SHEET_HANDLE_TAG).assertDoesNotExist()
            inNarrowAndWideAgain { narrow ->
                onNode(noteText).assertExists()
                onNodeWithTag(SHEET_HANDLE_TAG).run { if (narrow) assertExists() else assertDoesNotExist() }
            }
        }
    }

    @Test
    fun versionsOfAnOwnTileInANarrowWindowKeepTheirHeadAndGoBackToThePanelAsItWasScrolled() {
        val agent = sampleWithCup(SampleAgent(DemoClock()))
        inNarrowWindow(agent, height = LOW_PANE_HEIGHT) {
            val list = onNode(hasScrollToIndexAction())
            fun scrolled() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            fun top(node: SemanticsMatcher) = onNode(node).fetchSemanticsNode().positionInRoot.y
            fun listTop() = list.fetchSemanticsNode().boundsInRoot.top
            fun sheetTop() = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().positionInRoot.y
            fun swipe() {
                list.performTouchInput { swipeUp() }
                settle()
            }
            val title = hasText("Versions")
            val back = hasContentDescription("Close")
            val version = hasTestTag(tileVersionTag(1))
            tapTile("cup")
            list.performScrollToNode(title)
            settle()
            val panel = scrolled()
            val row = top(title) - listTop()
            assertTrue(panel > 0f, "the panel of the tile does not scroll")

            val low = sheetTop()
            onNode(title).performClick()
            settle()
            assertTrue(sheetTop() < low, "the versions did not raise the sheet")
            val head = top(title)
            val way = top(back)
            val first = top(version)
            assertTrue(head < listTop(), "the title is not above the list")
            swipe()
            assertTrue(top(version) < first, "the versions do not scroll")
            assertEquals(head, top(title), "the title moved with the list")
            assertEquals(way, top(back), "the way back moved with the list")

            onNode(back).performClick()
            settle()
            onNode(version).assertDoesNotExist()
            assertEquals(panel, scrolled())
            assertEquals(row, top(title) - listTop())
            assertEquals(low, sheetTop(), "the way back kept the raised height")
        }
    }

    @Test
    fun openingVersionsRaisesTheSheetToTheirFirstRowAndBackKeepsAHeightTheUserChose() {
        val agent = sampleWithCup(SampleAgent(DemoClock()))
        inNarrowWindow(agent) {
            fun handle() = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true)
            fun sheetTop() = handle().fetchSemanticsNode().positionInRoot.y
            fun press(node: SemanticsMatcher) {
                onNode(node).performClick()
                settle()
            }
            val title = hasText("Versions")
            val back = hasContentDescription("Close")
            fun openVersions() {
                onNode(hasScrollToIndexAction()).performScrollToNode(title)
                settle()
                press(title)
            }
            tapTile("cup")
            val low = sheetTop()
            openVersions()
            val cell = onNode(hasTestTag(tileVersionTag(1))).fetchSemanticsNode()
            assertEquals(cell.size.height.toFloat(), cell.boundsInRoot.height, "the first row of versions is cut")
            assertTrue(sheetTop() < low, "the versions did not raise the sheet")
            press(back)
            assertEquals(low, sheetTop(), "the way back kept the raised height")

            openVersions()
            val raised = sheetTop()
            fun drag(by: Float) {
                handle().performTouchInput {
                    if (by > 0) swipeDown(startY = center.y, endY = center.y + by) else swipeUp(startY = center.y, endY = center.y + by)
                }
                settle()
            }
            drag((low - raised) / 2)
            assertEquals(low, sheetTop(), "the sheet did not follow the finger down")
            drag((raised - low) / 2)
            assertEquals(raised, sheetTop(), "the sheet did not follow the finger back up")
            press(back)
            assertEquals(raised, sheetTop(), "the way back moved a sheet the user had placed")
        }
    }

    @Test
    fun theTilePanelIsRaisedToItsOwnHeightAgainAfterItsVersions() = afterTheVersionsOfTheCup { leave, swipeUp, sheetTop, _, tall ->
        leave()
        settle()
        swipeUp()
        assertEquals(tall, sheetTop(), "the panel is not raised to its own height")
    }

    @Test
    fun theHeightOfTheVersionsIsNoStopOfThePanelOnceTheSheetLeftIt() = afterTheVersionsOfTheCup(placedByHand = true) { leave, swipeUp, sheetTop, _, tall ->
        leave()
        settle()
        onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).performTouchInput {
            swipeDown(startY = center.y, endY = center.y + SWIPE, durationMillis = SWIPE_MS)
        }
        settle()
        swipeUp()
        assertEquals(tall, sheetTop(), "the height of the versions stayed a stop")
        swipeUp()
        assertEquals(tall, sheetTop(), "the height of the versions stayed a stop above the panel")
    }

    @Test
    fun aReturnFromTheVersionsCaughtByTheFingerLeavesNoStopOfTheirs() = afterTheVersionsOfTheCup { leave, swipeUp, sheetTop, low, tall ->
        leave()
        mainClock.advanceTimeBy(MID_RETURN_MS)
        onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).performTouchInput {
            swipeDown(startY = center.y, endY = center.y + SWIPE, durationMillis = SWIPE_MS)
        }
        settle()
        if (sheetTop() > low) swipeUp()
        assertEquals(low, sheetTop())
        swipeUp()
        assertEquals(tall, sheetTop(), "the height of the versions stayed a stop")
        swipeUp()
        assertEquals(tall, sheetTop(), "the height of the versions stayed a stop above the panel")
    }

    private fun afterTheVersionsOfTheCup(
        placedByHand: Boolean = false,
        check: ComposeUiTest.(leave: () -> Unit, swipeUp: () -> Unit, sheetTop: () -> Float, low: Float, tall: Float) -> Unit,
    ) {
        val agent = sampleWithCup(SampleAgent(DemoClock()))
        inNarrowWindow(agent) {
            fun handle() = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true)
            fun sheetTop() = handle().fetchSemanticsNode().positionInRoot.y
            fun swipeUp() {
                handle().performTouchInput { swipeUp(startY = center.y, endY = center.y - SWIPE, durationMillis = SWIPE_MS) }
                settle()
            }
            fun swipeDown() {
                handle().performTouchInput { swipeDown(startY = center.y, endY = center.y + SWIPE, durationMillis = SWIPE_MS) }
                settle()
            }
            tapTile("cup")
            val low = sheetTop()
            swipeUp()
            val tall = sheetTop()
            assertTrue(tall < low, "the panel of the tile cannot be raised")
            swipeDown()
            assertEquals(low, sheetTop())
            val list = onNode(hasScrollToIndexAction())
            list.performScrollToNode(hasText("Versions"))
            settle()
            assertTrue(list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value() > 0f, "the panel does not scroll")
            onNode(hasText("Versions")).performClick()
            settle()
            val raised = sheetTop()
            assertTrue(raised < low, "the versions did not raise the sheet")
            if (placedByHand) {
                handle().performTouchInput { swipeDown(startY = center.y, endY = center.y + (low - raised) / 2) }
                settle()
                handle().performTouchInput { swipeUp(startY = center.y, endY = center.y - (low - raised) / 2) }
                settle()
                assertEquals(raised, sheetTop())
            }
            check({ onNode(hasContentDescription("Close")).performClick() }, ::swipeUp, ::sheetTop, low, tall)
        }
    }

    @Test
    fun backspaceInTheAskFieldDoesNotDeleteTheSelectedTile() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val note = WireWidget(id = "note", text = TextTile(text = NOTE)).at(col = 0, row = 0)
        runBlocking { agent.setLayout(row = emptyList(), detail = listOf(note, Clock1.at(col = 0, row = 1))) }
        val computer = object : BarePlatform() {
            override val hasHover = true
        }
        runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
            val ask = closing(AskState(agent, agent.customTiles, agent.customCards, app.fresence.demo.DemoClock()))
            showCardEditor(agent, computer, LayoutClass.DESKTOP, openOn = "note", ask = ask)
            waitForIdle()
            onRoot().performKeyInput { pressKey(Key.Backspace) }
            mainClock.advanceTimeBy(HOVER_MS)
            waitForIdle()
            assertEquals(1, agent.layout().detail.size, "the key deletes a selected tile outside the field")

            onRoot().performTouchInput { click(grids(wide = true).detail.cellCenter(col = 0, row = 1, cols = 1, rows = 1)) }
            mainClock.advanceTimeBy(HOVER_MS)
            val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(ASK_FIELD_TAG)))
            field.performClick()
            field.performKeyInput { pressKey(Key.Backspace) }
            mainClock.advanceTimeBy(HOVER_MS)
            waitForIdle()
            assertEquals(1, agent.layout().detail.size)
        }
    }

    @Test
    fun aTilePressedOnTheHomeCardIsSelectedAndInViewWhenTheEditorOpensOnAComputer() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val note = WireWidget(id = "note", text = TextTile(text = NOTE)).at(col = 0, row = 3)
        runBlocking { agent.setLayout(row = listOf(Clock1), detail = List(3) { Clock1.at(col = 0, row = it) } + note) }
        runDesktopOnMainClock(PANE_WIDTH, LOW_PANE_HEIGHT) {
            showCardEditor(agent, layoutClass = LayoutClass.DESKTOP, openOn = "note")
            waitForIdle()
            onNode(hasSetTextAction() and hasText(NOTE)).assertExists()
            val tile = onNode(SemanticsMatcher.expectValue(RememberedTileId, "note"), useUnmergedTree = true)
            val whole = tile.fetchSemanticsNode().let { Rect(it.positionInRoot, it.size.toSize()) }
            assertTrue(whole.top >= 0f && whole.bottom <= LOW_PANE_HEIGHT, "the selected tile is at $whole of $LOW_PANE_HEIGHT")
        }
    }

    @Test
    fun backgroundLinkOfOneTileIsNotOfferedToAnother() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val second = Clock1.at(col = 1, row = 0, cols = 1, rows = 1)
        runBlocking { agent.setLayout(row = listOf(Clock1, second)) }
        runDesktopOnMainClock(SHEET_WINDOW_WIDTH, SHEET_WINDOW_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            fun openPanelOf(col: Int) {
                onRoot().performTouchInput { click(grids().row.cellCenter(col = col, row = 0, cols = 1, rows = 1)) }
                mainClock.advanceTimeBy(HOVER_MS)
            }
            openPanelOf(col = 0)
            onNodeWithContentDescription("Link").performClick()
            mainClock.advanceTimeBy(HOVER_MS)
            onNode(hasSetTextAction()).performTextInput(LINK)
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText(LINK).assertExists()
            openPanelOf(col = 1)
            onNodeWithContentDescription("Link").performClick()
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithText(LINK).assertDoesNotExist()
        }
    }

    @Test
    fun aPanelOfAnotherTileAppearsInPlaceInsteadOfSlidingItsFieldsOutOfAClip() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val note = WireWidget(text = TextTile(text = NOTE)).at(col = 1, row = 0)
        runBlocking { agent.setLayout(row = listOf(Clock1, note)) }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            fun tap(col: Int) = onRoot().performTouchInput { click(grids().row.cellCenter(col = col, row = 0, cols = 1, rows = 1)) }
            fun assertInPlace(col: Int, field: SemanticsMatcher) {
                tap(col)
                val places = List(SWAP_FRAMES) {
                    mainClock.advanceTimeByFrame()
                    onAllNodes(field).fetchSemanticsNodes().map { it.positionInRoot to it.size }
                }.flatten().distinct()
                assertEquals(1, places.size, "the field was drawn at $places")
            }
            tap(col = 0)
            mainClock.advanceTimeBy(HOVER_MS)
            assertInPlace(col = 1, hasSetTextAction() and hasText(NOTE))
            assertInPlace(col = 0, hasContentDescription("Link"))
        }
    }

    @Test
    fun aPanelOfAnotherTileIsWholeOnItsFirstFrameInsteadOfFadingInFromAnEmptySheet() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val note = WireWidget(text = TextTile(text = NOTE)).at(col = 1, row = 0)
        runBlocking { agent.setLayout(row = listOf(Clock1, note)) }
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            mainClock.autoAdvance = false
            showEditor(agent)
            fun tap(col: Int) = onRoot().performTouchInput { click(grids().row.cellCenter(col = col, row = 0, cols = 1, rows = 1)) }
            fun panelPixels(): List<Int> {
                val top = onNodeWithTag(SHEET_HANDLE_TAG, useUnmergedTree = true).fetchSemanticsNode().boundsInRoot.bottom.toInt()
                val pixels = onRoot().captureToImage().toPixelMap()
                return (top until pixels.height).flatMap { y -> (0 until pixels.width).map { x -> pixels[x, y].toArgb() } }
            }
            fun assertWholeAtOnce(col: Int, field: SemanticsMatcher) {
                tap(col)
                var frames = 0
                while (onAllNodes(field).fetchSemanticsNodes().isEmpty()) {
                    check(++frames < SWAP_FRAMES) { "the panel never arrived" }
                    mainClock.advanceTimeByFrame()
                }
                val first = panelPixels()
                mainClock.advanceTimeBy(HOVER_MS)
                val rest = panelPixels()
                assertEquals(rest.size, first.size, "the sheet moved with the swap")
                val differing = first.indices.count { first[it] != rest[it] }
                assertEquals(0, differing, "$differing of ${rest.size} panel pixels were not yet drawn on the first frame")
            }
            tap(col = 0)
            mainClock.advanceTimeBy(HOVER_MS)
            assertWholeAtOnce(col = 1, hasSetTextAction() and hasText(NOTE))
            assertWholeAtOnce(col = 0, hasContentDescription("Link"))
        }
    }

    @Test
    fun aTileSelectedAfterABatteryTileOpensItsPanel() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        mainClock.autoAdvance = false
        showCardEditor(SampleAgent(app.fresence.demo.DemoClock()))
        for (tile in listOf("81%", "Last Tram")) {
            onAllNodesWithText(tile, substring = true).onFirst().performClick()
            mainClock.advanceTimeBy(HOVER_MS)
        }
        onNodeWithContentDescription("Link").assertExists()
    }

    @Test
    fun theWheelOverTheSectionChipsDoesNotStayOnOneSection() = runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
        showCardEditor(SampleAgent(app.fresence.demo.DemoClock()), layoutClass = LayoutClass.DESKTOP)
        val first = runBlocking { getString(GallerySection.ACTIVITY.label) }
        val second = runBlocking { getString(GallerySection.TIME.label) }
        onNodeWithContentDescription(first).performClick()
        mainClock.advanceTimeBy(SETTLE_MS)

        onNodeWithContentDescription(first).performMouseInput { scroll(1f) }
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithContentDescription(second).assertIsOn()

        onNodeWithContentDescription(second).performMouseInput { scroll(-1f) }
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithContentDescription(first).assertIsOn()
    }

    @Test
    fun theGalleryOfAnAccountWithNoOwnTilesOpensOnTilesAndNotOnAnEmptyPage() = runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val view = MutableStateFlow(CustomTilesView())
        val none = object : CustomTiles by Pictured(agent.customTiles, KeptPictures()) {
            override val view = view
        }
        val mine = object : Agent by agent {
            override val customTiles = none
        }
        val ask = closing(AskState(mine, none, agent.customCards, app.fresence.demo.DemoClock()))
        showCardEditor(mine, layoutClass = LayoutClass.DESKTOP, ask = ask)
        val yours = runBlocking { getString(GallerySection.YOURS.label) }
        onNodeWithContentDescription(yours).assertDoesNotExist()
        val first = onNodeWithContentDescription(runBlocking { getString(GallerySection.ACTIVITY.label) })
        first.assertIsOn().performClick()

        view.value = agent.customTiles.view.value
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithContentDescription(yours).assertExists()
        first.assertIsOn()
    }

    @Test
    fun aTileOfAWholeCardIsPicturedInTheField() {
        val agent = withATileOfAWholeCard()
        runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
            val ask = closing(AskState(agent, agent.customTiles, agent.customCards, app.fresence.demo.DemoClock()))
            showCardEditor(agent, layoutClass = LayoutClass.DESKTOP, openOn = "cup", ask = ask)
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
            val picture = onNodeWithTag(ASK_SUBJECT_TAG, useUnmergedTree = true).captureToImage().toPixelMap()
            val middle = picture.width / 4..picture.width * 3 / 4
            assertTrue(middle.flatMap { x -> middle.map { y -> picture[x, y] } }.distinct().size > 1, "the picture of the chosen tile is one flat color")
        }
    }

    @Test
    fun aTileOfAWholeCardIsNotOfferedAsARequestThatRemovingWouldTakeOffTheCard() {
        val agent = withATileOfAWholeCard()
        runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
            val ask = closing(AskState(agent, agent.customTiles, agent.customCards, app.fresence.demo.DemoClock()))
            showCardEditor(agent, layoutClass = LayoutClass.DESKTOP, ask = ask)
            mainClock.advanceTimeBy(SETTLE_MS)
            onNodeWithContentDescription(runBlocking { getString(GallerySection.ACTIVITY.label) }).assertExists()
            onNodeWithContentDescription(runBlocking { getString(GallerySection.YOURS.label) }).assertDoesNotExist()
        }
    }

    private fun withATileOfAWholeCard(): Agent {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        runBlocking {
            val ref = agent.customTiles.placeTile(TileLook("coffee", null, TileSize(2, 2), null, TileSetup()), approvedLines = emptyList())
            val cup = WireWidget(id = "cup", scene = fresence.content.v1.SceneTile(ref = ref)).at(col = 0, row = 0, cols = 2, rows = 2)
            agent.setLayout(row = emptyList(), detail = listOf(cup))
        }
        val held = agent.customTiles.view.value
        val cup = held.tiles.first { it.id == "coffee" }.copy(versions = emptyList(), wish = TileWishView.Improving("A calmer cup"))
        val tiles = object : CustomTiles by Pictured(agent.customTiles, KeptPictures()) {
            override val view = MutableStateFlow(held.copy(tiles = listOf(cup)))
        }
        return object : Agent by agent {
            override val customTiles = tiles
        }
    }

    @Test
    fun theTilesOfAnotherSectionStandWholeInItsFirstFrames() {
        runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
            showCardEditor(SampleAgent(app.fresence.demo.DemoClock()), layoutClass = LayoutClass.DESKTOP)
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
            val movingOnItsOwn = "$OFFER_TILE_TAG:Weather"
            val offers = SemanticsMatcher("a still gallery offer") {
                val tag = it.config.getOrNull(SemanticsProperties.TestTag)
                tag != null && tag.startsWith(OFFER_TILE_TAG) && tag != movingOnItsOwn
            }
            fun pictures() = onAllNodes(offers, useUnmergedTree = true).let { nodes ->
                List(nodes.fetchSemanticsNodes().size) { index ->
                    val picture = nodes[index].captureToImage().toPixelMap()
                    (0 until picture.height).flatMap { y -> (0 until picture.width).map { x -> picture[x, y].toArgb() } }
                }
            }
            mainClock.autoAdvance = false
            onAllNodes(isToggleable())[2].performClick()
            repeat(2) { mainClock.advanceTimeByFrame() }
            val first = pictures()
            mainClock.autoAdvance = true
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
            val rest = pictures()
            assertTrue(rest.isNotEmpty(), "the section offers no tile")
            assertEquals(emptyList(), rest.indices.filter { first.getOrNull(it) != rest[it] }, "tiles that were not whole at once")
        }
    }

    @Test
    fun aSetPickedOnTheSetsTabStandsOnTheOwnCard() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val before = agent.layout()
        runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
            showCardEditor(agent, layoutClass = LayoutClass.DESKTOP, sets = { PanelSets(SetsState(agent, it)) })
            onNodeWithText("Sets").performClick()
            mainClock.advanceTimeBy(HOVER_MS)
            onNodeWithContentDescription("Friends").performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
            assertNotEquals(before, agent.layout())
        }
    }

    @Test
    fun aSetCannotBePickedWhileTheCardOfTheAgentIsShown() = withMadeCard { sample, cards ->
        val before = sample.layout()
        onNodeWithText("Sets").performClick()
        mainClock.advanceTimeBy(HOVER_MS)
        onNodeWithText("Keep mine").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        val friends = onNodeWithContentDescription("Friends").fetchSemanticsNode().boundsInRoot.center
        cards.cards.value = cards.cards.value.map { it.copy(madeAt = DEMO_START + 2.hours) }
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("Keep mine").assertExists()
        onRoot().performTouchInput { click(friends) }
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
        assertEquals(before, sample.layout())
    }

    @Test
    fun keptOwnCardStaysAndTheCardOfTheAgentLeaves() = withMadeCard { sample, _ ->
        val before = sample.layout()
        onNodeWithText("Keep mine").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
        onNodeWithText("Keep mine").assertDoesNotExist()
        assertEquals(before, sample.layout())
    }

    @Test
    fun theUsedCardOfTheAgentBecomesTheOwnCard() = withMadeCard { sample, _ ->
        onNodeWithText("Use").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
        onNodeWithText("Keep mine").assertDoesNotExist()
        assertEquals(listOf(MADE_NOTE), sample.layout().detail.mapNotNull { it.text?.text })
    }

    @Test
    fun aCardThatCannotBeUsedBecauseCardsAreFullLeadsToTheSets() = withMadeCard(others = SAVED_CARDS_MAX - 1) { _, _ ->
        onNodeWithText("Use").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("Open sets").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
        onNodeWithText("Sets").assertIsSelected()
    }

    @Test
    fun aSetThrownAwayFromTheSetsOfAFullAccountMakesRoomForTheCardOfTheAgent() = withMadeCard(others = SAVED_CARDS_MAX - 1) { sample, _ ->
        onNodeWithText("Use").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("Open sets").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
        val before = sample.layout()
        onNodeWithContentDescription("Other 0").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
        assertEquals(before, sample.layout())
        onNodeWithText("Keep mine").assertExists()

        onAllNodesWithContentDescription("More options").onFirst().performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("Ask for a change").assertDoesNotExist()
        onNodeWithText("Throw away").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        onNodeWithText("Throw away").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
        assertEquals(SAVED_CARDS_MAX - 1, sample.model.value.me?.content?.saved_cards?.size, "one set is thrown away")
        onNodeWithText("Use").performClick()
        mainClock.advanceTimeBy(SETTLE_MS)
        waitForIdle()
        onNodeWithText("Keep mine").assertDoesNotExist()
        assertEquals(listOf(MADE_NOTE), sample.layout().detail.mapNotNull { it.text?.text })
    }

    private class AccountWithMadeCard(val sample: SampleAgent, val cards: MadeCards) : Agent by sample {
        override val customCards: CustomCards = cards
    }

    private fun accountWithMadeCard(others: Int, sample: SampleAgent = SampleAgent(app.fresence.demo.DemoClock())): AccountWithMadeCard {
        val layout = Layout(detail = listOf(WireWidget(id = "made-note", text = TextTile(text = MADE_NOTE)).at(col = 0, row = 0)))
        val saved = List(others) { "other$it" to SavedCard(name = "Other $it") } + (MADE to SavedCard(name = "Made", layout = layout))
        runBlocking { sample.editAccount(null) { it.copy(saved_cards = saved.toMap()) } }
        val kept = List(others) { CustomCard("other$it", "Other $it", layout, CardMakeup.MIX, DEMO_START - 1.hours, null) }
        return AccountWithMadeCard(sample, MadeCards(CustomCard(MADE, "Made", layout, CardMakeup.MIX, DEMO_START + 1.hours, null), kept, sample))
    }

    private fun withMadeCard(
        others: Int = 0,
        width: Int = PANE_WIDTH,
        layoutClass: LayoutClass = LayoutClass.DESKTOP,
        onState: (EditorState) -> Unit = {},
        check: ComposeUiTest.(SampleAgent, MadeCards) -> Unit,
    ) {
        val agent = accountWithMadeCard(others)
        val sample = agent.sample
        val cards = agent.cards
        runDesktopOnMainClock(width, PANE_HEIGHT) {
            val ask = closing(AskState(agent, sample.customTiles, cards, app.fresence.demo.DemoClock()))
            showCardEditor(
                agent,
                layoutClass = layoutClass,
                onState = onState,
                ask = ask,
                sets = { PanelSets(SetsState(agent, it)) },
            )
            waitForIdle()
            check(sample, cards)
        }
    }

    @Test
    fun versionsInTheWidePanelOpenAtTheirTopAndLeaveThePanelAsItWasScrolled() {
        val agent = sampleWithCup(SampleAgent(DemoClock()))
        val computer = object : BarePlatform() {
            override val hasHover = true
        }
        runDesktopOnMainClock(PANE_WIDTH, LOW_PANE_HEIGHT) {
            val ask = closing(AskState(agent, agent.customTiles, agent.customCards, DemoClock()))
            showCardEditor(agent, computer, LayoutClass.DESKTOP, openOn = "cup", ask = ask)
            waitForIdle()
            fun settle() {
                mainClock.advanceTimeBy(HOVER_MS)
                waitForIdle()
            }
            val list = onNode(hasScrollToIndexAction())
            fun scrolled() = list.fetchSemanticsNode().config[SemanticsProperties.VerticalScrollAxisRange].value()
            settle()
            list.performScrollToNode(hasText("Versions"))
            settle()
            val panel = scrolled()
            assertTrue(panel > 0f, "the panel of the tile does not scroll")

            onNode(hasText("Versions")).performClick()
            settle()
            assertEquals(0f, scrolled(), "the versions open scrolled")

            onNode(hasContentDescription("Close")).performClick()
            settle()
            assertEquals(panel, scrolled())
        }
    }

    @Test
    fun theSettingsGearDoesNotCoverTheCrossOfATilesPanel() {
        val agent = sampleWithCup(SampleAgent(DemoClock()))
        runDesktopOnMainClock(1100, PANE_HEIGHT) {
            showEditorOfTheShell(agent, 1100)
            settle()
            val gear = onNodeWithContentDescription("Settings")
            gear.assertExists()

            tapTile("cup")
            onNodeWithContentDescription("Close").assertExists()
            gear.assertDoesNotExist()

            onNodeWithContentDescription("Close").performClick()
            settle()
            gear.assertExists()
        }
    }

    @Test
    fun theJournalOpensLeftOfTheCardAndTakesThePanelOnlyInANarrowWindow() {
        assertJournal(width = 1600, cardMoves = 190f, inPanel = false)
        assertJournal(width = 1366, cardMoves = 190f, inPanel = false)
        assertJournal(width = 1100, cardMoves = 0f, inPanel = true)
    }

    private fun assertJournal(width: Int, cardMoves: Float, inPanel: Boolean) {
        val sample = sampleWithCup(SampleAgent(DemoClock()))
        val agent = WithJournal(sample, Records(glass("morning", "2027-01-01T08:00:00Z", 250.0), glass("night", "2026-12-31T19:15:00Z", 500.0)))
        runDesktopOnMainClock(width, PANE_HEIGHT) {
            showEditorOfTheShell(agent, width)
            settle()
            tapTile("cup")
            val grid = onNodeWithTag("$GRID_TAG:${GridKind.DETAIL}")
            val row = onNode(hasText("All entries") and hasClickAction())
            val entry = onNode(hasTestTag(JOURNAL_ENTRY_TAG) and hasText("250", substring = true))
            fun SemanticsNodeInteraction.bounds() = fetchSemanticsNode().boundsInRoot
            val card = grid.bounds()
            row.performScrollTo()
            settle()
            val panel = row.bounds()
            row.performClick()
            settle()

            assertEquals(cardMoves, grid.bounds().left - card.left, 1f, "the card in $width")
            if (inPanel) {
                row.assertDoesNotExist()
                assertEquals(panel.left, entry.bounds().left, 1f, "the journal in $width")
            } else {
                assertEquals(cardMoves, row.bounds().left - panel.left, 1f, "the panel in $width")
                assertTrue(row.bounds().right <= width, "the panel leaves $width")
                assertTrue(entry.bounds().left >= 0f && entry.bounds().right < grid.bounds().left, "the journal in $width")
            }

            entry.performClick()
            settle()
            onNodeWithText("Done").assertExists()
            onNodeWithText("Add entry").assertDoesNotExist()
            entry.performKeyInput { pressKey(Key.Delete) }
            onRoot().performKeyInput { pressKey(Key.Backspace) }
            settle()
            onNode(tile("cup"), useUnmergedTree = true).assertExists()
            entry.performClick()
            settle()
            onNodeWithText("Done").assertDoesNotExist()
            onAllNodesWithContentDescription("Close").onFirst().performClick()
            settle()
            entry.assertDoesNotExist()
            assertEquals(panel, row.bounds(), "the panel came back scrolled in $width")
            assertEquals(card, grid.bounds())
        }
    }

    @Test
    fun aTileOfYoursIsNotSentToTheFactoryFromAComputer() {
        val agent = sampleWithCup(SampleAgent(DemoClock()))
        runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
            val ask = closing(AskState(agent, agent.customTiles, agent.customCards, DemoClock()))
            showCardEditor(agent, layoutClass = LayoutClass.DESKTOP, ask = ask)
            waitForIdle()
            onAllNodesWithContentDescription("More options").onFirst().performScrollTo().performClick()
            mainClock.advanceTimeBy(HOVER_MS)
            waitForIdle()

            onNodeWithText("Remove").assertExists()
            onNodeWithText("Open in the Factory").assertDoesNotExist()
        }
    }

    @Test
    fun removingAnOwnTileStandsAtTheFootOfItsPanel() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val computer = object : BarePlatform() {
            override val hasHover = true
        }
        runBlocking {
            val look = app.fresence.model.scene.TileLook("coffee", null, app.fresence.model.scene.TileSize(2, 2), null, app.fresence.model.scene.TileSetup())
            val ref = agent.customTiles.placeTile(look, approvedLines = emptyList())
            val cup = WireWidget(id = "cup", scene = fresence.content.v1.SceneTile(ref = ref)).at(col = 0, row = 0, cols = 2, rows = 2)
            agent.setLayout(row = emptyList(), detail = listOf(cup))
        }
        runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
            val ask = closing(AskState(agent, agent.customTiles, agent.customCards, app.fresence.demo.DemoClock()))
            showCardEditor(agent, computer, LayoutClass.DESKTOP, openOn = "cup", ask = ask)
            waitForIdle()
            mainClock.advanceTimeBy(HOVER_MS)
            waitForIdle()
            fun top(text: String) = onNodeWithText(text).fetchSemanticsNode().positionInRoot.y
            val gap = PANE_HEIGHT - onNode(hasText("Remove") and hasClickAction()).fetchSemanticsNode().boundsInRoot.bottom
            assertTrue(gap in 0f..40f, "the button ends $gap above the window's edge")
            assertTrue(top("Remove") > top("When there is no data"))
        }
    }

    @Test
    fun theIconIsPickedOnlyForValuesWithoutAnOwnSymbol() {
        fun value(source: String) = WireWidget(measure = MeasureTile(ref = ElementRef(element = source))).at(0, 0, 2, 1)
        assertTrue(value("mood").picksIcon)
        assertFalse(value("cpu").picksIcon)
        assertFalse(value("battery").picksIcon)
    }

    @Test
    fun ctrlVInTheAskFieldBringsTheCopiedPictureAndStillPastesTextAsBefore() {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val picker = PastingPicker()
        val computer = object : BarePlatform() {
            override val hasHover = true
            override val mediaPicker = picker
        }
        var reachedTheWindow = 0
        runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
            val ask = closing(AskState(agent, Pictured(agent.customTiles, KeptPictures()), agent.customCards, app.fresence.demo.DemoClock()))
            showCardEditor(agent, computer, LayoutClass.DESKTOP, ask = ask) { editor ->
                Box(
                    Modifier.onKeyEvent {
                        if (it.key == Key.V && it.isCtrlPressed && it.type == KeyEventType.KeyDown) reachedTheWindow++
                        false
                    },
                ) { CompositionLocalProvider(LocalClipboard provides TextClipboard("words"), content = editor) }
            }
            val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(ASK_FIELD_TAG)))
            field.performClick()
            mainClock.advanceTimeBy(SETTLE_MS)

            picker.holds = TakenMedia.Photo("cat")
            field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
            assertEquals(listOf("cat"), ask.pictures("").map { it.bytes.decodeToString() })
            assertEquals("", ask.draft(""), "a picture brings no text with it")

            picker.holds = null
            field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
            assertEquals("words", ask.draft(""))
            assertEquals(0, reachedTheWindow, "the window must not take what the field has taken")
        }
    }

    @Test
    fun closingTheEditorReleasesTheAskFieldsClaimOnThePicker() {
        var shown by mutableStateOf(true)
        withAskField(open = { shown }) { _, picker, _ ->
            assertTrue(picker.claims > picker.releases, "the open field claims the picker")

            shown = false
            waitForIdle()

            assertEquals(picker.claims, picker.releases)
        }
    }

    @Test
    fun aButtonHeldDownInTheAskFieldDoesNotCloseTheField() {
        withAskField { _, _, field ->
            val plate = onNodeWithTag(ASK_FIELD_TAG)
            val chip = onNode(isSelectable() and hasAnyAncestor(hasTestTag(ASK_FIELD_TAG)))
            val open = plate.fetchSemanticsNode().boundsInRoot
            fun hold(what: String, button: SemanticsNodeInteraction) {
                button.performMouseInput {
                    moveTo(center)
                    press()
                }
                mainClock.advanceTimeBy(HELD_MS)
                assertEquals(open, plate.fetchSemanticsNode().boundsInRoot, "the field while $what is held")
                chip.assertExists()
            }

            for (name in listOf("Send", "Photo for the style")) {
                field.performClick()
                hold(name, onNode(hasContentDescription(name, substring = true) and hasClickAction() and hasAnyAncestor(hasTestTag(ASK_FIELD_TAG))))
                onRoot().performMouseInput {
                    moveTo(Offset.Zero)
                    release()
                }
            }
            field.performClick()
            hold("the chip", chip)
            chip.performMouseInput { release() }
            mainClock.advanceTimeBy(SETTLE_MS)
            onNodeWithTag(ASK_MENU_TAG).assertExists()

            chip.performMouseInput { click() }
            mainClock.advanceTimeBy(SETTLE_MS)
            onNodeWithTag(ASK_MENU_TAG).assertDoesNotExist()
            assertEquals(open, plate.fetchSemanticsNode().boundsInRoot, "the field after its menu")
            field.assertIsFocused()
        }
    }

    @Test
    fun theMenuOfAgentsMovesOnlyItsTopEdgeWhenItsModelsChange() = withMenuOfAgents { menu, inMenu ->
        val agent = onNode(hasContentDescription("Codex") and inMenu)
        fun onlyTheTopMoves(what: String, press: SemanticsMatcher) {
            val foot = agent.fetchSemanticsNode().boundsInRoot
            val first = menu.fetchSemanticsNode().boundsInRoot
            mainClock.autoAdvance = false
            onNode(press and hasClickAction() and inMenu).performSemanticsAction(SemanticsActions.OnClick)
            val tops = listOf(first.top) + List(MENU_FRAMES) {
                mainClock.advanceTimeBy(MENU_FRAME_MS)
                val frame = menu.fetchSemanticsNode().boundsInRoot
                assertEquals(foot, agent.fetchSemanticsNode().boundsInRoot, "$what: the agents in frame $it")
                assertEquals(first.bottom, frame.bottom, "$what: the foot of the menu in frame $it")
                frame.top
            }
            mainClock.autoAdvance = true
            val moved = abs(tops.last() - tops.first())
            assertTrue(moved > MENU_FRAMES, "$what: the top edge moved by $moved")
            assertNull(popProblem(what, tops, popShare = MENU_STEP_SHARE), what)
            assertNull(retreatProblem(what, tops), what)
        }

        onNode(hasText("GPT-5.9") and inMenu).assertDoesNotExist()
        onlyTheTopMoves("more models", hasContentDescription("More models"))
        onNode(hasText("GPT-5.9") and inMenu).assertExists()
        onlyTheTopMoves("many to few", hasContentDescription("Claude Code"))
        onlyTheTopMoves("few to none", hasContentDescription("OpenCode"))
        onNode(hasText("OpenCode picks the model itself") and inMenu).assertExists()
        onlyTheTopMoves("none to many", hasContentDescription("Codex"))
        onNode(hasText("GPT-5.9") and inMenu).assertDoesNotExist()
    }

    @Test
    fun theMenuOfAgentsGoesOnFromWhereItIsWhenPressedAgain() = withMenuOfAgents { menu, inMenu ->
        fun top() = menu.fetchSemanticsNode().boundsInRoot.top
        val more = onNode(hasContentDescription("More models") and hasClickAction() and inMenu)
        val rest = top()
        mainClock.autoAdvance = false
        more.performSemanticsAction(SemanticsActions.OnClick)
        mainClock.advanceTimeBy(HALF_WAY_MS)
        val half = top()
        assertTrue(half < rest, "the menu grows")
        more.performSemanticsAction(SemanticsActions.OnClick)
        mainClock.advanceTimeBy(MENU_FRAME_MS)
        assertEquals(half, top(), MENU_FRAME_MS * 2f, "the menu turns where it is")
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(rest, top())
        onNode(hasText("GPT-5.9") and inMenu).assertDoesNotExist()

        val chip = onNode(isSelectable() and hasAnyAncestor(hasTestTag(ASK_FIELD_TAG)))
        val stands = menu.fetchSemanticsNode().boundsInRoot
        menu.performKeyInput { pressKey(Key.Escape) }
        repeat(CLOSING_FRAMES) {
            mainClock.advanceTimeBy(MENU_FRAME_MS)
            assertEquals(stands, menu.fetchSemanticsNode().boundsInRoot, "the closing menu in frame $it")
        }
        chip.performMouseInput { click() }
        mainClock.advanceTimeBy(SETTLE_MS)
        assertEquals(stands, menu.fetchSemanticsNode().boundsInRoot, "the menu opened again")

        onNode(isPopup()).performMouseInput { click(Offset(centerX, 20f)) }
        mainClock.advanceTimeBy(SETTLE_MS)
        menu.assertDoesNotExist()
    }

    private fun withMenuOfAgents(check: ComposeUiTest.(SemanticsNodeInteraction, SemanticsMatcher) -> Unit) {
        val sample = SampleAgent(app.fresence.demo.DemoClock())
        val tiles = object : CustomTiles by sample.customTiles {
            override val tileAgentHost: TileAgentHost = MenuAgents()
        }
        val computer = object : BarePlatform() {
            override val hasHover = true
        }
        runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
            val ask = closing(AskState(sample, tiles, sample.customCards, app.fresence.demo.DemoClock()))
            showCardEditor(sample, computer, LayoutClass.DESKTOP, ask = ask)
            onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(ASK_FIELD_TAG))).performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            onNode(isSelectable() and hasAnyAncestor(hasTestTag(ASK_FIELD_TAG))).performMouseInput { click() }
            mainClock.advanceTimeBy(SETTLE_MS)
            check(onNodeWithTag(ASK_MENU_TAG), hasAnyAncestor(hasTestTag(ASK_MENU_TAG)))
        }
    }

    @Test
    fun aPastedFileThatIsNoPictureSaysWhyInTheField() {
        withAskField { ask, picker, field ->
            picker.holds = TakenMedia.Video("trip.mp4")
            pressCtrlV(field)

            onNodeWithText("Only pictures can go with a request").assertExists()
            assertEquals(emptyList(), ask.pictures(""))
        }
    }

    @Test
    fun aPastedPictureOverTwentyMegabytesSaysItIsTooLarge() {
        withAskField { ask, picker, field ->
            picker.holds = TakenMedia.Photo(OVER_THE_LIMIT)
            pressCtrlV(field)

            onNodeWithText("This picture is too large").assertExists()
            assertEquals(emptyList(), ask.pictures(""))
        }
    }

    @Test
    fun aFourthPastedPictureSaysHowManyARequestTakes() {
        withAskField { ask, picker, field ->
            listOf("cat", "sea", "sky", "fog").forEach {
                picker.holds = TakenMedia.Photo(it)
                pressCtrlV(field)
            }

            onNodeWithText("A request takes 3 pictures at most").assertExists()
            assertEquals(listOf("cat", "sea", "sky"), ask.pictures("").map { it.bytes.decodeToString() })
        }
    }

    @Test
    fun removingPicturesByTheKeyboardKeepsTheFocusOnACrossAndThenOnTheAddButton() {
        withAskField { ask, picker, field ->
            listOf("cat", "sea", "sky").forEach {
                picker.holds = TakenMedia.Photo(it)
                pressCtrlV(field)
            }
            mainClock.advanceTimeBy(SETTLE_MS)
            val cross = hasContentDescription("Remove picture")
            val add = hasContentDescription("Photo for the style", substring = true)
            onAllNodes(add).assertCountEquals(0)

            onAllNodes(cross)[1].requestFocus()

            fun pressFocusedCross(): List<String> {
                mainClock.advanceTimeBy(SETTLE_MS)
                onNode(isFocused()).assert(cross).performKeyInput { pressKey(Key.Enter) }
                mainClock.advanceTimeBy(SETTLE_MS)
                return ask.pictures("").map { it.bytes.decodeToString() }
            }
            assertEquals(listOf("cat", "sky"), pressFocusedCross())
            assertEquals(listOf("cat"), pressFocusedCross())
            assertEquals(emptyList(), pressFocusedCross())
            onNode(isFocused()).assert(add)
        }
    }

    private fun ComposeUiTest.pressCtrlV(field: SemanticsNodeInteraction) {
        mainClock.autoAdvance = false
        field.performKeyInput { withKeyDown(Key.CtrlLeft) { pressKey(Key.V) } }
        mainClock.advanceTimeBy(HOVER_MS)
    }

    private fun withAskField(open: () -> Boolean = { true }, check: ComposeUiTest.(AskState, PastingPicker, SemanticsNodeInteraction) -> Unit) {
        val agent = SampleAgent(app.fresence.demo.DemoClock())
        val picker = PastingPicker()
        val computer = object : BarePlatform() {
            override val hasHover = true
            override val mediaPicker = picker
        }
        runDesktopOnMainClock(PANE_WIDTH, PANE_HEIGHT) {
            val ask = closing(AskState(agent, Pictured(agent.customTiles, KeptPictures()), agent.customCards, app.fresence.demo.DemoClock()))
            showCardEditor(agent, computer, LayoutClass.DESKTOP, ask = ask, open = open)
            val field = onNode(hasSetTextAction() and hasAnyAncestor(hasTestTag(ASK_FIELD_TAG)))
            field.performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            check(ask, picker, field)
        }
    }

    private class AskedOnAnotherDevice(of: CustomTiles, private val questions: List<WishQuestion>) : CustomTiles by of {
        val given = mutableListOf<Pair<String, Map<String, WishAnswer>>>()
        override val view = MutableStateFlow(asking(DEMO_START + 1.hours))

        fun asks(at: Instant) {
            view.value = asking(at)
        }

        private fun asking(at: Instant) = CustomTilesView(unnamed = listOf(UnnamedRequest("t1", TileWishView.Asked(WISH, at, questions))))

        override suspend fun answerQuestions(request: String, answers: Map<String, WishAnswer>): Boolean {
            given += request to answers
            view.value = CustomTilesView(unnamed = listOf(UnnamedRequest("t1", TileWishView.Waiting(WISH, DEMO_START + 1.hours))))
            return true
        }
    }

    @Test
    fun aPhoneWithoutAnAgentAnswersTheQuestionsOneAtATime() {
        val agent = SampleAgent(DemoClock(), servesAgent = false)
        val questions = List(3) { at ->
            WishQuestion(id = "q$at", text = "Question $at?", options = listOf(WishOption(id = "a", label = "Tea"), WishOption(id = "b", label = "Coffee")))
        }
        val tiles = AskedOnAnotherDevice(agent.customTiles, questions)
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            val ask = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
            showCardEditor(agent, ask = ask)
            settle()
            fun button(at: Int) = onNode(hasText(if (at == questions.lastIndex) "Done" else "Next") and hasClickAction())
            fun picks(at: Int, option: String) {
                button(at).assertIsDisplayed().assertIsNotEnabled()
                onNodeWithTag(questionOptionTag("q$at", option)).performClick().assertIsSelected()
                button(at).assertIsEnabled().performClick()
                settle()
            }
            picks(0, "a")
            onNodeWithText("Question 0?").assertDoesNotExist()
            onNodeWithTag(QUESTION_DOTS_TAG).performClick()
            settle()
            onNodeWithTag(questionOptionTag("q0", "a")).assertIsSelected().performClick()
            picks(0, "b")
            picks(1, "b")
            picks(2, "b")
            assertEquals(listOf("t1" to questions.associate { it.id to WishAnswer(option = "b") }), tiles.given.toList())
            onNodeWithText("Question 2?").assertDoesNotExist()
            onNodeWithTag("$GRID_TAG:${GridKind.DETAIL}").assertExists()
            onNode(hasText(WISH) and inAskLine).assertIsDisplayed()
            onNode(hasSetTextAction() and inAskLine).assertDoesNotExist()
        }
    }

    @Test
    fun aQuestionAskedAgainDoesNotShowTheEarlierAnswers() {
        val agent = SampleAgent(DemoClock(), servesAgent = false)
        val question = WishQuestion(id = "q", text = "Question?", options = listOf(WishOption(id = "a", label = "Tea")))
        val tiles = AskedOnAnotherDevice(agent.customTiles, listOf(question))
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            val ask = closing(AskState(agent, tiles, agent.customCards, DemoClock()))
            showCardEditor(agent, ask = ask)
            settle()
            val answer = onNode(hasText("Done") and hasClickAction())
            onNodeWithTag(questionOptionTag("q", "a")).performClick()
            answer.performClick()
            settle()
            tiles.asks(DEMO_START + 2.hours)
            settle()
            onNodeWithTag(questionOptionTag("q", "a")).assertIsNotSelected()
            answer.assertIsNotEnabled()
        }
    }

    private fun onAPhoneWithAnUnansweredCard(request: TileWishView, onPacks: () -> Unit = {}, check: ComposeUiTest.(MadeCards) -> Unit) {
        val agent = SampleAgent(DemoClock(), servesAgent = false)
        val tiles = object : CustomTiles by agent.customTiles {
            override val view = MutableStateFlow(CustomTilesView(unnamed = listOf(UnnamedRequest("t1", request))))
        }
        val cards = MadeCards(CustomCard(MADE, "Made", Layout(), CardMakeup.MIX, DEMO_START + 2.hours, null), emptyList(), agent)
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            showCardEditor(agent, ask = closing(AskState(agent, tiles, cards, DemoClock())), onPacks = onPacks)
            settle()
            check(cards)
        }
    }

    @Test
    fun anUnansweredCardDoesNotHideAnOlderQuestionOnAPhone() =
        onAPhoneWithAnUnansweredCard(TileWishView.Asked(WISH, DEMO_START + 1.hours, listOf(WishQuestion(id = "q", text = "Question?")))) {
            onNodeWithText("Question?").assertIsDisplayed()
        }

    @Test
    fun anUnansweredCardDoesNotHideARequestAtWorkOnAPhone() = onAPhoneWithAnUnansweredCard(TileWishView.Waiting(WISH, DEMO_START + 1.hours)) {
        onNode(hasText(WISH) and inAskLine).assertIsDisplayed()
    }

    @Test
    fun aRequestWaitingOnAPhoneDoesNotHideTheSets() {
        var opened = 0
        onAPhoneWithAnUnansweredCard(TileWishView.Waiting(WISH, DEMO_START + 1.hours), onPacks = { opened++ }) {
            onNode(hasText(WISH) and inAskLine).assertIsDisplayed()
            onNode(setsButton).performClick()
            settle()
            assertEquals(1, opened)
        }
    }

    @Test
    fun wordsTypedUnderAPlanOnAPhoneDrawItPastAnUnansweredCard() =
        onAPhoneWithAnUnansweredCard(TileWishView.Planned(WISH, DEMO_START + 1.hours, CardPlan())) { cards ->
            onNode(askField).performTextInput("the tide")
            settle()
            onNode(hasContentDescription("Send") and inAskLine).performClick()
            settle()
            assertEquals(listOf("the tide"), cards.planWords)
        }

    @Test
    fun useTheMainCardIsNotOfferedWhileTheCardOfTheAgentStandsInANarrowWindow() {
        val useMain = runBlocking { getString(Res.string.card_editor_use_main) }
        lateinit var editor: EditorState
        withMadeCard(width = NARROW_WIDTH, layoutClass = LayoutClass.PHONE, onState = { editor = it }) { _, _ ->
            editor.select(EditorScope.Room(Sample.friends))
            waitForIdle()
            editor.editBy { it.copy(row = it.row.drop(1)) }
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
            onNodeWithText("Keep mine").assertExists()
            onNodeWithText(useMain).assertDoesNotExist()

            onNodeWithText("Keep mine").performClick()
            mainClock.advanceTimeBy(SETTLE_MS)
            waitForIdle()
            onNodeWithText(useMain).assertExists()
        }
    }
}
