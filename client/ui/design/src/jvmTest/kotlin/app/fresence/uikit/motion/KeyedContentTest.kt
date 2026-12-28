package app.fresence.uikit.motion

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.togetherWith
import androidx.compose.runtime.AbstractApplier
import androidx.compose.runtime.BroadcastFrameClock
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Composition
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Recomposer
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.runtime.saveable.SaveableStateRegistry
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

private const val FRAME_NANOS = 16_000_000L
private const val STOPPED_FRAMES = 60

private data class Line(val source: String, val text: String)

private object AnyTouch : ViewConfiguration {
    override val longPressTimeoutMillis = 500L
    override val doubleTapTimeoutMillis = 300L
    override val doubleTapMinTimeMillis = 40L
    override val touchSlop = 18f
}

private object NoNodes : AbstractApplier<Any>(Unit) {
    override fun insertTopDown(index: Int, instance: Any) = Unit
    override fun insertBottomUp(index: Int, instance: Any) = Unit
    override fun remove(index: Int, count: Int) = Unit
    override fun move(from: Int, to: Int, count: Int) = Unit
    override fun onClear() = Unit
}

@OptIn(ExperimentalCoroutinesApi::class)
private class Screen(
    private val scope: TestScope,
    first: Line,
    saved: Map<String, List<Any?>>? = null,
    container: @Composable (Line, @Composable (Line) -> Unit) -> Unit,
) {
    val registry = SaveableStateRegistry(saved) { true }
    val opened = mutableListOf<String>()
    val line = mutableStateOf(first)
    val drawn = mutableListOf<Line>()
    private val frames = BroadcastFrameClock()
    private val recomposer = Recomposer(scope.coroutineContext + frames)
    private val composition = Composition(NoNodes, recomposer)
    private var time = 0L

    init {
        scope.launch(frames, start = CoroutineStart.UNDISPATCHED) { recomposer.runRecomposeAndApplyChanges() }
        composition.setContent {
            CompositionLocalProvider(
                LocalDensity provides Density(1f),
                LocalLayoutDirection provides LayoutDirection.Ltr,
                LocalViewConfiguration provides AnyTouch,
                LocalSaveableStateRegistry provides registry,
            ) {
                container(line.value) { shown ->
                    val first = rememberSaveable { shown.text }
                    remember { opened += first }
                    SideEffect { drawn += shown }
                }
            }
        }
        frames(5)
    }

    fun stop() = recomposer.pauseCompositionFrameClock()

    /** How many of the [count] frames had something to recompose. */
    fun frames(count: Int): Int = (1..count).count {
        Snapshot.sendApplyNotifications()
        scope.runCurrent()
        val busy = recomposer.hasPendingWork
        time += FRAME_NANOS
        frames.sendFrame(time)
        scope.runCurrent()
        busy
    }

    fun close() {
        composition.dispose()
        recomposer.cancel()
    }
}

class KeyedContentTest {
    private val cut = EnterTransition.None togetherWith ExitTransition.None

    private fun TestScope.keyed(text: String = "1 min ago", saved: Map<String, List<Any?>>? = null) = Screen(this, Line("seen", text), saved) { line, content ->
        KeyedContent(line, { it.source }, transitionSpec = { cut }, label = "line") { content(it) }
    }

    @Test
    fun aStoppedScreenRestsAfterAChangeUnderOneKey() = runTest {
        val screen = keyed()
        screen.stop()
        screen.line.value = Line("seen", "2 min ago")
        val busy = screen.frames(STOPPED_FRAMES)
        assertEquals(Line("seen", "2 min ago"), screen.drawn.last())
        assertTrue(busy <= 2, "$busy of $STOPPED_FRAMES frames recomposed on a stopped screen")
        screen.close()
    }

    @Test
    fun theLibraryStillNeedsTheContainer() = runTest {
        val screen = Screen(this, Line("seen", "1 min ago")) { line, content ->
            AnimatedContent(line, transitionSpec = { cut }, contentKey = { it.source }) { content(it) }
        }
        screen.stop()
        screen.line.value = Line("seen", "2 min ago")
        assertEquals(STOPPED_FRAMES, screen.frames(STOPPED_FRAMES), "AnimatedContent rests by itself now, KeyedContent may go")
        screen.close()
    }

    @Test
    fun theLeavingContentKeepsItsLastState() = runTest {
        val screen = keyed()
        screen.line.value = Line("seen", "2 min ago")
        screen.frames(5)
        screen.drawn.clear()
        screen.line.value = Line("track", "Blue in Green")
        screen.frames(5)
        assertEquals(Line("track", "Blue in Green"), screen.drawn.last())
        assertTrue(screen.drawn.none { it.source == "seen" && it.text != "2 min ago" }, "drawn: ${screen.drawn}")
        screen.line.value = Line("seen", "3 min ago")
        screen.frames(5)
        assertEquals(Line("seen", "3 min ago"), screen.drawn.last())
        screen.close()
    }

    @Test
    fun savedStateSurvivesANewActivity() = runTest {
        val before = keyed("1 min ago")
        val saved = before.registry.performSave()
        before.close()
        val after = keyed("9 min ago", saved)
        assertEquals(listOf("1 min ago"), after.opened)
        after.close()
    }

    @Test
    fun aKeyThatReturnsMidSwapKeepsItsContent() = runTest {
        val screen = Screen(this, Line("seen", "1 min ago")) { line, content ->
            KeyedContent(line, { it.source }, transitionSpec = { cut }, label = "line") {
                transition.animateFloat({ tween(300) }) { state -> if (state == EnterExitState.Visible) 1f else 0f }
                content(it)
            }
        }
        screen.line.value = Line("track", "Blue in Green")
        screen.frames(5)
        screen.line.value = Line("seen", "2 min ago")
        screen.frames(STOPPED_FRAMES)
        assertEquals(listOf("1 min ago", "Blue in Green"), screen.opened)
        assertEquals(Line("seen", "2 min ago"), screen.drawn.last())
        screen.close()
    }
}
