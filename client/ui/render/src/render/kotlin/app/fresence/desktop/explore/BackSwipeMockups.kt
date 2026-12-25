package app.fresence.desktop.explore

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import androidx.navigationevent.NavigationEvent
import androidx.navigationevent.NavigationEventInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DemoClock
import app.fresence.demo.SampleAgent
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.SizeClass
import app.fresence.desktop.boundsOf
import app.fresence.desktop.checkMove
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.tapText
import app.fresence.desktop.touch
import app.fresence.desktop.useRenderImageLoader
import app.fresence.ui.app.AppState
import app.fresence.ui.app.LocalRoutePush
import app.fresence.ui.app.PAGE_POSITION_THRESHOLD
import app.fresence.ui.app.Shell
import app.fresence.ui.platform.Platform
import app.fresence.uikit.DynamicColors
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.fallbackColorScheme
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val PHONE_WIDTH_PX = 1080f
private const val SLOWDOWN = 3
private const val START_NANOS = 2_000_000_000L
private const val SETTINGS_AT_MS = 200
private const val SCROLL_AT_MS = 4300
private const val ABOUT_AT_MS = 4900
private val ScrollDown = Offset(0f, 30f)
private const val REOPEN_AT_MS = 3900
private const val DURATION_MS = 7600
private const val REST_DP = 0.5f
private const val JUMP_FLOOR_DP = 0.03f * WIDTH_DP
private const val JUMP_OVER_NEIGHBOURS = 2f

// Recorded back gestures (tools/run/android back-log, fixtures of :screens jvmTest) replayed into the real Shell on the demo agent.
private class Gesture(val fixture: String, val atMs: Int, val untilMs: Int, val page: String, val under: String)

private val Gestures = listOf(
    Gesture("PJZ110/handler-cancel-late", 900, 2300, "route_Settings", "route_Home"),
    Gesture("23021RAAEG/handler-commit", 2300, REOPEN_AT_MS, "route_Settings", "route_Home"),
    Gesture("PJZ110/handler-right-edge", 5600, DURATION_MS, "route_About", "route_Settings"),
)

private val Tags = Gestures.flatMap { listOf(it.page, it.under) }.distinct()

private fun dp(value: Float) = "%.1f".format(value)

internal class Recorded(val phase: String, val progress: Float, val edge: Int, val touchX: Float, val atMs: Long)

internal fun load(name: String): List<Recorded> {
    val text = checkNotNull(Recorded::class.java.getResource("/back-gestures/$name.txt")) { "no fixture $name" }.readText()
    val lines = text.lines().filter { it.startsWith("back_gesture_") }
    val events = lines.map { line ->
        val words = line.split(' ')
        val fields = words.drop(1).associate { it.substringBefore('=') to it.substringAfter('=') }
        Recorded(
            phase = words[0].removePrefix("back_gesture_"),
            progress = fields["progress"]?.toFloat() ?: 0f,
            edge = when (fields["edge"]) {
                "left" -> NavigationEvent.EDGE_LEFT
                "right" -> NavigationEvent.EDGE_RIGHT
                else -> NavigationEvent.EDGE_NONE
            },
            touchX = fields["touch_x"]?.toFloat() ?: 0f,
            atMs = fields.getValue("t_ms").toLong(),
        )
    }
    return events.map { Recorded(it.phase, it.progress, it.edge, it.touchX, it.atMs - events.first().atMs) }
}

internal class SceneBack : NavigationEventInput() {
    fun dispatch(event: Recorded) {
        val touchX = event.touchX * WIDTH_DP * SCALE / PHONE_WIDTH_PX
        val navigation = NavigationEvent(touchX = touchX, touchY = 0f, progress = event.progress, swipeEdge = event.edge, frameTimeMillis = event.atMs)
        when (event.phase) {
            "started" -> dispatchOnBackStarted(navigation)
            "progressed" -> dispatchOnBackProgressed(navigation)
            "cancelled" -> dispatchOnBackCancelled()
            "completed" -> dispatchOnBackCompleted()
        }
    }

    fun press() = dispatchOnBackCompleted()
}

// `back-swipe/swipe.mp4`, a 3x slowed `swipe-slow.mp4` and `swipe.txt` with the left edge in dp of each page per frame.
// The real Shell on the demo agent: Settings over Home gets a cancel past the threshold (OnePlus) and a commit (Redmi,
// progress saturates at a quarter of the width), About over Settings a commit from the right edge (OnePlus).
// summary.txt per gesture: the farthest the page moved, overshoot past its rest after the release (of the page under on a commit), ms from the release
// until it rests (0 when it was off screen at the release), and frames that jump by the rule of `tools/test/sheet motion`.
class BackSwipeMockups {
    init {
        useRenderImageLoader()
    }

    private class ShellPlatform : Platform by DesktopPlatform() {
        override val dynamicColors = object : DynamicColors {
            @Composable
            override fun scheme(dark: Boolean) = fallbackColorScheme(dark = true)
        }
    }

    private fun scene(back: SceneBack) = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scope = rememberCoroutineScope()
        val clock = remember { DemoClock() }
        val state = remember { AppState(SampleAgent(clock), "render", scope) {} }
        val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current) { "the scene has no back dispatcher" }.navigationEventDispatcher
        DisposableEffect(dispatcher) {
            dispatcher.addInput(back)
            onDispose { dispatcher.removeInput(back) }
        }
        CompositionLocalProvider(LocalRoutePush provides Motion.route(PAGE_POSITION_THRESHOLD)) {
            Shell(state, ShellPlatform(), scope, computer = false, clock = clock)
        }
    }

    private fun ImageComposeScene.pageLeftDp(tag: String): Float? =
        boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == tag }?.let { if (it.left > 0f) it.left else it.right - WIDTH_DP * SCALE }?.div(SCALE)

    private fun ImageComposeScene.tapDescription(description: String, ms: Int) {
        val at = boundsOf { it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(description) == true }?.center ?: error("no $description")
        tap(at, ms)
    }

    private fun ImageComposeScene.tap(at: Offset, ms: Int) {
        touch(PointerEventType.Press, at, ms)
        touch(PointerEventType.Release, at, ms)
    }

    private class Frame(val ms: Int, val left: Map<String, Float>)

    private fun record(slowdown: Int): List<Frame> {
        val back = SceneBack()
        val gestures = Gestures.map { it to load(it.fixture) }
        return scene(back).use { scene ->
            scene.settle(waitMs = 1000).close()
            val frames = mutableListOf<Frame>()
            val sent = gestures.map { 0 }.toMutableList()
            var lastMs = -1
            val name = if (slowdown == 1) "back-swipe/swipe" else "back-swipe/swipe-slow"
            saveVideo(name, scene, DURATION_MS, slowdown = slowdown, startNanos = START_NANOS) { ms ->
                if (ms == lastMs) return@saveVideo
                if (lastMs < SETTINGS_AT_MS && ms >= SETTINGS_AT_MS) scene.tapDescription("Settings", ms)
                if (lastMs < REOPEN_AT_MS && ms >= REOPEN_AT_MS) scene.tapDescription("Settings", ms)
                if (lastMs < SCROLL_AT_MS && ms >= SCROLL_AT_MS) {
                    val center = Offset(WIDTH_DP * SCALE / 2, HEIGHT_DP * SCALE / 2)
                    scene.sendPointerEvent(PointerEventType.Scroll, center, scrollDelta = ScrollDown, type = PointerType.Mouse)
                }
                if (lastMs < ABOUT_AT_MS && ms >= ABOUT_AT_MS) check(scene.tapText("About Fresence")) { "no About Fresence" }
                gestures.forEachIndexed { at, (gesture, events) ->
                    while (sent[at] < events.size && gesture.atMs + events[sent[at]].atMs <= ms) back.dispatch(events[sent[at]++])
                }
                frames += Frame(ms, Tags.mapNotNull { tag -> scene.pageLeftDp(tag)?.let { tag to it } }.toMap())
                lastMs = ms
            }
            frames
        }
    }

    private class Settle(val fixture: String, val line: String, val overshootDp: Float, val restMs: Int, val jumps: Int)

    private fun summary(frames: List<Frame>): List<Settle> = Gestures.map { gesture ->
        val releaseMs = gesture.atMs + load(gesture.fixture).last().atMs.toInt()
        val part = frames.filter { it.ms in gesture.atMs until gesture.untilMs }
        val page = part.mapNotNull { frame -> frame.left[gesture.page]?.let { frame.ms to it } }
        val peak = page.maxOfOrNull { abs(it.second) } ?: 0f
        val after = page.filter { it.first >= releaseMs }
        val rest = after.lastOrNull()?.second ?: 0f
        val underAfter = part.filter { it.ms >= releaseMs }.mapNotNull { it.left[gesture.under] }
        val overshoot = (if (rest == 0f) after.maxOfOrNull { -it.second } else underAfter.maxOrNull())?.coerceAtLeast(0f) ?: 0f
        val restMs = after.getOrNull(after.indexOfLast { abs(it.second - rest) > REST_DP } + 1)?.first?.minus(releaseMs) ?: 0
        val underDrawn = part.map { frame -> frame.left[gesture.under].takeIf { frame.left[gesture.page].let { it != null && it != 0f } } }
        val jumps = jumps(part.map { it.left[gesture.page] }) + jumps(underDrawn)
        val line = "${gesture.fixture} peak=${"%.1f".format(peak)}dp overshoot=${"%.2f".format(overshoot)}dp rest=${restMs}ms jumps=$jumps"
        Settle(gesture.fixture, line, overshoot, restMs, jumps)
    }

    private fun jumps(lefts: List<Float?>): Int {
        val steps = lefts.zipWithNext { a, b -> if (a != null && b != null) abs(b - a) else null }
        return steps.indices.count { at ->
            val step = steps[at] ?: return@count false
            step > JUMP_FLOOR_DP && step > JUMP_OVER_NEIGHBOURS * max(steps.getOrNull(at - 1) ?: 0f, steps.getOrNull(at + 1) ?: 0f)
        }
    }

    @Test
    fun swipe() {
        val dir = File(System.getProperty("render.dir"), "back-swipe").apply { mkdirs() }
        val frames = record(1)
        record(SLOWDOWN)
        val tags = frames.flatMap { it.left.keys }.distinct()
        File(dir, "swipe.txt").writeText(
            (listOf("ms ${tags.joinToString(" ")}") + frames.map { frame -> "${frame.ms} ${tags.joinToString(" ") { frame.left[it]?.let(::dp) ?: "-" }}" })
                .joinToString("\n"),
        )
        val settles = summary(frames)
        File(dir, "summary.txt").writeText(settles.joinToString("\n") { it.line })
        settles.forEach { checkMove(it.fixture, SizeClass.Large, it.overshootDp, it.restMs) }
        check(settles.all { it.jumps == 0 }) { "a back swipe jumps: ${settles.joinToString { it.line }}" }
    }
}
