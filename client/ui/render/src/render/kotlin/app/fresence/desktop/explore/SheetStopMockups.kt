package app.fresence.desktop.explore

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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.SizeClass
import app.fresence.desktop.boundsOf
import app.fresence.desktop.checkMove
import app.fresence.desktop.editorState
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.swipe
import app.fresence.desktop.touch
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
import kotlin.math.abs
import kotlin.test.Test

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val SETTLE_MS = 800L
private const val SHORT_HEIGHT_DP = 560
private const val SCROLL_DP = 200f
private const val CELL_X_DP = 60f
private const val CELL_Y_DP = 370f
private const val THROW_DURATION_MS = 2400
private const val HANDLE_GRAB_DP = 12f
private const val DONE_DP = 0.5f
private const val SLOWDOWN = 3

private class SheetTake(val name: String, val atMs: Int, val dragMs: Int, val dragDp: Float)

private val SheetTakes = listOf(SheetTake("flick up", 300, 80, -120f), SheetTake("slow pull down", 1300, 400, 100f))

// `throw.mp4` and a 3x slowed `throw-slow.mp4`: the gallery sheet flicked up by its handle, then pulled down slowly; `throw.txt` is the
// handle top in dp per frame, `summary.txt` per take: ms from the release until the sheet is within 0.5 dp, overshoot, dp moved after the release.
class SheetStopMockups {
    private val platform = DesktopPlatform()

    init {
        useRenderImageLoader()
    }

    private fun scene(heightDp: Int = HEIGHT_DP) = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (heightDp * SCALE).toInt(), Density(SCALE)) {
        val scheme = fallbackColorScheme(true)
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

    @Test
    fun collapsed() = scene().use { scene ->
        scene.settle(waitMs = SETTLE_MS)
        val cell = Offset(CELL_X_DP * SCALE, CELL_Y_DP * SCALE)
        scene.sendPointerEvent(PointerEventType.Press, cell, type = PointerType.Touch)
        scene.sendPointerEvent(PointerEventType.Release, cell, type = PointerType.Touch)
        saveMockup("sheet-stop/open", scene.settle(waitMs = SETTLE_MS))
        val handle = scene.boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == SHEET_HANDLE_TAG }?.center ?: error("no sheet handle")
        scene.swipe(handle, Offset(handle.x, HEIGHT_DP * SCALE)) { scene.settle(frames = 1, waitMs = 0) }
        saveMockup("sheet-stop/collapsed", scene.settle(waitMs = SETTLE_MS))
    }

    private fun ImageComposeScene.handleTop(): Float? = boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == SHEET_HANDLE_TAG }?.top?.div(SCALE)

    private fun record(slowdown: Int): List<Pair<Int, Float>> = scene().use { scene ->
        scene.settle(waitMs = SETTLE_MS).close()
        val x = WIDTH_DP / 2f * SCALE
        val start = scene.handleTop() ?: error("no sheet handle")
        val trace = mutableListOf<Pair<Int, Float>>()
        var lastMs = -1
        var grabbed = 0f
        val name = "sheet-stop/throw" + if (slowdown == 1) "" else "-slow"
        saveVideo(name, scene, THROW_DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
            if (ms == lastMs) return@saveVideo
            for (take in SheetTakes) {
                val into = ms - take.atMs
                fun at(dp: Float) = Offset(x, (grabbed + dp) * SCALE)
                when {
                    ms >= take.atMs && lastMs < take.atMs -> {
                        grabbed = (scene.handleTop() ?: start) + HANDLE_GRAB_DP
                        scene.touch(PointerEventType.Press, at(0f), ms)
                    }
                    into in 1..take.dragMs -> scene.touch(PointerEventType.Move, at(take.dragDp * into / take.dragMs), ms)
                    into > take.dragMs && lastMs - take.atMs <= take.dragMs -> scene.touch(PointerEventType.Release, at(take.dragDp), ms)
                }
            }
            scene.handleTop()?.let { trace += ms to it }
            lastMs = ms
        }
        trace
    }

    @Test
    fun pullAndThrow() {
        val trace = record(1)
        record(SLOWDOWN)
        File(System.getProperty("render.dir"), "sheet-stop/throw.txt").writeText(trace.joinToString("\n") { "${it.first} ${it.second}" })
        val lines = SheetTakes.map { take ->
            val release = take.atMs + take.dragMs
            val next = SheetTakes.firstOrNull { it.atMs > take.atMs }?.atMs ?: THROW_DURATION_MS
            val after = trace.filter { it.first in (release + 1) until next }
            val rest = after.last().second
            val overshoot = if (take.dragDp > 0) after.maxOf { it.second } - rest else rest - after.minOf { it.second }
            val restMs = after.firstOrNull { (ms, top) -> after.filter { it.first >= ms }.all { abs(it.second - rest) <= DONE_DP } }?.first?.minus(release)
            val moved = rest - (after.first().second)
            checkMove("editor sheet ${take.name}", SizeClass.Large, overshoot.coerceAtLeast(0f), restMs)
            "${take.name} rest=${restMs}ms overshoot=${"%.2f".format(overshoot.coerceAtLeast(0f))}dp after release=${"%.1f".format(moved)}dp"
        }
        File(System.getProperty("render.dir"), "sheet-stop/summary.txt").writeText(lines.joinToString("\n"))
    }

    @Test
    fun scrolled() = scene(SHORT_HEIGHT_DP).use { scene ->
        scene.settle(waitMs = SETTLE_MS)
        saveMockup("sheet-stop/short", scene.settle())
        val from = Offset(CELL_X_DP * SCALE, SHORT_HEIGHT_DP / 2f * SCALE)
        scene.swipe(from, Offset(from.x, from.y - SCROLL_DP * SCALE)) { scene.settle(frames = 1, waitMs = 0) }
        saveMockup("sheet-stop/short-scrolled", scene.settle(waitMs = SETTLE_MS))
    }
}
