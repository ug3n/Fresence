package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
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
import app.fresence.desktop.useRenderImageLoader
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.toWire
import app.fresence.ui.model.StickerUi
import app.fresence.ui.room.sticker.StickerRow
import app.fresence.ui.room.sticker.StickerViewer
import app.fresence.uikit.LocalNow
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import okio.ByteString.Companion.toByteString
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.test.Test
import kotlin.time.Instant

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val START_NANOS = 4_000_000_000L
private const val LEAD_MS = 400
private const val OPEN_LEAD_MS = 64
private const val REST_DP = 0.5f
private const val PIXEL_ROUNDING_DP = 1f
private val Card = Rect(16f, 300f, 374f, 640f)
private val Row = Rect(260f, 604f, 358f, 668f)

private class ViewerBackFrame(val ms: Int, val top: Float?)

class StickerViewerBackMockups {
    init {
        useRenderImageLoader()
    }

    private class Run(val reach: Float) {
        val shown = mutableStateOf(true)
        val input = SceneBack()
        var closes = 0
    }

    private fun note(seed: Int, text: String, paper: Paper) = StickerUi(
        Sticker(
            id = ByteArray(STICKER_ID_BYTES) { seed.toByte() }.toByteString(),
            made_at = Instant.fromEpochSeconds(1_800_000_000).toWire(),
            paper = paper,
            items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText(text, 60, 260, 150, 0))),
        ),
        "Maya",
    )

    private fun scene(run: Run) = ImageComposeScene(WIDTH_DP, HEIGHT_DP, Density(1f)) {
        val scheme = fallbackColorScheme(true)
        val dispatcher = checkNotNull(LocalNavigationEventDispatcherOwner.current).navigationEventDispatcher
        DisposableEffect(dispatcher) {
            dispatcher.addInput(run.input)
            onDispose { dispatcher.removeInput(run.input) }
        }
        CompositionLocalProvider(
            LocalNow provides remember { mutableStateOf(DEMO_START) },
            *LocalCardAmbient providesWithMedia remember { CardAmbient() },
            LocalContentColor provides scheme.onSurface,
        ) {
            MaterialTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = fresenceTypography()) {
                Box(Modifier.fillMaxSize().background(scheme.surface)) {
                    Column(Modifier.padding(24.dp)) {
                        Text("Friends", style = MaterialTheme.typography.headlineSmall)
                        repeat(8) { Text("Message $it", Modifier.padding(top = 16.dp)) }
                    }
                    Box(Modifier.offset(Card.left.dp, Card.top.dp).size(Card.width.dp, Card.height.dp).background(scheme.surfaceContainerHigh))
                    val stickers = remember {
                        listOf(note(1, "first", Paper.PAPER_BLUE), note(2, "see you at 8", Paper.PAPER_YELLOW))
                    }
                    if (!run.shown.value) {
                        Box(Modifier.offset(Row.left.dp, Row.top.dp).size(Row.width.dp, Row.height.dp)) {
                            StickerRow(stickers, Modifier.align(Alignment.TopEnd))
                        }
                    } else {
                        StickerViewer(
                            stickers,
                            start = stickers.lastIndex,
                            rowBounds = Row,
                            canTear = { true },
                            onTear = { true },
                            onClose = {
                                run.closes++
                                run.shown.value = false
                            },
                            backReach = run.reach,
                        )
                    }
                }
            }
        }
    }

    private fun ImageComposeScene.top(): Float? = boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == "pile-top" }?.top

    private fun name(reach: Float, phone: String, kind: String, opening: Boolean) = "k${(reach * 10).toInt()}-$phone-${if (opening) "open-" else ""}$kind"

    private fun record(reach: Float, phone: String, kind: String, slowdown: Int, opening: Boolean): Pair<List<ViewerBackFrame>, Float> {
        val run = Run(reach)
        val events = load("$phone/handler-$kind")
        val lead = if (opening) OPEN_LEAD_MS else LEAD_MS
        val duration = lead + events.last().atMs.toInt() + 1200
        val frames = mutableListOf<ViewerBackFrame>()
        var rest = 0f
        scene(run).use { scene ->
            repeat(90) { scene.render(START_NANOS - 3_000_000_000L + it * 16_666_667L).close() }
            rest = checkNotNull(scene.top())
            if (opening) {
                run.shown.value = false
                scene.render(START_NANOS - 1_000_000_000L).close()
                run.shown.value = true
            } else {
                repeat(10) { scene.render(START_NANOS - 1_000_000_000L + it * 16_666_667L).close() }
            }
            var sent = 0
            var lastMs = -1
            val name = name(reach, phone, kind, opening)
            saveVideo(
                "sticker-viewer-back/$name${if (slowdown == 1) "" else "-slow"}",
                scene,
                duration,
                slowdown = slowdown,
                startNanos = START_NANOS,
                frame = { frame -> if (slowdown == 1) frames += ViewerBackFrame(frame.ms, scene.top()) },
            ) { ms ->
                if (ms != lastMs) {
                    while (sent < events.size && lead + events[sent].atMs <= ms) run.input.dispatch(events[sent++])
                    lastMs = ms
                }
            }
            check(run.closes == if (kind in listOf("commit", "fling")) 1 else 0) { "$name closed ${run.closes} times" }
            if (slowdown == 1 && run.shown.value) saveMockup("sticker-viewer-back/$name-rest", scene.render(START_NANOS + duration * 1_000_000L))
        }
        return frames to rest
    }

    private fun summary(reach: Float, phone: String, kind: String, frames: List<ViewerBackFrame>, rest: Float, opening: Boolean): String {
        val lead = if (opening) OPEN_LEAD_MS else LEAD_MS
        val input = load("$phone/handler-$kind")
        val release = lead + input.last().atMs.toInt()
        val travel = Row.top - rest
        val closing = kind in listOf("commit", "fling")
        val label = name(reach, phone, kind, opening)
        val window = frames.filter { it.ms >= lead }
        val tops = window.mapNotNull { it.top }
        check(tops.max() - tops.min() > 5f) { "$label did not move" }
        val overshoot = if (closing) (tops.max() - Row.top).coerceAtLeast(0f) else (rest - tops.min()).coerceAtLeast(0f)
        val after = window.filter { it.ms >= release }
        val restFrame = if (closing) {
            after.firstOrNull { it.top == null || abs(it.top - Row.top) <= REST_DP }
        } else {
            after.getOrNull(after.indexOfLast { abs((it.top ?: rest) - rest) > REST_DP } + 1)
        }
        fun progress(ms: Int) = input.lastOrNull { it.atMs <= ms - lead && it.phase in listOf("started", "progressed") }?.progress ?: 0f
        val steps = window.zipWithNext { a, b -> if (a.top != null && b.top != null) abs(b.top - a.top) else 0f }
        val jumps = steps.indices.count { at ->
            val finger = abs(progress(window[at + 1].ms) - progress(window[at].ms)) * reach * travel
            val neighbours = maxOf(steps.getOrElse(at - 1) { 0f }, steps.getOrElse(at + 1) { 0f })
            steps[at] > 0.03f * travel && steps[at] > 2f * neighbours && steps[at] > finger + PIXEL_ROUNDING_DP
        }
        check(overshoot < 1f) { "$label overshot $overshoot dp" }
        check(jumps == 0) { "$label has $jumps discontinuities" }
        check(restFrame != null) { "$label never rested" }
        return "$label overshoot=${decimal(overshoot)}dp rest=${restFrame.ms - release}ms jumps=$jumps max_step=${decimal(steps.max())}dp"
    }

    @Test
    fun back() {
        val dir = File(System.getProperty("render.dir"), "sticker-viewer-back").apply { mkdirs() }
        val summaries = mutableListOf<String>()
        for (reach in listOf(0.4f, 0.7f)) {
            for (phone in listOf("23021RAAEG", "PJZ110")) {
                for ((kind, opening) in listOf(
                    "commit" to false,
                    "fling" to false,
                    "cancel-late" to false,
                    "cancel-5" to false,
                    "cancel-late" to true,
                )) {
                    val (frames, rest) = record(reach, phone, kind, 1, opening)
                    if (!opening) record(reach, phone, kind, 3, opening)
                    val name = name(reach, phone, kind, opening)
                    File(dir, "$name.txt").writeText("ms top_dp\n" + frames.joinToString("\n") { "${it.ms} ${it.top?.let(::decimal) ?: "-"}" })
                    summaries += summary(reach, phone, kind, frames, rest, opening)
                    File(dir, "summary.txt").writeText(summaries.joinToString("\n"))
                }
            }
        }
    }
}

private fun decimal(value: Float) = "%.2f".format(Locale.ROOT, value)
