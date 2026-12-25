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
import androidx.compose.ui.input.pointer.PointerEventType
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
import app.fresence.desktop.boundsOf
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.touch
import app.fresence.desktop.useRenderImageLoader
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.room.sticker.StickerDraftLayers
import app.fresence.ui.room.sticker.StickerStage
import app.fresence.ui.room.sticker.padSheetTag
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
private const val DURATION_MS = 9500
private const val REST_DP = 0.5f
private const val EDITOR_TAG = "sticker-editor-sheet"

private class EditorBackTake(val kind: String, val atMs: Int)
private val EditorBackTakes = listOf(EditorBackTake("cancel-late", 400), EditorBackTake("cancel-5", 2500), EditorBackTake("commit", 7600))
private class EditorBackFrame(val ms: Int, val top: Float?, val shade: Int, val tray: Int)

class StickerEditorBackMockups {
    init {
        useRenderImageLoader()
    }

    private class Run(fromPad: Boolean) {
        val shown: MutableState<Boolean> = mutableStateOf(true)
        val input = SceneBack()
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo", stage = if (fromPad) StickerStage.PAD else StickerStage.EDITOR)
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

    private fun SemanticsNode.editor(): SemanticsNode? =
        if (config.getOrNull(SemanticsProperties.TestTag) == EDITOR_TAG) this else children.firstNotNullOfOrNull { it.editor() }

    private fun ImageComposeScene.top(): Float? = semanticsOwners.firstNotNullOfOrNull { it.unmergedRootSemanticsNode.editor() }?.positionInRoot?.y?.div(SCALE)

    private fun record(phone: String, fromPad: Boolean, slowdown: Int, button: Boolean = false): List<EditorBackFrame> {
        val run = Run(fromPad)
        val takes = if (button) listOf(EditorBackTake("button", 400)) else EditorBackTakes
        val duration = if (button) 1400 else DURATION_MS
        val events = takes.map { load("$phone/handler-${it.kind}") }
        val frames = mutableListOf<EditorBackFrame>()
        scene(run).use { scene ->
            scene.settle().close()
            if (fromPad) {
                val at = checkNotNull(scene.boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == padSheetTag(1) }).center
                scene.touch(PointerEventType.Press, at, 1600)
                scene.touch(PointerEventType.Release, at, 1600)
                repeat(100) { scene.render(1_650_000_000L + it * 16_666_667L).close() }
            }
            check(scene.top() != null) { "editor did not open" }
            val sent = IntArray(events.size)
            var lastMs = -1
            val name = "$phone-${if (fromPad) "slide" else "no-pad"}${if (button) "-button" else ""}"
            saveVideo(
                "sticker-editor-back/$name${if (slowdown == 1) "" else "-slow"}",
                scene,
                duration,
                slowdown = slowdown,
                startNanos = START_NANOS,
                frame = { frame ->
                    if (slowdown == 1) {
                        val shade = frame.bgra[(20 * frame.width + 20) * 4].toInt() and 0xff
                        val tray = frame.bgra[((HEIGHT_DP - 90) * frame.width + 60) * 4].toInt() and 0xff
                        frames += EditorBackFrame(frame.ms, scene.top(), shade, tray)
                    }
                },
            ) { ms ->
                if (ms != lastMs) {
                    takes.forEachIndexed { at, take ->
                        while (sent[at] < events[at].size && take.atMs + events[at][sent[at]].atMs <= ms) run.input.dispatch(events[at][sent[at]++])
                    }
                    lastMs = ms
                }
            }
            check(run.closes == if (!fromPad) 1 else 0) { "$name closed the wrong layer" }
            if (fromPad) check(run.draft.handoff.stage == StickerStage.PAD) { "$name did not restore the pad" }
            if (slowdown == 1) saveMockup("sticker-editor-back/$name-rest", scene.render(START_NANOS + duration * 1_000_000L))
        }
        return frames
    }

    private fun summary(phone: String, fromPad: Boolean, frames: List<EditorBackFrame>): List<String> {
        val open = checkNotNull(frames.first().top)
        val travel = HEIGHT_DP - open
        return EditorBackTakes.mapIndexed { index, take ->
            val release = take.atMs + load("$phone/handler-${take.kind}").last().atMs.toInt()
            val end = EditorBackTakes.getOrNull(index + 1)?.atMs ?: DURATION_MS
            val window = frames.filter { it.ms in take.atMs until end }
            val after = window.filter { it.ms >= release }
            val closing = take.kind == "commit"
            val target = if (closing) HEIGHT_DP.toFloat() else open
            val tops = window.mapNotNull { it.top }
            val overshoot = if (closing) {
                (tops.maxOrNull()?.minus(target) ?: 0f).coerceAtLeast(0f)
            } else {
                (open - tops.min()).coerceAtLeast(0f)
            }
            val rest = if (closing) {
                after.firstOrNull { it.top == null }?.ms?.minus(release)
            } else {
                after.getOrNull(after.indexOfLast { abs((it.top ?: open) - open) > REST_DP } + 1)?.ms?.minus(release)
            }
            val input = load("$phone/handler-${take.kind}")
            fun progress(ms: Int) = input.lastOrNull { it.atMs <= ms - take.atMs && it.phase in listOf("started", "progressed") }?.progress ?: 0f
            val steps = window.zipWithNext { a, b -> if (a.top != null && b.top != null) abs(b.top - a.top) else 0f }
            val fingerTravel = travel
            val jumps = steps.indices.count { at ->
                val step = steps[at]
                val finger = abs(progress(window[at + 1].ms) - progress(window[at].ms)) * fingerTravel
                step > 0.03f * travel && step > 2f * maxOf(steps.getOrElse(at - 1) { 0f }, steps.getOrElse(at + 1) { 0f }) && step > finger + REST_DP
            }
            check(overshoot < 1f) { "$phone/$fromPad/${take.kind} overshot $overshoot dp" }
            check(jumps == 0) { "$phone/$fromPad/${take.kind} has $jumps discontinuities" }
            check(rest != null) { "$phone/$fromPad/${take.kind} never rested" }
            val commitBefore = window.lastOrNull { it.ms < release }
            val commitAfter = window.firstOrNull { it.ms >= release }
            val commitStep = if (closing && commitBefore != null && commitAfter != null) {
                maxOf(abs(commitAfter.shade - commitBefore.shade), abs(commitAfter.tray - commitBefore.tray))
            } else {
                0
            }
            if (closing && fromPad && phone == "23021RAAEG") {
                check(commitBefore != null && commitBefore.tray > 50) { "the pad was not visible before commit" }
                check(commitStep <= 1) { "pad or dim popped at release: $commitStep" }
            }
            val maxStep = tops.zipWithNext { a, b -> abs(b - a) }.maxOrNull() ?: 0f
            val shade = "${window.first().shade}/${window.maxBy { it.top ?: HEIGHT_DP.toFloat() }.shade}/${window.last().shade}"
            "$phone ${if (fromPad) "SLIDE" else "no-pad"} ${take.kind} overshoot=${decimal(overshoot)}dp rest=${rest}ms jumps=$jumps " +
                "max_step=${decimal(maxStep)}dp scrim=$shade commit_probe_step=$commitStep"
        }
    }

    @Test
    fun button() {
        val dir = File(System.getProperty("render.dir"), "sticker-editor-back").apply { mkdirs() }
        val lines = mutableListOf<String>()
        for (phone in listOf("23021RAAEG", "PJZ110")) {
            val frames = record(phone, true, 1, button = true)
            record(phone, true, 3, button = true)
            val moving = frames.filter { it.ms >= 400 && it.top != null }
            check(moving.size > 3) { "$phone button back removed the editor without carrying it" }
            check(moving.last().top!! > moving.first().top!!) { "$phone button back did not move down" }
            check(moving.zipWithNext().all { (a, b) -> b.top!! >= a.top!! - REST_DP }) { "$phone button back reversed" }
            val overshoot = (moving.maxOf { it.top!! } - HEIGHT_DP).coerceAtLeast(0f)
            val rest = frames.firstOrNull { it.ms > 400 && it.top == null }?.ms?.minus(400)
            check(overshoot < 1f && rest != null) { "$phone button back did not rest without overshoot" }
            File(dir, "$phone-slide-button.txt").writeText(
                "ms top_dp scrim tray\n" + frames.joinToString("\n") { "${it.ms} ${it.top?.let(::decimal) ?: "-"} ${it.shade} ${it.tray}" },
            )
            lines += "$phone SLIDE button overshoot=${decimal(overshoot)}dp rest=${rest}ms"
            File(dir, "button-summary.txt").writeText(lines.joinToString("\n"))
        }
    }

    @Test
    fun back() {
        val dir = File(System.getProperty("render.dir"), "sticker-editor-back").apply { mkdirs() }
        val summaries = mutableListOf<String>()
        for (phone in listOf("23021RAAEG", "PJZ110")) {
            for (fromPad in listOf(false, true)) {
                val frames = record(phone, fromPad, 1)
                record(phone, fromPad, 3)
                val name = "$phone-${if (fromPad) "slide" else "no-pad"}"
                File(dir, "$name.txt").writeText(
                    "ms top_dp scrim tray\n" + frames.joinToString("\n") { "${it.ms} ${it.top?.let(::decimal) ?: "-"} ${it.shade} ${it.tray}" },
                )
                summaries += summary(phone, fromPad, frames)
                File(dir, "summary.txt").writeText(summaries.joinToString("\n"))
            }
        }
    }
}

private fun decimal(value: Float) = "%.2f".format(Locale.ROOT, value)
