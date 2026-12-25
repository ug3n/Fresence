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
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.PointerType
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.demo.DEMO_START
import app.fresence.desktop.DesktopPlatform
import app.fresence.desktop.SizeClass
import app.fresence.desktop.boundsOfAll
import app.fresence.desktop.checkMove
import app.fresence.desktop.jumpCount
import app.fresence.desktop.roomsHome
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.useRenderImageLoader
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.platform.LocalSeenMedia
import app.fresence.ui.platform.MemorySeenMedia
import app.fresence.ui.platform.SeenMedia
import app.fresence.ui.rooms.RoomsScreen
import app.fresence.uikit.LocalNow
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
private const val DURATION_MS = 3600
private const val BODY_TAP_MS = 400
private const val OPEN_MS = 1000
private const val CLOSE_MS = 2400
private const val BODY_SHIFT_DP = 100f
private const val CHEVRON_LABEL = "Details"
private const val REST_DP = 0.5f

class CardToggleMockups {
    private val platform = DesktopPlatform()

    init {
        useRenderImageLoader()
    }

    @Suppress("ktlint:standard:max-line-length")
    private fun scene(seen: SeenMedia? = null) = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = fallbackColorScheme(true)
        CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }) {
            MaterialTheme(colorScheme = scheme, typography = fresenceTypography()) {
                CompositionLocalProvider(
                    LocalContentColor provides scheme.onSurface,
                    LocalRunner provides rememberRunner(rememberCoroutineScope()),
                    LocalSeenMedia provides seen,
                ) {
                    Surface(Modifier.fillMaxSize(), color = scheme.surface) {
                        val scope = rememberCoroutineScope()
                        val home = remember { roomsHome(Sample.friends)(scope) }
                        RoomsScreen(home.rooms, platform, {}, {}, home.status, {}, {})
                    }
                }
            }
        }
    }

    private fun ImageComposeScene.chevrons() = boundsOfAll { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(CHEVRON_LABEL) == true
    }.sortedBy { it.top }

    private fun ImageComposeScene.chevron(lowest: Boolean = false): Rect? = if (lowest) chevrons().lastOrNull() else chevrons().firstOrNull()

    private fun ImageComposeScene.tap(at: Offset) {
        sendPointerEvent(PointerEventType.Press, at, type = PointerType.Touch)
        sendPointerEvent(PointerEventType.Release, at, type = PointerType.Touch)
    }

    private fun record(name: String, slowdown: Int, log: StringBuilder?, lowest: Boolean = false): List<Pair<Int, Float?>> = scene().use { scene ->
        val trace = mutableListOf<Pair<Int, Float?>>()
        repeat(30) { scene.render(it * 50_000_000L).close() }
        Thread.sleep(1500)
        repeat(10) { scene.render((30 + it) * 50_000_000L).close() }
        val start = scene.chevron(lowest) ?: error("no expandable card")
        val body = Offset(start.center.x - BODY_SHIFT_DP * SCALE, start.center.y)
        var lastMs = -1
        saveVideo("card-toggle/$name", scene, DURATION_MS, slowdown = slowdown, startNanos = 40 * 50_000_000L) { ms ->
            if (ms == lastMs) return@saveVideo
            fun crossed(at: Int) = lastMs < at && ms >= at
            if (!lowest && crossed(BODY_TAP_MS)) scene.tap(body)
            if (crossed(OPEN_MS) || crossed(CLOSE_MS)) scene.chevron(lowest)?.let { scene.tap(it.center) }
            if (!lowest) trace += ms to scene.chevron()?.top?.div(SCALE)
            log?.append("$ms ${if (lowest) scene.chevrons().map { it.top / SCALE } else scene.chevron()?.top?.div(SCALE)}\n")
            lastMs = ms
        }
        log?.let { File(System.getProperty("render.dir"), "card-toggle/$name.chevron.txt").writeText(it.toString()) }
        trace
    }

    @Test
    fun unseenDot() = scene(MemorySeenMedia()).use { scene ->
        scene.settle(waitMs = 1500)
        saveMockup("card-toggle/unseen-dot", scene.settle())
    }

    @Test
    fun toggle() {
        val trace = record("now", 1, StringBuilder())
        record("now-slow", 3, null)
        val dir = File(System.getProperty("render.dir"), "card-toggle")
        val moves = listOf(Triple("expand", BODY_TAP_MS, OPEN_MS), Triple("collapse", OPEN_MS, CLOSE_MS), Triple("expand again", CLOSE_MS, DURATION_MS))
        val lines = moves.map { (name, from, to) ->
            val part = trace.filter { it.first in from until to }.mapNotNull { frame -> frame.second?.let { frame.first to it } }
            val rest = part.last().second
            val rising = rest > part.first().second
            val overshoot = if (rising) part.maxOf { it.second } - rest else rest - part.minOf { it.second }
            val settled = part.firstOrNull { frame -> part.filter { it.first >= frame.first }.all { abs(it.second - rest) <= REST_DP } }
            val restMs = settled?.first?.minus(from)
            val jumps = jumpCount(part.map { it.second })
            checkMove("card $name", SizeClass.Large, overshoot.coerceAtLeast(0f), restMs)
            check(jumps == 0) { "card $name jumps $jumps times" }
            "$name overshoot ${overshoot.coerceAtLeast(0f)}dp rest ${restMs}ms jumps $jumps"
        }
        File(dir, "summary.txt").writeText(lines.joinToString("\n") + "\n")
    }

    @Test
    fun scrollsWithExpansion() {
        record("lowest", 1, StringBuilder(), lowest = true)
        record("lowest-slow", 3, null, lowest = true)
    }
}
