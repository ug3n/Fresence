package app.fresence.desktop.explore

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import androidx.navigation3.runtime.NavBackStack
import androidx.navigation3.runtime.NavKey
import app.fresence.demo.DEMO_START
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.SizeClass
import app.fresence.desktop.boundsOf
import app.fresence.desktop.checkMove
import app.fresence.desktop.editorState
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.ui.app.PAGE_POSITION_THRESHOLD
import app.fresence.ui.app.PageHost
import app.fresence.ui.app.rememberPageStack
import app.fresence.ui.editor.CardEditor
import app.fresence.ui.editor.PacksPage
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.NoticeHost
import app.fresence.uikit.Notices
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import java.io.File
import kotlin.math.abs
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val SETTLE_MS = 800L
private const val SLOWDOWN = 3
private const val DURATION_MS = 2600
private const val OPEN_MS = 300
private const val TAKE_MS = 1100
private const val REPLACE_MS = 1500
private const val DONE_DP = 0.5f
private const val PACKS_OPEN = "Choose a pack"
private const val PACKS_TITLE = "Card pack"
private const val PACKS_TAKE = "Use this pack"
private const val PACKS_REPLACE = "Replace"

private sealed interface PackRoute : NavKey {
    data object Editor : PackRoute

    data object Packs : PackRoute
}

// `packs/leave.mp4` and a 3x `leave-slow.mp4`: the card editor opens the pack page at 300 ms, "Use this pack" at 1100 ms, "Replace" at 1500 ms.
// `summary.txt`: the page's left edge per phase in dp, the overshoot and rest time of the push, the largest step of the leave and the frame of the notice.
class PackLeaveMockups {
    private val platform = DesktopPlatform()
    private var notices: Notices? = null

    init {
        useRenderImageLoader()
    }

    private fun scene() = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = fallbackColorScheme(true)
        CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                val runner = rememberRunner(rememberCoroutineScope())
                notices = runner.notices
                CompositionLocalProvider(LocalContentColor provides scheme.onSurface, LocalRunner provides runner) {
                    Surface(Modifier.fillMaxSize(), color = scheme.surface) {
                        Box(Modifier.fillMaxSize()) {
                            val scope = rememberCoroutineScope()
                            val state = remember { editorState(null, platform.builtinSources)(scope) }
                            val pages = rememberPageStack(remember { NavBackStack<PackRoute>(PackRoute.Editor) })
                            PageHost(pages, Motion.route(PAGE_POSITION_THRESHOLD)) { route ->
                                when (route) {
                                    PackRoute.Editor -> CardEditor(
                                        state,
                                        platform,
                                        onBack = {},
                                        onPacks = { pages.open(PackRoute.Packs) },
                                    )
                                    PackRoute.Packs -> PacksPage(state, platform, onTop = pages.top == PackRoute.Packs, onBack = pages::pop)
                                }
                            }
                            NoticeHost(runner.notices)
                        }
                    }
                }
            }
        }
    }

    private fun ImageComposeScene.tap(text: String) {
        val at = checkNotNull(boundsOf { it.config.getOrNull(SemanticsProperties.Text)?.any { line -> line.text == text } == true }) { "no $text" }.center
        sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
        sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch)
    }

    private fun ImageComposeScene.titleLeft(): Float? =
        boundsOf { it.config.getOrNull(SemanticsProperties.Text)?.any { line -> line.text == PACKS_TITLE } == true }?.left?.div(SCALE)

    private class Trace(val lefts: MutableList<Pair<Int, Float?>> = mutableListOf(), var noticeMs: Int? = null)

    private fun record(slowdown: Int): Trace {
        val trace = Trace()
        scene().use { scene ->
            scene.settle(waitMs = SETTLE_MS).close()
            var lastMs = -1
            val name = "packs/leave" + if (slowdown == 1) "" else "-slow"
            saveVideo(name, scene, DURATION_MS, slowdown = slowdown, realTime = true, startNanos = 1_000_000_000L) { ms ->
                if (ms == lastMs) return@saveVideo
                fun at(step: Int) = lastMs < step && ms >= step
                if (at(OPEN_MS)) scene.tap(PACKS_OPEN)
                if (at(TAKE_MS)) scene.tap(PACKS_TAKE)
                if (at(REPLACE_MS)) scene.tap(PACKS_REPLACE)
                trace.lefts += ms to scene.titleLeft()
                if (trace.noticeMs == null && notices?.shown != null) trace.noticeMs = ms
                lastMs = ms
            }
        }
        return trace
    }

    @Test
    fun takeAPack() {
        val trace = record(1)
        record(SLOWDOWN)
        val push = trace.lefts.filter { it.first in OPEN_MS until TAKE_MS }
        val atRest = push.lastOrNull { it.second != null }?.second ?: error("the pack page never opened")
        val overshoot = (-(push.mapNotNull { it.second }.minOrNull() ?: 0f)).coerceAtLeast(0f)
        val restMs = push.firstOrNull { (ms, left) ->
            left != null && push.filter { it.first >= ms }.all { abs((it.second ?: Float.MAX_VALUE) - atRest) <= DONE_DP }
        }?.first?.minus(OPEN_MS)
        checkMove("pack page push", SizeClass.Large, overshoot, restMs)
        val leave = trace.lefts.filter { it.first >= REPLACE_MS }
        val seen = leave.mapNotNull { it.second }
        val steps = seen.zipWithNext { a, b -> b - a }
        val goneMs = leave.firstOrNull { it.second == null }?.first
        val lines = listOf(
            "push rest=${restMs}ms overshoot=${"%.2f".format(overshoot)}dp",
            "leave frames=${seen.size} maxStep=${"%.1f".format(steps.maxOrNull() ?: 0f)}dp of $WIDTH_DP gone=${goneMs}ms",
            "notice=${trace.noticeMs}ms",
        )
        File(System.getProperty("render.dir"), "packs/summary.txt").writeText(lines.joinToString("\n"))
        check(seen.size >= 5) { "the pack page leaves in ${seen.size} frames" }
        check(goneMs == null || trace.noticeMs?.let { it >= goneMs } != false) { "the notice rises over the leaving page" }
    }
}
