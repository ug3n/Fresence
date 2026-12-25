package app.fresence.desktop.explore

import androidx.compose.animation.core.TargetBasedAnimation
import androidx.compose.animation.core.VectorConverter
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.SizeClass
import app.fresence.desktop.boundsOf
import app.fresence.desktop.checkMove
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.touch
import app.fresence.desktop.useRenderImageLoader
import app.fresence.ui.app.AppState
import app.fresence.ui.app.LocalRoutePush
import app.fresence.ui.app.PAGE_POSITION_THRESHOLD
import app.fresence.ui.app.Shell
import app.fresence.ui.platform.Platform
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Settle
import app.fresence.uikit.theme.fallbackColorScheme
import java.io.File
import kotlin.math.abs
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val DURATION_MS = 2600
private const val OPEN_AT_MS = 300
private const val CLOSE_AT_MS = 1500
private const val SLOWDOWN = 3
private const val START_NANOS = 2_000_000_000L
private const val HOLD_WAIT_MS = 800L
private const val EDITOR_PAGE = "route_Editor"
private const val OWN_NAME = "Nika"
private const val EDIT_LABEL = "Edit card"
private const val DONE_DP = 0.5f
private const val FIRST_MOVE_DP = 1f
private const val STILL_DP = 0.01f
private const val MAX_FIRST_MOVE_MS = 100

// The real Shell on the demo agent: the hold menu of the own card is open when the take starts, "Edit card" is tapped at 300 ms
// and Back at 1500 ms (`editor-entry/flow.mp4`, `flow-slow.mp4` at 3x). `flow.txt`: ms and the left edge in dp of the editor page.
// `summary.txt`: ms from the tap to the first frame where the page has moved, overshoot and time to rest of the push and of the pop, frames standing still between the first move and rest.
class EditorEntryMockups {
    init {
        useRenderImageLoader()
    }

    private class ShellPlatform : Platform by DesktopPlatform() {
        override val dynamicColors = object : DynamicColors {
            @Composable
            override fun scheme(dark: Boolean) = fallbackColorScheme(dark = true)
        }
    }

    private fun scene() = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scope = rememberCoroutineScope()
        val clock = remember { DemoClock() }
        val state = remember { AppState(SampleAgent(clock), "render", scope) {} }
        MaterialTheme {
            CompositionLocalProvider(LocalRoutePush provides Motion.route(PAGE_POSITION_THRESHOLD)) {
                Shell(state, ShellPlatform(), scope, computer = false, clock = clock)
            }
        }
    }

    private fun ImageComposeScene.boundsOfTag(tag: String) = boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == tag }

    private fun ImageComposeScene.boundsOfText(text: String) = boundsOf { it.hasText(text) }

    private fun SemanticsNode.hasText(text: String) = config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true

    private fun ImageComposeScene.holdOwnCard() {
        val at = boundsOfText(OWN_NAME)?.center ?: error("no own card")
        touch(PointerEventType.Press, at, 0)
        Thread.sleep(HOLD_WAIT_MS)
        repeat(4) { render(it * 16_000_000L).close() }
        touch(PointerEventType.Release, Offset(at.x, 4f), 0)
        settle(waitMs = 300).close()
        check(boundsOfText(EDIT_LABEL) != null) { "the hold menu did not open" }
    }

    private class Frame(val ms: Int, val left: Float?)

    private fun record(slowdown: Int): List<Frame> = scene().use { scene ->
        scene.settle(waitMs = 1000).close()
        scene.holdOwnCard()
        val frames = mutableListOf<Frame>()
        var lastMs = -1
        val name = "editor-entry/flow" + if (slowdown == 1) "" else "-slow"
        saveVideo(name, scene, DURATION_MS, slowdown = slowdown, startNanos = START_NANOS) { ms ->
            if (ms == lastMs) return@saveVideo
            if (lastMs < OPEN_AT_MS && ms >= OPEN_AT_MS) {
                val at = scene.boundsOfText(EDIT_LABEL)?.center ?: error("no $EDIT_LABEL")
                scene.touch(PointerEventType.Press, at, ms)
                scene.touch(PointerEventType.Release, at, ms)
            }
            if (lastMs < CLOSE_AT_MS && ms >= CLOSE_AT_MS) {
                val back = scene.boundsOf { node -> node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains("Back") == true }
                scene.touch(PointerEventType.Press, back?.center ?: error("no Back button"), ms)
                scene.touch(PointerEventType.Release, back.center, ms)
            }
            frames += Frame(ms, scene.boundsOfTag(EDITOR_PAGE)?.left?.div(SCALE))
            lastMs = ms
        }
        frames
    }

    private class Move(val firstMs: Int?, val doneMs: Int?, val overshootDp: Float, val stills: Int)

    private fun move(frames: List<Frame>, from: Int, to: Int, pushing: Boolean): Move {
        val part = frames.filter { it.ms in from until to }.map { it.ms to (it.left ?: WIDTH_DP.toFloat()) }
        val rest = if (pushing) 0f else WIDTH_DP.toFloat()
        val start = part.first().second
        val first = part.firstOrNull { abs(it.second - start) >= FIRST_MOVE_DP }?.first?.minus(from)
        val done = part.firstOrNull { abs(it.second - rest) <= DONE_DP }?.first?.minus(from)
        val overshoot = if (pushing) rest - part.minOf { it.second } else part.maxOf { it.second } - rest
        val moving = part.filter { it.first - from in (first ?: 0) until (done ?: 0) }
        val stills = moving.zipWithNext().count { (a, b) -> abs(a.second - b.second) < STILL_DP }
        return Move(first, done, overshoot.coerceAtLeast(0f), stills)
    }

    @Test
    fun flow() {
        val frames = record(1)
        record(SLOWDOWN)
        val dir = File(System.getProperty("render.dir"), "editor-entry").apply { mkdirs() }
        File(dir, "flow.txt").writeText(frames.joinToString("\n") { "${it.ms} ${it.left}" })
        val push = move(frames, OPEN_AT_MS, CLOSE_AT_MS, pushing = true)
        val back = move(frames, CLOSE_AT_MS, DURATION_MS, pushing = false)
        File(dir, "summary.txt").writeText(
            "open first=${push.firstMs}ms rest=${push.doneMs}ms overshoot=${"%.2f".format(push.overshootDp)}dp stills=${push.stills}\n" +
                "close first=${back.firstMs}ms rest=${back.doneMs}ms overshoot=${"%.2f".format(back.overshootDp)}dp stills=${back.stills}\n",
        )
        checkMove("editor entry", SizeClass.Large, push.overshootDp, push.doneMs)
        checkMove("editor return", SizeClass.Large, back.overshootDp, back.doneMs)
        check((push.firstMs ?: Int.MAX_VALUE) <= MAX_FIRST_MOVE_MS) { "the editor entry starts to move at ${push.firstMs} ms" }
        val revealed = frames.first { it.ms >= OPEN_AT_MS && (it.left ?: WIDTH_DP.toFloat()) < WIDTH_DP - STILL_DP }
        val firstStepDp = WIDTH_DP - checkNotNull(revealed.left)
        val oneStepDp = WIDTH_DP * TargetBasedAnimation(Motion.route(PAGE_POSITION_THRESHOLD), Float.VectorConverter, 0f, 1f)
            .getValueFromNanos(Settle.FIRST_STEP_NANOS)
        File(dir, "summary.txt").appendText(
            "open revealed at ${revealed.ms - OPEN_AT_MS}ms by ${"%.2f".format(firstStepDp)}dp, one step ${"%.2f".format(oneStepDp)}dp\n",
        )
        check(firstStepDp <= oneStepDp + DONE_DP) { "the editor entry first shows its page $firstStepDp dp in, one step is $oneStepDp dp" }
        check(push.stills == 0 && back.stills == 0) { "a frame of the editor entry or return stands still: ${push.stills}, ${back.stills}" }
    }
}
