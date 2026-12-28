@file:OptIn(InternalComposeTracingApi::class)

package app.fresence.ui.editor

import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composer
import androidx.compose.runtime.CompositionTracer
import androidx.compose.runtime.InternalComposeTracingApi
import androidx.compose.runtime.remember
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import androidx.navigation3.runtime.NavBackStack
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.ui.app.HomeRoute
import app.fresence.ui.app.MainClockTest
import app.fresence.ui.app.PAGE_POSITION_THRESHOLD
import app.fresence.ui.app.PageHost
import app.fresence.ui.app.PageStack
import app.fresence.ui.app.TileTime
import app.fresence.ui.app.WithRunner
import app.fresence.ui.warmStrings
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.withEventThreadHeld
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.setMain
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertTrue

private const val OPEN_WIDTH = 390
private const val OPEN_HEIGHT = 844
private const val EIGHT_MS = 8_000_000L
private const val SETTLE_FRAMES = 5
private const val PUSH_MS = 1200
private const val NANOS_PER_MS = 1_000_000L
private const val TOP_BAR = "app.fresence.uikit.FresenceTopBar ("
private const val WIDGET_TILE = "app.fresence.card.tile.WidgetTile ("
private const val HALF = 0.5f

private class Composed : CompositionTracer {
    var bars = 0
    var tiles = 0
    private val open = ArrayDeque<Boolean>()

    override fun isTraceInProgress() = true

    override fun traceEventStart(key: Int, dirty1: Int, dirty2: Int, info: String) {
        val tile = info.startsWith(WIDGET_TILE)
        open.addLast(tile)
        if (info.startsWith(TOP_BAR)) bars++
        if (tile && open.count { it } == 1) tiles++
    }

    override fun traceEventEnd() {
        open.removeLastOrNull()
    }

    fun take(): Pair<Int, Int> = (bars to tiles).also {
        bars = 0
        tiles = 0
    }
}

class EditorOpenFramesTest : MainClockTest() {
    private class Frame(val content: Float, val bars: Int, val tiles: Int, val barsSoFar: Int, val tilesSoFar: Int) {
        override fun toString() = "%.2f/b%d/t%d".format(content, bars, tiles)
    }

    private fun pushOnFrames(period: Long): List<Frame> = withEventThreadHeld { pushedOnFrames(period) }

    private fun pushedOnFrames(period: Long): List<Frame> {
        Dispatchers.setMain(UnconfinedTestDispatcher())
        runBlocking { warmStrings() }
        val clock = DemoClock()
        val pages = PageStack(NavBackStack<HomeRoute>(HomeRoute.Home))
        val tracer = Composed()
        val states = mutableListOf<EditorState>()
        val scene = ImageComposeScene(OPEN_WIDTH, OPEN_HEIGHT, Density(1f)) {
            WithRunner {
                TileTime(clock.now()) {
                    MaterialTheme {
                        PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) { route ->
                            if (route == HomeRoute.Editor()) {
                                val state = remember { EditorState(SampleAgent(clock), TestPlatform.builtinSources, null).also(states::add) }
                                CardEditor(state, TestPlatform, onBack = {})
                            }
                        }
                    }
                }
            }
        }
        return try {
            framesOf(scene, pages, tracer, period)
        } finally {
            states.forEach(EditorState::close)
        }
    }

    private fun framesOf(scene: ImageComposeScene, pages: PageStack<HomeRoute>, tracer: Composed, period: Long): List<Frame> = scene.use {
        var nanos = 0L
        fun frame() {
            Snapshot.sendApplyNotifications()
            scene.render(nanos).close()
            nanos += period
        }
        repeat(SETTLE_FRAMES) { frame() }
        pages.open(HomeRoute.Editor())
        Composer.setTracer(tracer)
        try {
            var bars = 0
            var tiles = 0
            List((PUSH_MS * NANOS_PER_MS / period).toInt()) {
                frame()
                val (b, t) = tracer.take()
                bars += b
                tiles += t
                Frame(pages.reveal(HomeRoute.Editor(), 1f - abs(pages.drawn(HomeRoute.Editor()))) ?: 0f, b, t, bars, tiles)
            }
        } finally {
            Composer.setTracer(null)
        }
    }

    @Test
    fun noPartOfTheEditorFirstDrawsAboveHalfContentAlpha() {
        val frames = pushOnFrames(EIGHT_MS)
        assertTrue(frames.any { it.bars > 0 } && frames.any { it.tiles > 0 }, "the editor never composes its bar and tiles: $frames")
        val loud = frames.filter { it.content > HALF && (it.bars > 0 && it.barsSoFar == it.bars || it.tiles > 0 && it.tilesSoFar == it.tiles) }
        assertTrue(loud.isEmpty(), "the bar or the first tiles first draw above $HALF content alpha: $loud of $frames")
    }
}
