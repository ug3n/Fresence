package app.fresence.desktop.explore

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.media.MediaScreenLayout
import app.fresence.demo.DEMO_START
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.PostHolders
import app.fresence.desktop.RenderSeed
import app.fresence.desktop.boundsOf
import app.fresence.desktop.postHolders
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.useRenderImageLoader
import app.fresence.ui.media.PostMenuContent
import app.fresence.ui.room.MEDIA_MENU_TAG
import app.fresence.ui.room.MediaMenuShell
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fresenceTypography
import com.materialkolor.material3.dynamicColorScheme
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 1f
private const val START_NANOS = 4_000_000_000L
private const val LEAD_MS = 400
private const val TAIL_MS = 1200
private const val REST_DP = 0.5f
private const val GROW_FROM_Y = 0.3f
private const val FAB_TOP_DP = 112
private const val POSTS_LABEL = "Your posts"
private val DEPTHS = listOf(0.3f, 0.5f)

private class MenuBackFrame(val ms: Int, val height: Float?)

// `media-menu-back/k<depth>/<phone>-<kind>.mp4` (real speed) and `-slow.mp4` (3x): the open media menu over a room under a
// recorded back gesture, one folder per scrub depth k. `<name>.txt`: ms and the drawn height of the posts tile in dp (the
// menu's test tag sits outside its scale layer); `summary.txt` per depth.
class MediaMenuBackMockups {
    init {
        useRenderImageLoader()
    }

    private val platform = DesktopPlatform()

    private class Run(val holders: PostHolders) {
        val open = mutableStateOf(false)
        val input = SceneBack()
    }

    private fun scene(run: Run, depth: Float) = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = dynamicColorScheme(seedColor = RenderSeed, isDark = true)
        val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
        DisposableEffect(dispatcher) {
            dispatcher.addInput(run.input)
            onDispose { dispatcher.removeInput(run.input) }
        }
        CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                CompositionLocalProvider(LocalContentColor provides scheme.onSurface, LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                    MediaScreenLayout {
                        Surface(Modifier.fillMaxSize(), color = scheme.surface) {
                            Box(Modifier.fillMaxSize()) {
                                Text("Friends", Modifier.align(Alignment.Center))
                                MediaMenuShell(run.open.value, fabTop = FAB_TOP_DP.dp, onDismiss = { run.open.value = false }, backDepth = depth) {
                                    PostMenuContent(run.holders.post, run.holders.outbox)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    private fun ImageComposeScene.height(): Float? = boundsOf { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(POSTS_LABEL) == true
    }?.takeIf { boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == MEDIA_MENU_TAG } != null }?.height?.div(SCALE)

    private fun record(phone: String, kind: String, depth: Float, slowdown: Int): Pair<Float, List<MenuBackFrame>> {
        val job = Job()
        val run = Run(postHolders(platform)(CoroutineScope(job)))
        val events = load("$phone/handler-$kind")
        val duration = LEAD_MS + events.last().atMs.toInt() + TAIL_MS
        val frames = mutableListOf<MenuBackFrame>()
        var full = 0f
        try {
            scene(run, depth).use { scene ->
                scene.render(START_NANOS - 2_000_000_000L).close()
                run.open.value = true
                repeat(90) { scene.render(START_NANOS - 1_500_000_000L + it * 16_666_667L).close() }
                full = checkNotNull(scene.height()) { "the menu did not open" }
                var sent = 0
                var lastMs = -1
                val name = "k${(depth * 100).toInt()}/$phone-$kind"
                saveVideo(
                    "media-menu-back/$name${if (slowdown == 1) "" else "-slow"}",
                    scene,
                    duration,
                    slowdown = slowdown,
                    startNanos = START_NANOS,
                    frame = { frame -> if (slowdown == 1) frames += MenuBackFrame(frame.ms, scene.height()) },
                ) { ms ->
                    if (ms != lastMs) {
                        while (sent < events.size && LEAD_MS + events[sent].atMs <= ms) run.input.dispatch(events[sent++])
                        lastMs = ms
                    }
                }
                check(run.open.value == (kind !in listOf("commit", "fling"))) { "$name left the menu ${if (run.open.value) "open" else "closed"}" }
                if (slowdown == 1) saveMockup("media-menu-back/$name-rest", scene.render(START_NANOS + duration * 1_000_000L))
            }
        } finally {
            job.cancel()
        }
        return full to frames
    }

    private fun summary(phone: String, kind: String, depth: Float, full: Float, frames: List<MenuBackFrame>): String {
        val input = load("$phone/handler-$kind")
        val release = LEAD_MS + input.last().atMs.toInt()
        val closing = kind in listOf("commit", "fling")
        val window = frames.filter { it.ms >= LEAD_MS }
        val heights = window.mapNotNull { it.height }
        val span = full * (1f - GROW_FROM_Y)
        val deepest = full - span * depth
        val gesture = window.filter { it.ms < release }.mapNotNull { it.height }
        check(gesture.isEmpty() || gesture.min() >= deepest - REST_DP) { "$phone/$kind shrank past k=$depth: ${gesture.min()} under $deepest" }
        val overshoot = (heights.max() - full).coerceAtLeast(0f)
        val after = window.filter { it.ms >= release }
        val restFrame = if (closing) {
            after.firstOrNull { it.height == null }
        } else {
            after.getOrNull(after.indexOfLast { abs((it.height ?: 0f) - full) > REST_DP } + 1)
        }
        fun progress(ms: Int) = input.lastOrNull { it.atMs <= ms - LEAD_MS && it.phase in listOf("started", "progressed") }?.progress ?: 0f
        val steps = window.zipWithNext { a, b -> if (a.height != null && b.height != null) abs(b.height - a.height) else 0f }
        val jumps = steps.indices.count { at ->
            val finger = abs(progress(window[at + 1].ms) - progress(window[at].ms)) * span * depth
            steps[at] > 0.03f * full && steps[at] > 2f * maxOf(steps.getOrElse(at - 1) { 0f }, steps.getOrElse(at + 1) { 0f }) && steps[at] > finger + REST_DP
        }
        check(overshoot < 1f) { "$phone/$kind/k=$depth overshot $overshoot dp" }
        check(jumps == 0) { "$phone/$kind/k=$depth has $jumps discontinuities" }
        check(restFrame != null) { "$phone/$kind/k=$depth never rested" }
        val drawnAtRelease = window.lastOrNull { it.ms < release }?.height ?: full
        return "$phone $kind k=$depth deepest=${decimal(full - (gesture.minOrNull() ?: full))}dp of ${decimal(full)} at_release=${decimal(drawnAtRelease)}dp " +
            "overshoot=${decimal(overshoot)}dp rest=${restFrame.ms - release}ms jumps=$jumps max_step=${decimal(steps.maxOrNull() ?: 0f)}dp"
    }

    @Test
    fun back() {
        for (depth in DEPTHS) {
            val dir = File(System.getProperty("render.dir"), "media-menu-back/k${(depth * 100).toInt()}").apply { mkdirs() }
            val summaries = mutableListOf<String>()
            for (phone in listOf("23021RAAEG", "PJZ110")) {
                for (kind in listOf("commit", "fling", "cancel-late", "cancel-5")) {
                    val (full, frames) = record(phone, kind, depth, 1)
                    record(phone, kind, depth, 3)
                    File(dir, "$phone-$kind.txt").writeText("ms height_dp\n" + frames.joinToString("\n") { "${it.ms} ${it.height?.let(::decimal) ?: "-"}" })
                    summaries += summary(phone, kind, depth, full, frames)
                    File(dir, "summary.txt").writeText(summaries.joinToString("\n"))
                }
            }
        }
    }
}

private fun decimal(value: Float) = "%.2f".format(Locale.ROOT, value)
