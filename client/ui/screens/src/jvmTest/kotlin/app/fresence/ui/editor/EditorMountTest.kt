@file:OptIn(ExperimentalTestApi::class, InternalComposeTracingApi::class)

package app.fresence.ui.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.test.ComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.test.requestFocus
import app.fresence.card.tile.PhoneWindow
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.model.RoomId
import app.fresence.ui.LocalPageContext
import app.fresence.ui.PageContext
import app.fresence.ui.PageLoad
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.closing
import app.fresence.ui.app.runSkikoOnMainClock
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.warmStrings
import app.fresence.uikit.captureToImage
import app.fresence.uikit.rememberRunner
import kotlinx.coroutines.runBlocking
import org.jetbrains.compose.resources.ExperimentalResourceApi
import org.jetbrains.compose.resources.InternalResourceApi
import org.jetbrains.compose.resources.LocalResourceReader
import org.jetbrains.compose.resources.ResourceCaches
import org.jetbrains.compose.resources.ResourceReader
import org.jetbrains.compose.resources.clearBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Instant

private const val CARD_EDITOR = "app.fresence.ui.editor.CardEditor ("
private const val EDITOR = "app.fresence.ui.editor.Editor ("
private const val TOP_BAR = "app.fresence.uikit.FresenceTopBar ("
private const val QUICK_PACKS = "app.fresence.ui.editor.QuickPackHold ("
private const val EDITABLE_TILE = "app.fresence.ui.editor.EditableTile ("
private const val WIDGET_TILE = "app.fresence.card.tile.WidgetTile ("
private const val PACK_TITLES = "app.fresence.ui.editor.rememberQuickPacks ("
private val TRACED = listOf(CARD_EDITOR, EDITOR, TOP_BAR, QUICK_PACKS, PACK_TITLES, EDITABLE_TILE, WIDGET_TILE)
private const val FRAMES = 32
private const val ARRIVAL_FRAMES = 16
private const val MIN_ARRIVAL_FRAMES = 4
private const val SETTLED_PIXELS = 2000
private const val FIRST_TILES_FRAMES = 2
private const val TABS = 8

private class Runs : CompositionTracer {
    val counts = mutableMapOf<String, Int>()

    override fun isTraceInProgress() = true

    private val open = ArrayDeque<Boolean>()

    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
        val tile = info.startsWith(WIDGET_TILE)
        val nested = tile && true in open
        open.addLast(tile)
        if (nested) return
        for (name in TRACED) if (info.startsWith(name)) counts[name] = (counts[name] ?: 0) + 1
    }

    override fun traceEventEnd() {
        open.removeLastOrNull()
    }

    fun take(): Map<String, Int> = counts.toMap().also { counts.clear() }
}

class EditorMountTest : MainClockTest() {
    private fun ComposeUiTest.framesOfTheMount(
        load: PageLoad? = null,
        loading: MutableList<Int> = mutableListOf(),
        room: RoomId? = null,
        onState: (EditorState) -> Unit = {},
        onFrame: () -> Unit = {},
    ): List<Map<String, Int>> {
        mainClock.autoAdvance = false
        val runs = Runs()
        Composer.setTracer(runs)
        try {
            setContent {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                val state = remember { closing(EditorState(SampleAgent(DemoClock()), TestPlatform.builtinSources, room)).also(onState) }
                TileTime(Instant.parse("2026-09-30T09:00:00Z"), app.fresence.uikit.LocalRunner provides runner) {
                    MaterialTheme {
                        CompositionLocalProvider(LocalPageContext provides PageContext(load)) {
                            CardEditor(state, TestPlatform, onBack = {})
                        }
                    }
                }
            }
            val frames = mutableListOf(runs.take())
            loading += load?.loading ?: 0
            onFrame()
            repeat(FRAMES) {
                mainClock.advanceTimeByFrame()
                frames += runs.take()
                loading += load?.loading ?: 0
                onFrame()
            }
            return frames
        } finally {
            Composer.setTracer(null)
        }
    }

    @Test
    fun noFrameOfTheMountCarriesMoreThanOneGridsShellsOrMoreThanOneTile() = runSkikoOnMainClock(PhoneWindow) {
        val frames = framesOfTheMount()
        val grids = SampleAgent(DemoClock()).layout().let { listOf(it.row.size, it.detail.size) }
        assertTrue(grids.all { it > 0 } && grids.max() > 1, "the sample card does not exercise the spread: $grids")
        assertEquals(grids.sum(), frames.sumOf { it[EDITABLE_TILE] ?: 0 }, "a tile shell is composed more than once during the mount: $frames")
        frames.forEachIndexed { i, frame ->
            assertTrue((frame[EDITABLE_TILE] ?: 0) <= grids.max(), "frame $i composes the shells of more than one grid ($grids): $frames")
            assertTrue((frame[WIDGET_TILE] ?: 0) <= 1, "frame $i composes more than one tile: $frames")
        }
        val shells = frames.indices.filter { EDITABLE_TILE in frames[it] }
        assertEquals(null, frames[shells.last()][WIDGET_TILE], "the shells of the second grid come with a tile while the page moves: $frames")
    }

    @Test
    fun thePageIsHeldUntilTheFrameThatComposesTheBarAndTheFirstTilesAndNotLoadedAgain() = runSkikoOnMainClock(PhoneWindow) {
        val loading = mutableListOf<Int>()
        val frames = framesOfTheMount(PageLoad(), loading)
        val bar = frames.indexOfFirst { TOP_BAR in it }
        val tiles = frames.indexOfFirst { WIDGET_TILE in it }
        assertTrue(bar in 1..tiles, "the bar does not arrive before the first tiles: $frames")
        val released = loading.indexOfFirst { it == 0 }
        assertEquals(tiles, released, "the page is released in frame $released, not in the first tiles' frame $tiles: $loading")
        assertTrue(loading.drop(tiles).all { it == 0 }, "the page loads again during the mount: $loading")
    }

    @OptIn(InternalResourceApi::class, ExperimentalResourceApi::class)
    private fun readsOfTheMount(warm: Boolean): List<String> {
        val reads = mutableListOf<String>()
        ResourceCaches.clearBlocking()
        if (warm) runBlocking { warmStrings() }
        runSkikoOnMainClock(PhoneWindow) {
            mainClock.autoAdvance = false
            setContent {
                val scope = rememberCoroutineScope()
                val runner = rememberRunner(scope)
                val state = remember { closing(EditorState(SampleAgent(DemoClock()), TestPlatform.builtinSources, null)) }
                val base = LocalResourceReader.current
                val reader = remember(base) {
                    object : ResourceReader by base {
                        override suspend fun readPart(path: String, offset: Long, size: Long): ByteArray {
                            reads += "$path@$offset"
                            return base.readPart(path, offset, size)
                        }
                    }
                }
                CompositionLocalProvider(LocalResourceReader provides reader) {
                    TileTime(Instant.parse("2026-09-30T09:00:00Z"), app.fresence.uikit.LocalRunner provides runner) {
                        MaterialTheme { CardEditor(state, TestPlatform, onBack = {}) }
                    }
                }
            }
            repeat(FRAMES) { mainClock.advanceTimeByFrame() }
        }
        return reads
    }

    @Test
    fun aColdEditorReadsItsStringsWhileItMounts() {
        assertTrue(readsOfTheMount(warm = false).isNotEmpty())
    }

    @Test
    fun onceWarmedTheEditorReadsNoStringWhileItMounts() {
        assertEquals(emptyList(), readsOfTheMount(warm = true))
    }

    @Test
    fun theFrameThatComposesTheEditorComposesNoTileAndTheGridsFollowOnePartPerFrame() = runSkikoOnMainClock(PhoneWindow) {
        val frames = framesOfTheMount()
        val mount = frames.indexOfFirst { CARD_EDITOR in it }
        assertEquals(0, mount, "the editor is not composed in the first frame: $frames")
        assertEquals(null, frames[mount][EDITABLE_TILE], "tile shells composed with the editor: $frames")
        assertEquals(null, frames[mount][WIDGET_TILE], "tiles composed with the editor: $frames")
        val shells = frames.indexOfFirst { EDITABLE_TILE in it }
        val tiles = frames.indexOfFirst { WIDGET_TILE in it }
        assertTrue(shells > mount && tiles >= shells, "shells arrive in frame $shells, tiles in frame $tiles: $frames")
        assertTrue(frames.last().isEmpty(), "the editor still composes tiles $FRAMES frames after its mount: $frames")
    }

    @Test
    fun theFrameThatComposesTheEditorPageComposesNeitherTheEditorNorItsBarPacksOrTiles() = runSkikoOnMainClock(PhoneWindow) {
        val frames = framesOfTheMount()
        val composed = frames.first().keys
        assertEquals(setOf(CARD_EDITOR), composed, "the page's own frame composes more than the page: ${frames.first()}")
    }

    @Test
    fun theEditorItsBarItsPacksAndItsFirstTilesComposeInFramesOfTheirOwn() = runSkikoOnMainClock(PhoneWindow) {
        val frames = framesOfTheMount()
        val parts = listOf(EDITOR, TOP_BAR, QUICK_PACKS, EDITABLE_TILE)
        frames.forEachIndexed { i, frame ->
            assertTrue(parts.count { it in frame } <= 1, "frame $i composes more than one of the editor, its bar, its packs and its tiles: $frames")
        }
        assertTrue(parts.all { part -> frames.any { part in it } }, "a part never composes: $frames")
        val last = frames.indexOfLast { WIDGET_TILE in it }
        assertTrue(frames.indexOfFirst { QUICK_PACKS in it } > last, "the packs button composes before the last tiles ($last): $frames")
    }

    @Test
    fun thePackTitlesAreBuiltOnlyInTheFrameThatComposesThePacksButton() = runSkikoOnMainClock(PhoneWindow) {
        val frames = framesOfTheMount()
        val packs = frames.indexOfFirst { QUICK_PACKS in it }
        val titles = frames.indices.filter { PACK_TITLES in frames[it] }
        assertTrue(packs > 0 && titles.isNotEmpty(), "the packs never compose: $frames")
        assertEquals(listOf(packs), titles, "the pack titles are built in frames $titles, the packs button composes in frame $packs: $frames")
    }

    @Test
    fun theBarsSlotKeepsItsHeightFromTheFrameTheEditorMounts() = runSkikoOnMainClock(PhoneWindow) {
        val heights = mutableListOf<Float?>()
        val frames = framesOfTheMount(onFrame = {
            heights += onAllNodesWithTag(TOP_SLOT).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.height
        })
        val mounted = frames.indexOfFirst { EDITOR in it }
        val bar = frames.indexOfFirst { TOP_BAR in it }
        assertTrue(bar > mounted, "the bar composes with the editor: $frames")
        val slot = heights.drop(mounted).filterNotNull()
        assertTrue(slot.first() > 0f, "the editor mounts with no room for the bar: $heights")
        assertEquals(setOf(slot.first()), slot.toSet(), "the bar moves what is under it when it composes: $heights")
    }

    @Test
    fun theFirstTilesShowWithinTwoFramesOfTheFirstGridMounting() = runSkikoOnMainClock(PhoneWindow) {
        val shots = mutableListOf<IntArray>()
        val shot = { shots += onRoot().captureToImage().toPixelMap().buffer.copyOf() }
        val frames = framesOfTheMount(onFrame = shot)
        val shells = frames.indexOfFirst { EDITABLE_TILE in it }
        val visible = (1 until shots.size).firstOrNull { f -> shots[f].indices.count { shots[f][it] != shots[f - 1][it] } > SETTLED_PIXELS }
        val message = "the first grid mounts in frame $shells, its tiles show in frame $visible: $frames"
        assertTrue(visible != null && visible <= shells + FIRST_TILES_FRAMES, message)
    }

    @Test
    fun aTileThatMountsAfterTheEditorFramesFadesInAndIsWholeWithinTheArrival() = runSkikoOnMainClock(PhoneWindow) {
        val shots = mutableListOf<IntArray>()
        val shot = { shots += onRoot().captureToImage().toPixelMap().buffer.copyOf() }
        val frames = framesOfTheMount(onFrame = shot)
        val lastTiles = frames.indexOfLast { WIDGET_TILE in it }
        repeat(ARRIVAL_FRAMES) {
            mainClock.advanceTimeByFrame()
            shot()
        }
        val settled = shots.last()
        fun off(frame: Int) = shots[frame].indices.count { shots[frame][it] != settled[it] }
        val unsettled = shots.indices.filter { it >= lastTiles && off(it) > SETTLED_PIXELS }
        val trace = shots.indices.map { off(it) }
        assertTrue(unsettled.size >= MIN_ARRIVAL_FRAMES, "the last tiles (frame $lastTiles) are whole within ${unsettled.size} frames: $trace")
        assertEquals(0, off(shots.lastIndex), "the tiles never settle: $trace")
        assertTrue(unsettled.last() < shots.lastIndex - 1, "the tiles are still arriving ${ARRIVAL_FRAMES} frames after the last mounts: $trace")
    }

    @Test
    fun backFromTheProfilePhotoPageDoesNotBuildTheEditorAgain() = runSkikoOnMainClock(PhoneWindow) {
        lateinit var state: EditorState
        framesOfTheMount(room = Sample.friends, onState = { state = it })
        state.editAvatar()
        assertTrue(state.avatar.ui.open, "the profile photo page does not open")
        repeat(FRAMES) { mainClock.advanceTimeByFrame() }
        val runs = Runs()
        Composer.setTracer(runs)
        try {
            state.avatar.back()
            repeat(FRAMES) { mainClock.advanceTimeByFrame() }
        } finally {
            Composer.setTracer(null)
        }
        val rebuilt = runs.take()
        assertEquals(null, rebuilt[EDITABLE_TILE], "back from the profile photo page composes the tile shells again: $rebuilt")
        assertEquals(null, rebuilt[WIDGET_TILE], "back from the profile photo page composes the tiles again: $rebuilt")
    }

    @Test
    fun theEditorUnderTheProfilePhotoPageIsNotReadByAScreenReader() = runSkikoOnMainClock(PhoneWindow) {
        lateinit var state: EditorState
        framesOfTheMount(room = Sample.friends, onState = { state = it })
        state.editAvatar()
        repeat(FRAMES) { mainClock.advanceTimeByFrame() }
        onAllNodesWithTag(TOP_SLOT).assertCountEquals(0)
        state.avatar.back()
        repeat(FRAMES) { mainClock.advanceTimeByFrame() }
        onAllNodesWithTag(TOP_SLOT).assertCountEquals(1)
    }

    @Test
    fun theKeyboardDoesNotReachTheEditorUnderTheProfilePhotoPage() = runSkikoOnMainClock(PhoneWindow) {
        lateinit var state: EditorState
        framesOfTheMount(room = Sample.friends, onState = { state = it })
        val editorButton = onAllNodes(hasAnyAncestor(hasTestTag(TOP_SLOT)) and hasClickAction()).onFirst()
        editorButton.requestFocus()
        editorButton.assertIsFocused()
        state.editAvatar()
        repeat(FRAMES) { mainClock.advanceTimeByFrame() }
        val focusedOnThePhotoPage = List(TABS) {
            onRoot().performKeyInput { pressKey(Key.Tab) }
            mainClock.advanceTimeByFrame()
            onAllNodes(isFocused()).fetchSemanticsNodes().size
        }
        assertEquals(List(TABS) { 1 }, focusedOnThePhotoPage, "Tab leaves the photo page for the hidden editor")
    }

    @Test
    fun onlyTheFirstGridsTilesArriveWholeWhileTheEditorSpreadsAndEveryTileAfterwards() {
        val shown = mutableIntStateOf(0)
        val spreads = GridSpreadPlan(listOf(4, 6), lead = 1).spreads(shown)
        assertTrue(spreads[0].arrivesWhole, "the first grid draws whole: the page's own fade covers it")
        assertTrue(!spreads[1].arrivesWhole, "the second grid's first tiles draw whole while the editor spreads instead of fading in")
        shown.intValue = GridSpreadPlan(listOf(4, 6), lead = 1).total
        assertTrue(spreads[1].arrivesWhole, "a tile composed after the spread draws whole as before")
    }
}
