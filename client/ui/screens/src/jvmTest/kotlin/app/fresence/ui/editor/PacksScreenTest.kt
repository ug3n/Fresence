@file:OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)

package app.fresence.ui.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation3.runtime.NavBackStack
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.Agent
import app.fresence.model.scene.CardMakeup
import app.fresence.model.scene.CustomCard
import app.fresence.model.scene.CustomCards
import app.fresence.model.scene.TilePreview
import app.fresence.model.scene.TileSize
import app.fresence.model.scene.TileVersion
import app.fresence.ui.LocalPageContext
import app.fresence.ui.Packs
import app.fresence.ui.PageContext
import app.fresence.ui.PageLoad
import app.fresence.ui.app.HomeRoute
import app.fresence.ui.app.LocalRoutePush
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.PageHost
import app.fresence.ui.app.PageStack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.UI_WAIT_MS
import app.fresence.ui.app.closing
import app.fresence.ui.app.runDesktopOnMainClock
import app.fresence.ui.editor.sets.SetsPage
import app.fresence.ui.factory.FactoryButton
import app.fresence.ui.factory.FactoryEvents
import app.fresence.ui.factory.FactoryLine
import app.fresence.ui.factory.FactoryPage
import app.fresence.ui.factory.FactoryPages
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_more
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.card_editor_title
import app.fresence.ui.resources.factory_card_send_fix
import app.fresence.ui.resources.factory_card_use
import app.fresence.ui.resources.factory_place
import app.fresence.ui.resources.factory_send
import app.fresence.ui.resources.packs_open
import app.fresence.ui.resources.packs_title
import app.fresence.ui.resources.sets_ask_change
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Notices
import app.fresence.uikit.rememberRunner
import fresence.content.v1.Layout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val CARD_GRID = "app.fresence.card.grid.CardGrid ("
private const val MOUNT_FRAMES = 20
private const val GRIDS_PER_CARD = 2
private const val CARDS_IN_SIGHT = 6

private class GridMounts : CompositionTracer {
    private var count = 0

    override fun isTraceInProgress() = true

    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
        if (info.startsWith(CARD_GRID)) count++
    }

    override fun traceEventEnd() = Unit

    fun take(): Int = count.also { count = 0 }
}

class PacksScreenTest : MainClockTest() {
    @Test
    fun noFrameOfThePushedPageComposesMoreThanOneCardAndThePageIsHeldUntilTheLast() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        val load = PageLoad()
        val mounts = GridMounts()
        val frames = mutableListOf<Pair<Int, Int>>()
        val agent = SampleAgent(DemoClock())
        var pushed by mutableStateOf(false)
        lateinit var state: EditorState
        setContent {
            val scope = rememberCoroutineScope()
            val runner = rememberRunner(scope)
            state = remember { closing(EditorState(agent, listOf("battery", "cpu"), null)) }
            TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                MaterialTheme {
                    CompositionLocalProvider(LocalPageContext provides PageContext(load)) {
                        if (pushed) SetsPage(state, agent, TestPlatform, onTop = true, onBack = {}, onOpen = { _, _ -> })
                    }
                }
            }
        }
        awaitStarterSets(state)
        waitForIdle()
        mainClock.autoAdvance = false
        Composer.setTracer(mounts)
        try {
            pushed = true
            repeat(MOUNT_FRAMES) {
                mainClock.advanceTimeByFrame()
                frames += mounts.take() to load.loading
            }
        } finally {
            Composer.setTracer(null)
        }
        val cards = minOf(Packs.count { pack -> state.sets.any { it.id == pack.id } }, CARDS_IN_SIGHT)
        assertEquals(cards * GRIDS_PER_CARD, frames.sumOf { it.first }, "the row and the detail grid of every card in sight: $frames")
        assertTrue(frames.all { it.first <= GRIDS_PER_CARD }, "a frame composes more than one card: $frames")
        assertEquals(frames.indexOfLast { it.first > 0 }, frames.indexOfFirst { it.second == 0 }, "the page is not released with its last grid: $frames")
    }

    @Test
    fun aCorrectionInTheFieldOfAPhoneLeavesOneButtonThatSendsIt() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        assertAFilledFieldOnlySends()
    }

    @Test
    fun aCorrectionInTheFieldOfAComputerLeavesOneButtonThatSendsIt() = runDesktopOnMainClock(COMPUTER_WIDTH, COMPUTER_HEIGHT) {
        assertAFilledFieldOnlySends()
    }

    @Test
    fun wordsInTheFieldOfATileOnAPhoneLeaveOneButtonThatSendsThem() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        assertAFilledFieldOnlySends(madeTile(), Res.string.factory_place, Res.string.factory_send)
    }

    @Test
    fun wordsInTheFieldOfATileOnAComputerLeaveOneButtonThatSendsThem() = runDesktopOnMainClock(COMPUTER_WIDTH, COMPUTER_HEIGHT) {
        assertAFilledFieldOnlySends(madeTile(), Res.string.factory_place, Res.string.factory_send)
    }

    @Test
    fun aCardOpenedToAskForAChangeHasItsFieldFocused() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        setContent { MaterialTheme { FactoryPages(finishedCard(), "", FactoryEvents(), correcting = true) } }
        waitForIdle()
        onNode(hasSetTextAction()).assertIsFocused()
    }

    @Test
    fun aCardOpenedByATapLeavesItsFieldAlone() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        setContent { MaterialTheme { FactoryPages(finishedCard(), "", FactoryEvents()) } }
        waitForIdle()
        onNode(hasSetTextAction()).assertIsNotFocused()
    }

    @Test
    fun theMenuOfAnOwnSetAsksForAChangeAndATapOnlyOpensIt() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        val agent = agentWithAnOwnSet()
        val opened = mutableListOf<Boolean>()
        lateinit var state: EditorState
        setContent {
            val scope = rememberCoroutineScope()
            val runner = rememberRunner(scope)
            state = remember { closing(EditorState(agent, listOf("battery", "cpu"), null)) }
            TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                MaterialTheme { SetsPage(state, agent, TestPlatform, onTop = true, onBack = {}, onOpen = { _, asked -> opened += asked }) }
            }
        }
        awaitStarterSets(state)
        val menu = runBlocking { getString(Res.string.action_more) }
        val ask = runBlocking { getString(Res.string.sets_ask_change) }
        waitUntil("an own set is listed", UI_WAIT_MS) { onAllNodes(hasContentDescription(menu)).fetchSemanticsNodes().isNotEmpty() }
        onAllNodes(hasContentDescription(menu)).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        waitUntil("the menu is open", UI_WAIT_MS) { onAllNodes(hasText(ask)).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithText(ask).performClick()
        waitForIdle()
        onNodeWithContentDescription("Tea").performClick()
        waitForIdle()
        assertEquals(listOf(true, false), opened)
    }

    @Test
    fun theButtonOpensTheSetsAndAReadyOneReplacesTheCardAndReturnsToTheEditor() {
        val agent = SampleAgent(DemoClock())
        val text = { key: org.jetbrains.compose.resources.StringResource -> runBlocking { getString(key) } }
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Editor()))
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            lateinit var state: EditorState
            setContent {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                state = remember { closing(EditorState(agent, listOf("battery", "cpu"), null)) }
                TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                    MaterialTheme { EditorWithPacks(state, agent, pages) }
                }
            }
            awaitStarterSets(state)
            onNodeWithText(text(Res.string.packs_open)).performClick()
            waitUntil("the packs screen is open", UI_WAIT_MS) { onAllNodes(hasText(text(Res.string.packs_title))).fetchSemanticsNodes().isNotEmpty() }

            onNodeWithContentDescription(text(firstReady(state).name)).performClick()

            waitUntil("the editor is back", UI_WAIT_MS) { onAllNodes(hasText(text(Res.string.card_editor_title))).fetchSemanticsNodes().isNotEmpty() }
            val ids = state.sets.map { it.id }.toSet()
            val first = Packs.first { it.id in ids }.id
            waitUntil("the pack is on the card", UI_WAIT_MS) { state.ui.layout.withoutIds() == state.sets.first { it.id == first }.layout.withoutIds() }
            assertEquals(state.sets.first { it.id == first }.layout.withoutIds(), state.ui.layout.withoutIds())
        }
    }

    @Test
    fun theSetsPageSlidesOffOverTheEditorAndTheEditorLineOffersUndo() {
        val agent = SampleAgent(DemoClock())
        val text = { key: org.jetbrains.compose.resources.StringResource -> runBlocking { getString(key) } }
        var notices: Notices? = null
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Editor()))
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            lateinit var state: EditorState
            setContent {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                state = remember { closing(EditorState(agent, listOf("battery", "cpu"), null)) }
                notices = runner.notices
                TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                    MaterialTheme { EditorWithPacks(state, agent, pages) }
                }
            }
            awaitStarterSets(state)
            onNodeWithText(text(Res.string.packs_open)).performClick()
            waitUntil("the packs screen is open", UI_WAIT_MS) { onAllNodes(hasText(text(Res.string.packs_title))).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            mainClock.autoAdvance = false
            onNodeWithContentDescription(text(firstReady(state).name)).performSemanticsAction(SemanticsActions.OnClick)

            var leaving = 0
            repeat(LEAVE_FRAMES) {
                mainClock.advanceTimeByFrame()
                if (HomeRoute.Packs in pages.layers) {
                    leaving++
                    assertEquals(listOf(HomeRoute.Editor()), pages.entries, "the editor is the page under the leaving one")
                    val editor = onAllNodes(hasText(text(Res.string.card_editor_title))).fetchSemanticsNodes()
                    assertTrue(editor.isNotEmpty(), "the editor stands under the leaving page")
                    assertNull(notices?.shown, "no notice over the leaving page")
                }
            }
            assertTrue(leaving >= MIN_LEAVE_FRAMES, "the page leaves over several frames, not in one: $leaving")
            assertTrue(HomeRoute.Packs !in pages.layers, "the page is gone at the end")
            mainClock.autoAdvance = true
            waitUntil("the editor line offers undo", UI_WAIT_MS) { onAllNodes(hasText(text(Res.string.action_undo))).fetchSemanticsNodes().isNotEmpty() }
            assertNull(notices?.shown, "no floating notice for a taken pack")
        }
    }
}

private fun agentWithAnOwnSet(): Agent {
    val sample = SampleAgent(DemoClock())
    val cards = object : CustomCards by sample.customCards {
        override val cards = MutableStateFlow(listOf(finishedCard().card))
    }
    return object : Agent by sample {
        override val customCards = cards
    }
}

private fun finishedCard() = FactoryPage.CardDone(
    CustomCard("c01", "Tea", Layout(), CardMakeup.OWN, Instant.parse("2026-09-30T09:00:00Z"), null),
    emptyMap(),
    wish = null,
    working = false,
    button = FactoryButton.PLACE,
    needsAgent = false,
    throwing = null,
    drawers = null,
)

private fun madeTile() = FactoryPage.Stage(
    versions = listOf(TileVersion(1, "", Instant.parse("2026-09-30T09:00:00Z"))),
    shown = 1,
    line = FactoryLine.Note("Tea"),
    preview = TilePreview(),
    scenes = emptyMap(),
    size = TileSize(2, 2),
    state = null,
    tone = null,
    living = null,
    knobs = emptyList(),
    tools = emptyList(),
    tool = null,
    working = false,
    button = FactoryButton.PLACE,
    linked = true,
    approving = null,
)

private fun ComposeUiTest.assertAFilledFieldOnlySends(
    page: FactoryPage = finishedCard(),
    place: StringResource = Res.string.factory_card_use,
    sends: StringResource = Res.string.factory_card_send_fix,
) {
    var sent = 0
    var used = 0
    var text by mutableStateOf("")
    setContent { MaterialTheme { FactoryPages(page, text, FactoryEvents(onAsk = { sent++ }, onPlace = { used++ })) } }
    val use = runBlocking { getString(place) }
    val send = runBlocking { getString(sends) }
    fun named(label: String) = hasText(label) or hasContentDescription(label)
    fun offered(label: String) = onAllNodes(named(label) and isEnabled()).fetchSemanticsNodes().size

    assertEquals(1, offered(use))
    assertEquals(0, offered(send))
    text = "no clock"
    waitForIdle()
    assertEquals(0, offered(use), "Use stands beside the typed words")
    assertEquals(1, offered(send))
    onNode(named(send)).performClick()
    assertEquals(1 to 0, sent to used)
}

private fun ComposeUiTest.awaitStarterSets(state: EditorState) = waitUntil("the starter sets are loaded", UI_WAIT_MS) { state.sets.any { it.label != null } }

private fun firstReady(state: EditorState) = Packs.first { pack -> state.sets.any { it.id == pack.id } }

private const val LEAVE_FRAMES = 90
private const val COMPUTER_WIDTH = 1280
private const val COMPUTER_HEIGHT = 824
private const val MIN_LEAVE_FRAMES = 5

@Composable
private fun EditorWithPacks(state: EditorState, agent: Agent, pages: PageStack<HomeRoute>) {
    PageHost(pages, LocalRoutePush.current) { route ->
        when (route) {
            is HomeRoute.Editor -> CardEditor(
                state,
                TestPlatform,
                onBack = {},
                onPacks = { pages.open(HomeRoute.Packs) },
            )
            HomeRoute.Packs -> SetsPage(state, agent, TestPlatform, onTop = pages.top == HomeRoute.Packs, onBack = pages::pop, onOpen = { _, _ -> })
            else -> Unit
        }
    }
}
