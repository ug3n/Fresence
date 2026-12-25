@file:OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)

package app.fresence.ui.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.navigation3.runtime.NavBackStack
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.LocalPageLoad
import app.fresence.ui.Packs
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
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.action_undo
import app.fresence.ui.resources.card_editor_title
import app.fresence.ui.resources.packs_open
import app.fresence.ui.resources.packs_take
import app.fresence.ui.resources.packs_title
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.Notices
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.getString
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val CARD_GRID = "app.fresence.card.grid.CardGrid ("
private const val MOUNT_FRAMES = 12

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
    fun noFrameOfThePushedPageComposesMoreThanOneGridAndThePageIsHeldUntilTheLast() = runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
        val load = PageLoad()
        val mounts = GridMounts()
        val frames = mutableListOf<Pair<Int, Int>>()
        mainClock.autoAdvance = false
        Composer.setTracer(mounts)
        try {
            setContent {
                val runner = rememberRunner(rememberCoroutineScope())
                TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                    MaterialTheme {
                        CompositionLocalProvider(LocalPageLoad provides load) {
                            PackPicker(null, TestPlatform.builtinSources, Packs.take(2), PackActions(onTake = {}, onOwn = {}))
                        }
                    }
                }
            }
            repeat(MOUNT_FRAMES) {
                frames += mounts.take() to load.loading
                mainClock.advanceTimeByFrame()
            }
        } finally {
            Composer.setTracer(null)
        }
        assertEquals(4, frames.sumOf { it.first }, "the row and the detail grid of two packs: $frames")
        assertTrue(frames.all { it.first <= 1 }, "a frame composes more than one grid: $frames")
        assertEquals(frames.indexOfLast { it.first > 0 }, frames.indexOfFirst { it.second == 0 }, "the page is not released with its last grid: $frames")
    }

    @Test
    fun theButtonOpensThePacksAndTakingOneReplacesTheCardAndReturnsToTheEditor() {
        val agent = SampleAgent(DemoClock())
        val text = { key: org.jetbrains.compose.resources.StringResource -> runBlocking { getString(key) } }
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Editor))
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            lateinit var state: EditorState
            setContent {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                state = remember { closing(EditorState(agent, listOf("battery", "cpu"), null)) }
                TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                    MaterialTheme { EditorWithPacks(state, pages) }
                }
            }
            waitUntil("the starter sets are loaded", UI_WAIT_MS) { state.sets.any { it.label != null } }
            onNodeWithText(text(Res.string.packs_open)).performClick()
            waitUntil("the packs screen is open", UI_WAIT_MS) { onAllNodes(hasText(text(Res.string.packs_title))).fetchSemanticsNodes().isNotEmpty() }

            onNodeWithText(text(Res.string.packs_take)).performClick()

            waitUntil("the editor is back", UI_WAIT_MS) { onAllNodes(hasText(text(Res.string.card_editor_title))).fetchSemanticsNodes().isNotEmpty() }
            val ids = state.sets.map { it.id }.toSet()
            val first = Packs.first { it.id in ids }.id
            waitUntil("the pack is on the card", UI_WAIT_MS) { state.ui.layout.withoutIds() == state.sets.first { it.id == first }.layout.withoutIds() }
            assertEquals(state.sets.first { it.id == first }.layout.withoutIds(), state.ui.layout.withoutIds())
        }
    }

    @Test
    fun theTakenPackSlidesOffOverTheEditorAndTheEditorLineOffersUndo() {
        val agent = SampleAgent(DemoClock())
        val text = { key: org.jetbrains.compose.resources.StringResource -> runBlocking { getString(key) } }
        var notices: Notices? = null
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Editor))
        runDesktopOnMainClock(PHONE_WIDTH, PHONE_HEIGHT) {
            lateinit var state: EditorState
            setContent {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                state = remember { closing(EditorState(agent, listOf("battery", "cpu"), null)) }
                notices = runner.notices
                TileTime(Instant.parse("2026-09-30T09:00:00Z"), LocalRunner provides runner) {
                    MaterialTheme { EditorWithPacks(state, pages) }
                }
            }
            waitUntil("the starter sets are loaded", UI_WAIT_MS) { state.sets.any { it.label != null } }
            onNodeWithText(text(Res.string.packs_open)).performClick()
            waitUntil("the packs screen is open", UI_WAIT_MS) { onAllNodes(hasText(text(Res.string.packs_title))).fetchSemanticsNodes().isNotEmpty() }
            waitForIdle()
            mainClock.autoAdvance = false
            onNodeWithText(text(Res.string.packs_take)).performSemanticsAction(SemanticsActions.OnClick)

            var leaving = 0
            repeat(LEAVE_FRAMES) {
                mainClock.advanceTimeByFrame()
                if (HomeRoute.Packs in pages.layers) {
                    leaving++
                    assertEquals(listOf(HomeRoute.Editor), pages.entries, "the editor is the page under the leaving one")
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

private const val LEAVE_FRAMES = 90
private const val MIN_LEAVE_FRAMES = 5

@Composable
private fun EditorWithPacks(state: EditorState, pages: PageStack<HomeRoute>) {
    PageHost(pages, LocalRoutePush.current) { route ->
        when (route) {
            HomeRoute.Editor -> CardEditor(
                state,
                TestPlatform,
                onBack = {},
                onPacks = { pages.open(HomeRoute.Packs) },
            )
            HomeRoute.Packs -> PacksPage(state, TestPlatform, onTop = pages.top == HomeRoute.Packs, onBack = pages::pop)
            else -> Unit
        }
    }
}
