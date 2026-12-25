package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.compose.ui.use
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import app.fresence.desktop.boundsOf
import app.fresence.desktop.jumpCount
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.LocalRunner
import app.fresence.uikit.rememberRunner
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import java.io.File
import kotlin.math.abs
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val SLOWDOWN = 3
private const val START_NANOS = 2_000_000_000L
private const val DURATION_MS = 6200
private const val REOPEN_AT_MS = 2300
private const val REST_DP = 0.5f
private const val OVERSHOOT_LIMIT_DP = 1f
private const val BODY_TAG = "sheet_body"
private const val SHADE_X_PX = 20
private const val SHADE_Y_PX = 20
private const val JUMP_FLOOR_SHARE = 0.03f
private const val SHADE_TOLERANCE = 1

private class SheetBackVariant(val name: String)

private val SheetBackVariants = listOf(SheetBackVariant("full"))

private class SheetBackTake(val name: String, val fixture: String, val atMs: Int)

private val SheetBackTakes = listOf(
    SheetBackTake("commit", "PJZ110/handler-commit", 400),
    SheetBackTake("cancel", "PJZ110/handler-cancel-late", 3000),
    SheetBackTake("fling", "PJZ110/handler-fling", 5000),
)

private class SheetBackFrame(val ms: Int, val topDp: Float?, val shade: Int)

// `sheet-back/<variant>.mp4` and a 3x slowed `<variant>-slow.mp4`: a list sheet over a room under a recorded back gesture
// moving the sheet by the gesture progress times its height: a commit, a cancel from near the end and a fling. `<variant>.txt` has the sheet top in dp
// and the backdrop's brightness (the scrim) per frame; `summary.txt` per variant and take: the farthest the sheet moved, the overshoot after the release
// (a reversal for a commit and a fling, a pass above the rest place for a cancel), ms to rest or to leave, frames that jump by the rule of `tools/test/sheet motion`.
class SheetBackMockups {
    init {
        useRenderImageLoader()
    }

    private class Run(val shown: MutableState<Boolean>, val back: SceneBack, var dismissals: Int = 0)

    private fun scene(variant: SheetBackVariant, run: Run) = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = fallbackColorScheme(true)
        val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current) { "the scene has no back dispatcher" }.navigationEventDispatcher
        DisposableEffect(dispatcher) {
            dispatcher.addInput(run.back)
            onDispose { dispatcher.removeInput(run.back) }
        }
        MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
            CompositionLocalProvider(
                LocalContentColor provides scheme.onSurface,
                LocalRunner provides rememberRunner(rememberCoroutineScope()),
            ) {
                Column(Modifier.fillMaxSize().background(scheme.surfaceContainerLowest).padding(24.dp)) {
                    Text("Room")
                    repeat(8) { Text("Message $it", Modifier.padding(top = 16.dp)) }
                }
                if (run.shown.value) {
                    FresenceSheet(onDismiss = {
                        run.dismissals++
                        run.shown.value = false
                    }, modifier = Modifier.testTag(BODY_TAG)) {
                        Text("Lists", style = MaterialTheme.typography.titleLarge)
                        repeat(5) { Text("List $it", Modifier.padding(vertical = 8.dp)) }
                    }
                }
            }
        }
    }

    private fun ImageComposeScene.topDp(): Float? = boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == BODY_TAG }?.top?.div(SCALE)

    private fun record(variant: SheetBackVariant, slowdown: Int): Pair<List<SheetBackFrame>, Int> {
        val run = Run(mutableStateOf(true), SceneBack())
        val events = SheetBackTakes.map { load(it.fixture) }
        return scene(variant, run).use { scene ->
            scene.settle(waitMs = 1000).close()
            val frames = mutableListOf<SheetBackFrame>()
            val sent = SheetBackTakes.map { 0 }.toMutableList()
            var lastMs = -1
            var framed = -1
            var top: Float? = null
            val name = "sheet-back/${variant.name}" + if (slowdown == 1) "" else "-slow"
            saveVideo(
                name,
                scene,
                DURATION_MS,
                slowdown = slowdown,
                startNanos = START_NANOS,
                frame = { frame ->
                    if (frame.ms != framed) {
                        val at = (SHADE_Y_PX * frame.width + SHADE_X_PX) * 4
                        frames += SheetBackFrame(frame.ms, top, frame.bgra[at].toInt() and 0xff)
                        framed = frame.ms
                    }
                },
            ) { ms ->
                if (ms == lastMs) return@saveVideo
                if (lastMs < REOPEN_AT_MS && ms >= REOPEN_AT_MS) run.shown.value = true
                SheetBackTakes.forEachIndexed { at, take ->
                    while (sent[at] < events[at].size && take.atMs + events[at][sent[at]].atMs <= ms) run.back.dispatch(events[at][sent[at]++])
                }
                lastMs = ms
                top = scene.topDp()
            }
            frames to run.dismissals
        }
    }

    private class SheetBackLine(val text: String, val overshootDp: Float, val jumps: Int, val scrimFollows: Boolean)

    private fun summary(variant: SheetBackVariant, frames: List<SheetBackFrame>, dismissals: Int): List<SheetBackLine> {
        val open = frames.first().topDp ?: error("the sheet is not open at the start")
        val backdrop = frames.first().shade
        check(dismissals == 2) { "${variant.name}: onDismiss fired $dismissals times, expected once per commit and fling" }
        return SheetBackTakes.mapIndexed { at, take ->
            val next = SheetBackTakes.getOrNull(at + 1)?.atMs ?: DURATION_MS
            val releaseMs = take.atMs + load(take.fixture).last().atMs.toInt()
            val leaves = take.name != "cancel"
            val window = frames.filter { it.ms in take.atMs until next }
            val gone = window.indexOfFirst { it.ms > releaseMs && it.topDp == null }
            val part = if (leaves && gone >= 0) window.take(gone + 1) else window
            val tops = part.map { it.topDp }
            val moved = tops.filterNotNull().maxOfOrNull { it - open } ?: 0f
            val after = part.filter { it.ms >= releaseMs }
            val overshoot = if (leaves) {
                var peak = Float.NEGATIVE_INFINITY
                after.mapNotNull { it.topDp }.maxOfOrNull { top ->
                    peak = maxOf(peak, top)
                    peak - top
                } ?: 0f
            } else {
                (open - (after.mapNotNull { it.topDp }.minOrNull() ?: open)).coerceAtLeast(0f)
            }
            val restMs = if (leaves) {
                after.firstOrNull { it.topDp == null }?.ms?.minus(releaseMs)
            } else {
                after.getOrNull(after.indexOfLast { abs((it.topDp ?: open) - open) > REST_DP } + 1)?.ms?.minus(releaseMs)
            }
            val atPeak = part.maxBy { it.topDp ?: Float.NEGATIVE_INFINITY }.shade
            val end = part.last().shade
            val scrimFollows = if (leaves) end > backdrop && atPeak >= backdrop else abs(end - backdrop) <= SHADE_TOLERANCE
            val jumps = jumpCount(tops.takeWhile { it != null }, floorDp = JUMP_FLOOR_SHARE * (HEIGHT_DP - open))
            val text = "${variant.name} ${take.name} moved=${"%.1f".format(moved)}dp overshoot=${"%.2f".format(overshoot)}dp " +
                "${if (leaves) "left" else "rest"}=${restMs}ms jumps=$jumps backdrop open=$backdrop at_peak=$atPeak end=$end"
            SheetBackLine(text, overshoot, jumps, scrimFollows)
        }
    }

    @Test
    fun back() {
        val dir = File(System.getProperty("render.dir"), "sheet-back").apply { mkdirs() }
        val lines = mutableListOf<String>()
        val failures = mutableListOf<String>()
        for (variant in SheetBackVariants) {
            val (frames, dismissals) = record(variant, 1)
            record(variant, SLOWDOWN)
            File(dir, "${variant.name}.txt").writeText(
                (listOf("ms top_dp scrim") + frames.map { "${it.ms} ${it.topDp?.let { top -> "%.1f".format(top) } ?: "-"} ${it.shade}" }).joinToString("\n"),
            )
            for (line in summary(variant, frames, dismissals)) {
                lines += line.text
                if (line.overshootDp >= OVERSHOOT_LIMIT_DP) failures += "${line.text}: overshoot over $OVERSHOOT_LIMIT_DP dp"
                if (line.jumps > 0) failures += "${line.text}: jumps"
                if (!line.scrimFollows) failures += "${line.text}: the scrim does not follow the sheet"
            }
        }
        File(dir, "summary.txt").writeText(lines.joinToString("\n"))
        check(failures.isEmpty()) { failures.joinToString("\n") }
    }
}
