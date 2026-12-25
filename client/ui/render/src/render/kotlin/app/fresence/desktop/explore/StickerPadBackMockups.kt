package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DEMO_START
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.useRenderImageLoader
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.room.sticker.StickerDraftLayers
import app.fresence.ui.room.sticker.StickerStage
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.LocalSymbolFamily
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.resources.Res
import app.fresence.uikit.resources.material_symbols_rounded
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import org.jetbrains.compose.resources.Font
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 1f
private const val START_NANOS = 4_000_000_000L
private const val LEAD_MS = 400
private const val REST_DP = 0.5f
private const val TRAY_TAG = "sticker-pad-tray"

private class PadBackFrame(val ms: Int, val top: Float?, val shade: Int)

class StickerPadBackMockups {
    init {
        useRenderImageLoader()
    }

    private class Run {
        val shown: MutableState<Boolean> = mutableStateOf(true)
        val input = SceneBack()
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo", stage = StickerStage.PAD)
        var closes = 0
    }

    private fun scene(run: Run) = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = fallbackColorScheme(true)
        val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
        DisposableEffect(dispatcher) {
            dispatcher.addInput(run.input)
            onDispose { dispatcher.removeInput(run.input) }
        }
        val font = Font(Res.font.material_symbols_rounded)
        CompositionLocalProvider(
            LocalNow provides remember { mutableStateOf(DEMO_START) },
            *LocalCardAmbient providesWithMedia remember { CardAmbient() },
            LocalSymbolFamily provides remember(font) { FontFamily(font) },
            LocalRunner provides rememberRunner(rememberCoroutineScope()),
            LocalContentColor provides scheme.onSurface,
        ) {
            MaterialTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = fresenceTypography()) {
                Box(Modifier.fillMaxSize().background(scheme.surface)) {
                    Column(Modifier.padding(24.dp)) {
                        Text("Friends", style = MaterialTheme.typography.headlineSmall)
                        repeat(8) { Text("Message $it", Modifier.padding(top = 16.dp)) }
                    }
                    if (run.shown.value) {
                        StickerDraftLayers(
                            run.draft,
                            onStick = { _, _ -> true },
                            onClose = {
                                run.closes++
                                run.shown.value = false
                            },
                            warmup = {},
                        )
                    }
                }
            }
        }
    }

    private fun SemanticsNode.tray(): SemanticsNode? =
        if (config.getOrNull(SemanticsProperties.TestTag) == TRAY_TAG) this else children.firstNotNullOfOrNull { it.tray() }

    private fun ImageComposeScene.top(): Float? = semanticsOwners.firstNotNullOfOrNull { it.unmergedRootSemanticsNode.tray() }?.positionInRoot?.y?.div(SCALE)

    private fun record(phone: String, kind: String, slowdown: Int, opening: Boolean = false): List<PadBackFrame> {
        val run = Run()
        val events = load("$phone/handler-$kind")
        val lead = if (opening) 64 else LEAD_MS
        val duration = lead + events.last().atMs.toInt() + 1200
        val frames = mutableListOf<PadBackFrame>()
        scene(run).use { scene ->
            if (!opening) repeat(90) { scene.render(START_NANOS - 1_500_000_000L + it * 16_666_667L).close() }
            var sent = 0
            var lastMs = -1
            val name = "$phone-${if (opening) "open-" else ""}$kind"
            saveVideo(
                "sticker-pad-back/$name${if (slowdown == 1) "" else "-slow"}",
                scene,
                duration,
                slowdown = slowdown,
                startNanos = START_NANOS,
                frame = { frame ->
                    if (slowdown == 1) {
                        val shade = frame.bgra[(20 * frame.width + 20) * 4].toInt() and 0xff
                        frames += PadBackFrame(frame.ms, scene.top(), shade)
                    }
                },
            ) { ms ->
                if (ms != lastMs) {
                    while (sent < events.size && lead + events[sent].atMs <= ms) run.input.dispatch(events[sent++])
                    lastMs = ms
                }
            }
            check(run.closes == if (kind in listOf("commit", "fling")) 1 else 0) { "$name closed the wrong layer" }
            check(run.draft.handoff.stage == StickerStage.PAD) { "$name changed the draft" }
            if (slowdown == 1) saveMockup("sticker-pad-back/$name-rest", scene.render(START_NANOS + duration * 1_000_000L))
        }
        return frames
    }

    private fun summary(phone: String, kind: String, frames: List<PadBackFrame>, opening: Boolean): String {
        val lead = if (opening) 64 else LEAD_MS
        val input = load("$phone/handler-$kind")
        val release = lead + input.last().atMs.toInt()
        val open = HEIGHT_DP - 144f
        val travel = 144f
        val closing = kind in listOf("commit", "fling")
        val window = frames.filter { it.ms >= lead }
        val tops = window.mapNotNull { it.top }
        check(tops.max() - tops.min() > 5f) { "$phone/$kind/$opening did not draw a moving tray" }
        val after = window.filter { it.ms >= release }
        val overshoot = if (closing) (tops.maxOrNull()?.minus(HEIGHT_DP) ?: 0f).coerceAtLeast(0f) else (open - tops.min()).coerceAtLeast(0f)
        val restFrame = if (closing) {
            after.firstOrNull { it.top == null }
        } else {
            after.getOrNull(after.indexOfLast { abs((it.top ?: open) - open) > REST_DP } + 1)
        }
        fun progress(ms: Int) = input.lastOrNull { it.atMs <= ms - lead && it.phase in listOf("started", "progressed") }?.progress ?: 0f
        val steps = window.zipWithNext { a, b -> if (a.top != null && b.top != null) abs(b.top - a.top) else 0f }
        val jumps = steps.indices.count { at ->
            val finger = abs(progress(window[at + 1].ms) - progress(window[at].ms)) * travel
            steps[at] > 0.03f * travel && steps[at] > 2f * maxOf(steps.getOrElse(at - 1) { 0f }, steps.getOrElse(at + 1) { 0f }) && steps[at] > finger + REST_DP
        }
        check(overshoot < 1f) { "$phone/$kind/$opening overshot $overshoot dp" }
        check(jumps == 0) { "$phone/$kind/$opening has $jumps discontinuities" }
        check(restFrame != null) { "$phone/$kind/$opening never rested" }
        val arrival = frames.indexOf(restFrame)
        val before = frames.getOrNull(arrival - 1)
        val velocity = if (before?.top != null) abs((restFrame.top ?: HEIGHT_DP.toFloat()) - before.top) * 1000 / (restFrame.ms - before.ms) else 0f
        return "$phone ${if (opening) "open-" else ""}$kind overshoot=${decimal(overshoot)}dp rest=${restFrame.ms - release}ms " +
            "arrival_speed=${decimal(velocity)}dp/s jumps=$jumps max_step=${decimal(steps.maxOrNull() ?: 0f)}dp"
    }

    @Test
    fun back() {
        val dir = File(System.getProperty("render.dir"), "sticker-pad-back").apply { mkdirs() }
        val summaries = mutableListOf<String>()
        for (phone in listOf("23021RAAEG", "PJZ110")) {
            for ((kind, opening) in listOf(
                "commit" to false,
                "fling" to false,
                "cancel-late" to false,
                "cancel-5" to false,
                "cancel-late" to true,
            )) {
                val frames = record(phone, kind, 1, opening)
                record(phone, kind, 3, opening)
                val name = "$phone-${if (opening) "open-" else ""}$kind"
                File(dir, "$name.txt").writeText("ms top_dp scrim\n" + frames.joinToString("\n") { "${it.ms} ${it.top?.let(::decimal) ?: "-"} ${it.shade}" })
                summaries += summary(phone, kind, frames, opening)
                File(dir, "summary.txt").writeText(summaries.joinToString("\n"))
            }
        }
    }
}

private fun decimal(value: Float) = "%.2f".format(Locale.ROOT, value)
