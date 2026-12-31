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
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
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
import app.fresence.ui.onboarding.sample.sampleModel
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_more
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.card_editor_title
import app.fresence.ui.resources.packs_open
import app.fresence.ui.resources.packs_title
import app.fresence.ui.resources.sets_ask_change
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Notices
import app.fresence.uikit.rememberRunner
import fresence.content.v1.Layout
import fresence.content.v1.SavedCard
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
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
                        if (pushed) SetsPage(state, agent, TestPlatform, onTop = true, onBack = {}, inField = null)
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
    fun aTapOnAnOwnSetWithNoAskFieldPutsItOnTheCardAndLeavesThePage() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        val initial = sampleModel(DemoClock().now())
        val me = checkNotNull(initial.me)
        val content = me.content.copy(saved_cards = mapOf(OWN_SET.id to SavedCard(name = OWN_SET.name, layout = OWN_SET.layout)))
        val agent = agentWithAnOwnSet(SampleAgent(DemoClock(), initial.copy(me = me.copy(content = content))))
        var left = 0
        lateinit var state: EditorState
        setContent {
            val scope = rememberCoroutineScope()
            val runner = rememberRunner(scope)
            state = remember { closing(EditorState(agent, listOf("battery", "cpu"), null)) }
            TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                MaterialTheme { SetsPage(state, agent, TestPlatform, onTop = true, onBack = { left++ }, inField = null) }
            }
        }
        awaitStarterSets(state)
        mainClock.advanceTimeUntil(UI_WAIT_MS) { onAllNodes(hasContentDescription(OWN_SET.name)).fetchSemanticsNodes().isNotEmpty() }
        onNodeWithContentDescription(OWN_SET.name).performClick()

        mainClock.advanceTimeUntil(UI_WAIT_MS) { state.ui.layout.row.isEmpty() && state.ui.layout.detail.isEmpty() }
        assertEquals(1, left)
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
                MaterialTheme { SetsPage(state, agent, TestPlatform, onTop = true, onBack = {}, inField = { _, asked -> opened += asked }) }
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

private val OWN_SET = CustomCard("c01", "Tea", Layout(), CardMakeup.OWN, Instant.parse("2026-09-30T09:00:00Z"), null)

private fun agentWithAnOwnSet(sample: SampleAgent = SampleAgent(DemoClock())): Agent {
    val cards = object : CustomCards by sample.customCards {
        override val cards = MutableStateFlow(listOf(OWN_SET))
    }
    return object : Agent by sample {
        override val customCards = cards
    }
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
            HomeRoute.Packs -> SetsPage(state, agent, TestPlatform, onTop = pages.top == HomeRoute.Packs, onBack = pages::pop, inField = null)
            else -> Unit
        }
    }
}
