@file:OptIn(InternalComposeTracingApi::class)

package app.fresence.ui.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.platform.LayoutClass
import app.fresence.ui.warmStrings
import app.fresence.uikit.withEventThreadHeld
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.nanoseconds

private const val WINDOW_WIDTH = 1920
private const val WINDOW_HEIGHT = 1080
private const val FRAME_NANOS = 16_000_000L
private const val OPENING_FRAMES = 40
private const val TILES_PER_FRAME = 2
private const val WIDGET_TILE = "app.fresence.card.tile.WidgetTile ("
private const val THUMBNAIL = "app.fresence.ui.editor.TileThumbnail ("

private class OpeningTracer : CompositionTracer {
    var tiles = 0
    var thumbnails = 0
    private val open = ArrayDeque<Boolean>()

    override fun isTraceInProgress() = true

    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
        val tile = info.startsWith(WIDGET_TILE)
        if (tile && true !in open) tiles++
        if (info.startsWith(THUMBNAIL)) thumbnails++
        open.addLast(tile)
    }

    override fun traceEventEnd() {
        open.removeLastOrNull()
    }

    fun take() = OpeningFrame(tiles, thumbnails).also {
        tiles = 0
        thumbnails = 0
    }
}

private data class OpeningFrame(val tiles: Int, val thumbnails: Int)

private class Opening(val frames: List<OpeningFrame>, val offers: Int)

private fun SemanticsNode.offers(): Int =
    children.sumOf { it.offers() } + if (config.getOrNull(SemanticsProperties.TestTag).orEmpty().startsWith(OFFER_TILE_TAG)) 1 else 0

class EditorDesktopOpenFramesTest : MainClockTest() {
    private fun opening(): Opening {
        val scheduler = TestCoroutineScheduler()
        Dispatchers.setMain(UnconfinedTestDispatcher(scheduler))
        runBlocking { warmStrings() }
        val clock = DemoClock()
        val states = mutableListOf<EditorState>()
        val tracer = OpeningTracer()
        Composer.setTracer(tracer)
        try {
            return ImageComposeScene(WINDOW_WIDTH, WINDOW_HEIGHT, Density(1f), coroutineContext = StandardTestDispatcher(scheduler)) {
                WithRunner {
                    TileTime(clock.now()) {
                        MaterialTheme {
                            val state = remember { EditorState(SampleAgent(clock), TestPlatform.builtinSources, null).also(states::add) }
                            CardEditor(state, TestPlatform, onBack = {}, layoutClass = LayoutClass.DESKTOP)
                        }
                    }
                }
            }.use { scene ->
                val frames = List(OPENING_FRAMES) { frame ->
                    scheduler.advanceTimeBy(FRAME_NANOS.nanoseconds)
                    scheduler.runCurrent()
                    Snapshot.sendApplyNotifications()
                    scene.render(frame * FRAME_NANOS).close()
                    tracer.take()
                }
                Opening(frames, scene.semanticsOwners.sumOf { it.unmergedRootSemanticsNode.offers() })
            }
        } finally {
            Composer.setTracer(null)
            scheduler.runCurrent()
            states.forEach(EditorState::close)
        }
    }

    @Test
    fun theGalleryBesideTheCardDoesNotFreezeTheOpening() {
        val opening = withEventThreadHeld(::opening)
        val frames = opening.frames
        val thumbnails = frames.sumOf { it.thumbnails }
        assertTrue(thumbnails > TILES_PER_FRAME, "the pane shows too few thumbnails to exercise the opening: $frames")
        frames.forEachIndexed { i, frame ->
            assertTrue(frame.tiles <= TILES_PER_FRAME, "frame $i composes ${frame.tiles} tiles: $frames")
        }
        val card = SampleAgent(DemoClock()).layout().let { it.row.size + it.detail.size }
        assertEquals(card, frames.takeWhile { it.thumbnails == 0 }.sumOf { it.tiles }, "a thumbnail composes before the card is whole: $frames")
        assertEquals(opening.offers, thumbnails, "a thumbnail is composed more than once: $frames")
    }
}
