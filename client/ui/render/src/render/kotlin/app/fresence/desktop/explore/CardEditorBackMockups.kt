package app.fresence.desktop.explore

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.demo.DEMO_START
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.editorState
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.ui.editor.CardEditor
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.SHEET_HANDLE_TAG
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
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
private const val SETTLE_MS = 800L
private const val REST_DP = 0.5f

private class CardSheetBackFrame(val ms: Int, val top: Float?)

class CardEditorBackMockups {
    private val platform = DesktopPlatform()

    init {
        useRenderImageLoader()
    }

    private fun scene(input: SceneBack) = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = fallbackColorScheme(true)
        val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
        DisposableEffect(dispatcher) {
            dispatcher.addInput(input)
            onDispose { dispatcher.removeInput(input) }
        }
        CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                CompositionLocalProvider(LocalContentColor provides scheme.onSurface, LocalRunner provides rememberRunner(rememberCoroutineScope())) {
                    Surface(Modifier.fillMaxSize(), color = scheme.surface) {
                        val state = remember { editorState(Sample.weekend, platform.builtinSources) }
                        CardEditor(state(rememberCoroutineScope()), platform, onBack = {}, startBrowsing = true)
                    }
                }
            }
        }
    }

    private fun SemanticsNode.handle(): SemanticsNode? =
        if (config.getOrNull(SemanticsProperties.TestTag) == SHEET_HANDLE_TAG) this else children.firstNotNullOfOrNull { it.handle() }

    private fun ImageComposeScene.handleTop(): Float? =
        semanticsOwners.firstNotNullOfOrNull { it.unmergedRootSemanticsNode.handle() }?.positionInRoot?.y?.div(SCALE)

    private fun record(phone: String, kind: String, slowdown: Int): Pair<Float, List<CardSheetBackFrame>> {
        val input = SceneBack()
        val events = load("$phone/handler-$kind")
        val duration = LEAD_MS + events.last().atMs.toInt() + TAIL_MS
        val frames = mutableListOf<CardSheetBackFrame>()
        return scene(input).use { scene ->
            scene.settle(waitMs = SETTLE_MS).close()
            val rest = checkNotNull(scene.handleTop()) { "no gallery sheet" }
            var sent = 0
            var lastMs = -1
            val name = "$phone-$kind"
            val video = "card-editor-back/$name${if (slowdown == 1) "" else "-slow"}"
            saveVideo(video, scene, duration, slowdown = slowdown, startNanos = START_NANOS, frame = { frame ->
                if (slowdown == 1) frames += CardSheetBackFrame(frame.ms, scene.handleTop())
            }) { ms ->
                if (ms != lastMs) {
                    while (sent < events.size && LEAD_MS + events[sent].atMs <= ms) input.dispatch(events[sent++])
                    lastMs = ms
                }
            }
            val closing = kind in listOf("commit", "fling")
            check((scene.handleTop() == null) == closing) { "$name ended with the sheet ${if (closing) "open" else "closed"}" }
            if (slowdown == 1) saveMockup("card-editor-back/$name-rest", scene.render(START_NANOS + duration * 1_000_000L))
            rest to frames
        }
    }

    private fun summary(phone: String, kind: String, rest: Float, frames: List<CardSheetBackFrame>): String {
        val input = load("$phone/handler-$kind")
        val release = LEAD_MS + input.last().atMs.toInt()
        val travel = HEIGHT_DP - rest
        val closing = kind in listOf("commit", "fling")
        val window = frames.filter { it.ms >= LEAD_MS }
        val tops = window.mapNotNull { it.top }
        check(tops.max() - tops.min() > 5f) { "$phone/$kind did not move the sheet" }
        val after = window.filter { it.ms >= release }
        val overshoot = if (closing) 0f else (rest - tops.min()).coerceAtLeast(0f)
        val restFrame = if (closing) {
            after.firstOrNull { it.top == null }
        } else {
            after.getOrNull(after.indexOfLast { abs((it.top ?: rest) - rest) > REST_DP } + 1)
        }
        fun progress(ms: Int) = input.lastOrNull { it.atMs <= ms - LEAD_MS && it.phase in listOf("started", "progressed") }?.progress ?: 0f
        val steps = window.zipWithNext { a, b -> if (a.top != null && b.top != null) abs(b.top - a.top) else 0f }
        val jumps = steps.indices.count { at ->
            val finger = abs(progress(window[at + 1].ms) - progress(window[at].ms)) * travel
            steps[at] > 0.03f * travel && steps[at] > 2f * maxOf(steps.getOrElse(at - 1) { 0f }, steps.getOrElse(at + 1) { 0f }) && steps[at] > finger + REST_DP
        }
        check(overshoot < 1f) { "$phone/$kind overshot $overshoot dp" }
        check(jumps == 0) { "$phone/$kind has $jumps discontinuities" }
        check(restFrame != null) { "$phone/$kind never rested" }
        val arrival = frames.indexOf(restFrame)
        val before = frames.getOrNull(arrival - 1)
        val velocity = if (before?.top != null) abs((restFrame.top ?: HEIGHT_DP.toFloat()) - before.top) * 1000 / (restFrame.ms - before.ms) else 0f
        return "$phone $kind overshoot=${decimal(overshoot)}dp rest=${restFrame.ms - release}ms " +
            "arrival_speed=${decimal(velocity)}dp/s jumps=$jumps max_step=${decimal(steps.maxOrNull() ?: 0f)}dp"
    }

    @Test
    fun back() {
        val dir = File(System.getProperty("render.dir"), "card-editor-back").apply { mkdirs() }
        val summaries = mutableListOf<String>()
        for (phone in listOf("23021RAAEG", "PJZ110")) {
            for (kind in listOf("commit", "fling", "cancel-late", "cancel-5")) {
                val (rest, frames) = record(phone, kind, 1)
                record(phone, kind, 3)
                File(dir, "$phone-$kind.txt").writeText("ms top_dp\n" + frames.joinToString("\n") { "${it.ms} ${it.top?.let(::decimal) ?: "-"}" })
                summaries += summary(phone, kind, rest, frames)
                File(dir, "summary.txt").writeText(summaries.joinToString("\n"))
            }
        }
    }
}

private fun decimal(value: Float) = "%.2f".format(Locale.ROOT, value)
