package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.SceneClock
import app.fresence.desktop.boundsOfAll
import app.fresence.desktop.editorState
import app.fresence.desktop.saveLayout
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.touch
import app.fresence.desktop.useRenderImageLoader
import app.fresence.ui.editor.CardEditor
import app.fresence.ui.editor.EditorScope
import app.fresence.ui.editor.GRID_TILE_TAG
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import java.util.Locale
import kotlin.test.Test

private const val W = 390
private const val H = 844
private const val PX = 2f
private const val FRAME = 16_666_667L
private const val DOWN_MS = 500
private const val DRAG_MS = 600
private const val SHOT_MS = 2000
private const val SECOND_MS = 2600
private const val TAP_MS = 90
private const val FILM_MS = 4200
private const val TILE = 2
private const val MOVED = 6
private const val HOLD_MS = 600
private const val SWIPE_MS = 200
private const val UNDO_LABEL = "Отменить"

class EditorUndoMockups {
    private val platform = DesktopPlatform()
    private var finger by mutableStateOf<Offset?>(null)

    init {
        Locale.setDefault(Locale.forLanguageTag("ru"))
        useRenderImageLoader()
    }

    @Composable
    private fun Screen(dark: Boolean) {
        val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = dark)
        CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                CompositionLocalProvider(LocalContentColor provides scheme.onSurface, LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                    Surface(Modifier.fillMaxSize(), color = scheme.surface) {
                        val scope = rememberCoroutineScope()
                        val state = remember { editorState(Sample.friends, platform.builtinSources)(scope).also { it.select(EditorScope.Main) } }
                        CardEditor(state, platform, onBack = {})
                        finger?.let {
                            val at = Modifier.offset((it.x / PX).dp - 20.dp, (it.y / PX).dp - 20.dp)
                            Box(Modifier.fillMaxSize()) { Box(at.size(40.dp).background(scheme.onSurface.copy(alpha = 0.4f), CircleShape)) }
                        }
                    }
                }
            }
        }
    }

    private fun ImageComposeScene.tiles(): List<Rect> = boundsOfAll { it.config.getOrNull(SemanticsProperties.TestTag) == GRID_TILE_TAG }

    private fun ImageComposeScene.handle(): Rect? = boundsOfAll { it.config.getOrNull(SemanticsProperties.TestTag) == SHEET_HANDLE_TAG }.firstOrNull()

    private fun ImageComposeScene.undo(): Rect? = boundsOfAll { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == UNDO_LABEL } == true ||
            node.config.getOrNull(SemanticsProperties.ContentDescription)?.any { it == UNDO_LABEL } == true
    }.firstOrNull()

    private fun Rect.inDp() = "${(left / PX).toInt()},${(top / PX).toInt()} ${(width / PX).toInt()}x${(height / PX).toInt()}"

    private fun take(name: String, dark: Boolean, select: Boolean = true, act: (ImageComposeScene, last: Int, ms: Int) -> Unit) {
        val clock = SceneClock()
        finger = null
        ImageComposeScene((W * PX).toInt(), (H * PX).toInt(), Density(PX), coroutineContext = clock) { Screen(dark) }.use { scene ->
            var frame = 0
            fun run(count: Int) = repeat(count) { scene.render(frame++ * FRAME).close() }
            run(40)
            Thread.sleep(2000)
            run(40)
            println("TILES $name ${scene.tiles().map { it.inDp() }}")
            if (select) {
                val at = scene.tiles()[TILE].center
                scene.touch(PointerEventType.Press, at, 0)
                run(2)
                scene.touch(PointerEventType.Release, at, 40)
            }
            run(90)
            Thread.sleep(800)
            run(20)
            val path = "editor-undo/$name-${if (dark) "dark" else "light"}"
            var last = -1
            var shot = false
            saveVideo(path, scene, if (dark) FILM_MS else SHOT_MS + 100, startNanos = frame * FRAME, clock = clock) { ms ->
                act(scene, last, ms)
                if (!shot && ms >= SHOT_MS) {
                    shot = true
                    saveMockup(path, scene.render(frame * FRAME + ms * 1_000_000L))
                    saveLayout(path, scene, Density(PX))
                }
                last = ms
            }
        }
    }

    private fun ImageComposeScene.tap(at: Offset, start: Int, last: Int, ms: Int) {
        if (last < start && ms >= start) {
            finger = at
            touch(PointerEventType.Press, at, ms)
        }
        if (last < start + TAP_MS && ms >= start + TAP_MS) {
            touch(PointerEventType.Release, at, ms)
            finger = null
        }
    }

    private fun ImageComposeScene.slide(from: Offset, travel: Offset, hold: Int, over: Int, last: Int, ms: Int) {
        val moves = DOWN_MS + hold
        val end = moves + over
        when {
            last < DOWN_MS && ms >= DOWN_MS -> {
                finger = from
                touch(PointerEventType.Press, from, ms)
            }
            ms in moves + 1..end -> {
                val at = from + travel * PX * ((ms - moves).toFloat() / over)
                finger = at
                touch(PointerEventType.Move, at, ms)
            }
            last in DOWN_MS..end && ms > end -> {
                touch(PointerEventType.Release, from + travel * PX, ms)
                finger = null
            }
        }
    }

    private fun dragThenUndo(
        name: String,
        dark: Boolean,
        hold: Int,
        select: Boolean,
        travel: Offset = Offset(92f, 0f),
        over: Int = DRAG_MS,
        from: (List<Rect>) -> Offset,
    ) {
        var start = Offset.Zero
        var undo = Offset.Zero
        take(name, dark, select) { scene, last, ms ->
            if (last < DOWN_MS && ms >= DOWN_MS) start = from(scene.tiles())
            scene.slide(start, travel, hold, over, last, ms)
            if (last < SECOND_MS && ms >= SECOND_MS) undo = checkNotNull(scene.undo()) { "$name has no undo" }.center
            scene.tap(undo, SECOND_MS, last, ms)
        }
    }

    @Test
    fun resize() {
        for (dark in listOf(true, false)) dragThenUndo("resize", dark, hold = 0, select = true) { Offset(it[TILE].right, it[TILE].center.y) }
    }

    @Test
    fun move() = dragThenUndo("move", dark = true, hold = HOLD_MS, select = false) { it[MOVED].center }

    @Test
    fun remove() = dragThenUndo("remove", dark = true, hold = 0, select = true, Offset.Zero, TAP_MS) {
        it[TILE].topRight + Offset(-7f, 7f) * PX
    }

    @Test
    fun handle() {
        var at = Offset.Zero
        take("handle", dark = true) { scene, last, ms ->
            if (last < DOWN_MS && ms >= DOWN_MS) at = checkNotNull(scene.handle()).center
            scene.tap(at, DOWN_MS, last, ms)
        }
    }

    @Test
    fun swipe() = take("swipe", dark = true) { scene, last, ms ->
        scene.slide(Offset(300f, 610f) * PX, Offset(0f, 150f), hold = 0, SWIPE_MS, last, ms)
    }
}
