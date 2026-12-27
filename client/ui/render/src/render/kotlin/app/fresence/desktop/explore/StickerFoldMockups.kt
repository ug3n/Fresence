package app.fresence.desktop.explore

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.use
import app.fresence.card.sticker.StickerPapers
import app.fresence.card.sticker.tonedPaper
import app.fresence.card.tile.CardAmbient
import app.fresence.card.tile.LocalCardAmbient
import app.fresence.card.tile.providesWithMedia
import app.fresence.demo.DEMO_START
import app.fresence.desktop.RegionTrace
import app.fresence.desktop.VideoFrame
import app.fresence.desktop.boundsOf
import app.fresence.desktop.boundsOfAll
import app.fresence.desktop.checkMove
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.settle
import app.fresence.desktop.sizeClass
import app.fresence.desktop.touch
import app.fresence.desktop.useRenderImageLoader
import app.fresence.model.STICKER_ID_BYTES
import app.fresence.model.toWire
import app.fresence.ui.model.StickerUi
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.ui.room.sticker.StickerDraft
import app.fresence.ui.room.sticker.StickerDraftLayers
import app.fresence.ui.room.sticker.StickerStage
import app.fresence.ui.room.sticker.StickerViewer
import app.fresence.ui.room.sticker.padSheetTag
import app.fresence.uikit.LocalNow
import app.fresence.uikit.theme.fallbackColorScheme
import app.fresence.uikit.theme.fresenceTypography
import fresence.content.v1.Ink
import fresence.content.v1.Paper
import fresence.content.v1.Sticker
import fresence.content.v1.StickerItem
import fresence.content.v1.StickerText
import okio.ByteString.Companion.toByteString
import org.jetbrains.skia.IRect
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.test.Test
import kotlin.time.Instant

private const val WIDTH_DP = 390
private const val HEIGHT_DP = 844
private const val SCALE = 2f
private const val WIDTH_PX = (WIDTH_DP * SCALE).toInt()
private const val HEIGHT_PX = (HEIGHT_DP * SCALE).toInt()
private const val DURATION_MS = 4600
private const val SETTLED_MS = 1100
private const val PRESS_MS = 1200
private const val DRAG_MS = 500
private const val RELEASE_MS = 2000
private const val CLOSE_MS = 3400
private const val BACK_FROM_MS = 450
private const val MAX_BACK_DIFF = 0.1f
private const val GRAB_DP = 10f
private const val CORNER_DP = 64f
private const val SLOWDOWN = 3
private val Pull = Offset(50f, -50f)
private const val PATH_OUT_MS = 700
private const val PATH_HOLD_MS = 300
private const val PATH_BACK_MS = 600
private const val PATH_TAIL_MS = 800
private const val PATH_FAR_DP = 130f
private const val PATH_PAST_DP = 20f
private const val FLAP_LEVEL = 0.84f
private const val SQRT_TWO = 1.4142135f
private const val PILE_DP = 180f
private const val REST_DP = 0.5f
private const val CURL_START_FRACTION = 0.02f
private const val CURL_REST_FRACTION = 0.02f
private const val OPEN_MS = 1400
private const val PAD_TAP_MS = 1800
private const val PAD_TOTAL_MS = 4200
private const val TRAY_DP = 144f
private const val REST_FRAME_MS = 100L
private const val NANOS_PER_MS = 1_000_000L

// Open, an incomplete peel, the fold back and the close on one sticker: `real.mp4` and a 3x slowed `slow.mp4`.
// summary.txt has the largest frame-to-frame difference in the corner (mean RGB level, 0..255) after the fold back settles and the largest spike over its neighbours; `frames.txt` has every frame.
class StickerFoldMockups {
    init {
        useRenderImageLoader()
    }

    private fun sticker(paper: Paper) = StickerUi(
        Sticker(
            id = ByteArray(STICKER_ID_BYTES) { 7 }.toByteString(),
            made_at = Instant.fromEpochSeconds(1_800_000_000).toWire(),
            paper = paper,
            items = listOf(StickerItem(ink = Ink.INK_BLACK, text = StickerText("see you at 8", 60, 260, 150, 0))),
        ),
        "Maya",
    )

    private var paper = Color.Unspecified

    private fun scene(kind: Paper = Paper.PAPER_YELLOW) = ImageComposeScene((WIDTH_DP * SCALE).toInt(), (HEIGHT_DP * SCALE).toInt(), Density(SCALE)) {
        val scheme = fallbackColorScheme(true)
        CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }, *LocalCardAmbient providesWithMedia remember { CardAmbient() }) {
            MaterialTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = fresenceTypography()) {
                val toned = tonedPaper(kind)
                SideEffect { paper = toned }
                Box(Modifier.fillMaxSize().background(scheme.surface)) {
                    val card = Rect(32f, 600f, 748f, 1200f)
                    Box(Modifier.fillMaxSize()) {
                        with(LocalDensity.current) {
                            Box(
                                Modifier.offset(card.left.toDp(), card.top.toDp()).size(card.width.toDp(), card.height.toDp())
                                    .background(scheme.surfaceContainerHigh),
                            )
                        }
                        StickerViewer(
                            listOf(sticker(kind)),
                            start = 0,
                            rowBounds = Rect(560f, 1072f, 688f, 1200f),
                            canTear = { true },
                            onTear = { true },
                            onClose = {},
                        )
                    }
                }
            }
        }
    }

    private val closing = mutableListOf<Pair<Int, Offset>>()

    private fun closeOvershoot(): Float {
        val target = closing.last().second
        val heading = (target - closing.first().second).let { it / it.getDistance() }
        return closing.maxOf { (_, at) -> (at - target).let { it.x * heading.x + it.y * heading.y } }.coerceAtLeast(0f)
    }

    private fun closeRestMs(): Int? {
        val target = closing.last().second
        return closing.firstOrNull { (_, at) -> (at - target).getDistance() <= REST_DP }?.first?.minus(CLOSE_MS)
    }

    private fun ImageComposeScene.note(): Rect? = boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == "pile-top" }

    private fun record(slowdown: Int): RegionTrace? = scene().use { scene ->
        scene.settle(waitMs = 300).close()
        var trace: RegionTrace? = null
        var lastMs = -1
        var note = Rect.Zero
        val name = if (slowdown == 1) "real" else "slow"
        val onFrame = { frame: VideoFrame ->
            if (slowdown == 1 && frame.ms >= SETTLED_MS) (trace ?: RegionTrace(corner(note)).also { trace = it }).add(frame)
        }
        saveVideo("sticker-fold/$name", scene, DURATION_MS, slowdown = slowdown, startNanos = 1_000_000_000L, frame = onFrame) { ms ->
            if (ms == lastMs) return@saveVideo
            if (ms < SETTLED_MS) note = scene.note() ?: note
            if (slowdown == 1 && ms >= CLOSE_MS) scene.note()?.let { closing += ms to it.topLeft / SCALE }
            val into = ms - PRESS_MS
            val grab = Offset(note.left + GRAB_DP * SCALE, note.bottom - GRAB_DP * SCALE)
            when {
                ms >= PRESS_MS && lastMs < PRESS_MS -> scene.touch(PointerEventType.Press, grab, ms)
                into in 1..DRAG_MS -> scene.touch(PointerEventType.Move, grab + Pull * (SCALE * into / DRAG_MS), ms)
                ms >= RELEASE_MS && lastMs < RELEASE_MS -> scene.touch(PointerEventType.Release, grab + Pull * SCALE, ms)
                ms >= CLOSE_MS && lastMs < CLOSE_MS -> {
                    scene.touch(PointerEventType.Press, Offset(40f, 80f), ms)
                    scene.touch(PointerEventType.Release, Offset(40f, 80f), ms)
                }
            }
            lastMs = ms
        }
        trace
    }

    private fun flapArea(frame: VideoFrame, region: IRect): Float {
        val flap = Color(paper.red * FLAP_LEVEL, paper.green * FLAP_LEVEL, paper.blue * FLAP_LEVEL).toArgb()
        var count = 0
        for (y in region.top.coerceAtLeast(0) until region.bottom.coerceAtMost(frame.height)) {
            for (x in region.left.coerceAtLeast(0) until region.right.coerceAtMost(frame.width)) {
                val i = (y * frame.width + x) * 4
                val argb = (frame.bgra[i + 2].toInt() and 0xFF shl 16) or (frame.bgra[i + 1].toInt() and 0xFF shl 8) or (frame.bgra[i].toInt() and 0xFF)
                if (abs((argb shr 16 and 0xFF) - (flap shr 16 and 0xFF)) < 4 && abs((argb shr 8 and 0xFF) - (flap shr 8 and 0xFF)) < 4 &&
                    abs((argb and 0xFF) - (flap and 0xFF)) < 4
                ) {
                    count++
                }
            }
        }
        return count / (SCALE * SCALE)
    }

    private fun recordOpen(slowdown: Int, curl: MutableList<Pair<Int, Float>>): List<Pair<Int, Float>> {
        val widths = mutableListOf<Pair<Int, Float>>()
        scene().use { scene ->
            val name = if (slowdown == 1) "open-real" else "open-slow"
            var note = Rect.Zero
            val onFrame = { frame: VideoFrame ->
                if (slowdown == 1 && note != Rect.Zero) curl += frame.ms to flapArea(frame, corner(note))
            }
            saveVideo("sticker-fold/$name", scene, OPEN_MS, slowdown = slowdown, startNanos = 1_000_000_000L, frame = onFrame) { ms ->
                scene.note()?.let { note = it }
                if (slowdown == 1) scene.note()?.let { widths += ms to it.width / SCALE }
            }
        }
        return widths
    }

    // The pile opens from the row on the card: `open-real.mp4` and a 3x slowed `open-slow.mp4`; open.txt has the width of the top note and the area of its curl flap per frame.
    @Test
    fun open() {
        val curl = mutableListOf<Pair<Int, Float>>()
        val widths = recordOpen(1, curl)
        recordOpen(SLOWDOWN, mutableListOf())
        val end = widths.last().second
        val overshoot = (widths.maxOf { it.second } - end).coerceAtLeast(0f)
        val rest = widths.firstOrNull { (_, w) -> abs(w - end) <= REST_DP }?.first
        fun dp(value: Float) = "%.2f".format(Locale.ROOT, value)
        val flapEnd = curl.last().second
        val flapStart = curl.firstOrNull { (_, a) -> a > CURL_START_FRACTION * flapEnd }?.first
        val flapRest = curl.firstOrNull { (ms, _) -> curl.filter { it.first >= ms }.all { abs(it.second - flapEnd) <= CURL_REST_FRACTION * flapEnd } }?.first
        val flapOvershoot = (curl.maxOf { it.second } - flapEnd).coerceAtLeast(0f)
        File(System.getProperty("render.dir"), "sticker-fold/open.txt").writeText(
            "end=${"%.1f".format(Locale.ROOT, end)}dp overshoot=${dp(overshoot)}dp rest=${rest}ms\n" +
                "curl start=${flapStart}ms rest=${flapRest}ms overshoot=${dp(flapOvershoot)}dp^2 of ${dp(flapEnd)}dp^2\n" +
                widths.zip(curl) { (ms, w), (_, a) -> "$ms ${"%.1f".format(Locale.ROOT, w)} ${dp(a)}" }.joinToString("\n"),
        )
        checkMove("sticker pile open", sizeClass(PILE_DP, PILE_DP, WIDTH_DP.toFloat(), HEIGHT_DP.toFloat()), overshoot, rest)
    }

    private fun corner(note: Rect) = IRect.makeLTRB(
        (note.left - 8 * SCALE).toInt().coerceAtLeast(0),
        (note.bottom - CORNER_DP * SCALE).toInt(),
        (note.left + CORNER_DP * SCALE).toInt(),
        (note.bottom + 8 * SCALE).toInt(),
    )

    @Test
    fun rest() = StickerPapers.forEach { kind ->
        scene(kind).use { scene ->
            scene.settle(waitMs = 300).close()
            saveMockup("sticker-fold/rest-${kind.name.lowercase()}", scene.render(1_000_000_000L + OPEN_MS * NANOS_PER_MS))
        }
    }

    @Test
    fun fold() {
        val trace = record(1)!!
        record(SLOWDOWN)
        trace.write("sticker-fold/frames")
        val back = trace.peak(RELEASE_MS + BACK_FROM_MS, CLOSE_MS - 1)?.second ?: 0f
        val spike = trace.spike(SETTLED_MS, CLOSE_MS)
        val overshoot = closeOvershoot()
        val rest = closeRestMs()
        File(System.getProperty("render.dir"), "sticker-fold/summary.txt")
            .writeText(
                "back=${"%.3f".format(back)} spike=${"%.1f".format(spike?.second ?: 0f)}x@${spike?.first}ms " +
                    "close=${rest}ms overshoot=${"%.2f".format(overshoot)}dp",
            )
        check(back <= MAX_BACK_DIFF) { "the corner pops at the end of the fold back: $back" }
        checkMove("sticker pile close", sizeClass(PILE_DP, PILE_DP, WIDTH_DP.toFloat(), HEIGHT_DP.toFloat()), overshoot, rest)
    }

    @Suppress("ktlint:standard:max-line-length")
    private fun fingerAt(into: Int): Float = when {
        into < 0 -> 0f
        into < PATH_OUT_MS -> PATH_FAR_DP * into / PATH_OUT_MS
        into < PATH_OUT_MS + PATH_HOLD_MS -> PATH_FAR_DP
        into < PATH_OUT_MS + PATH_HOLD_MS + PATH_BACK_MS ->
            PATH_FAR_DP -
                (PATH_FAR_DP + PATH_PAST_DP) * (into - PATH_OUT_MS - PATH_HOLD_MS).toFloat() / PATH_BACK_MS
        else -> -PATH_PAST_DP
    }

    // The finger goes diagonally out of the corner, rests, and comes back at a steady speed without a tear: `path-real.mp4`, `path-slow.mp4`.
    // path.txt has, per frame, the finger distance (dp) and the flap area (dp squared) with their steps: a jump is a step far above the finger step.
    @Suppress("ktlint:standard:max-line-length")
    private fun recordPath(slowdown: Int, rows: MutableList<String>) = scene().use { scene ->
        scene.settle(waitMs = 300).close()
        val flap = Color(paper.red * FLAP_LEVEL, paper.green * FLAP_LEVEL, paper.blue * FLAP_LEVEL).toArgb()
        var lastMs = -1
        var note = Rect.Zero
        var lastArea = 0f
        var lastFinger = 0f

        @Suppress("ktlint:standard:max-line-length")
        val onFrame = { frame: VideoFrame ->
            if (slowdown == 1 && frame.ms >= SETTLED_MS) {
                var count = 0
                for (y in note.top.toInt() until note.bottom.toInt()) {
                    for (x in note.left.toInt() until note.right.toInt()) {
                        val i = (y * frame.width + x) * 4
                        val argb = (frame.bgra[i + 2].toInt() and 0xFF shl 16) or (frame.bgra[i + 1].toInt() and 0xFF shl 8) or (frame.bgra[i].toInt() and 0xFF)
                        if (abs((argb shr 16 and 0xFF) - (flap shr 16 and 0xFF)) < 4 && abs((argb shr 8 and 0xFF) - (flap shr 8 and 0xFF)) < 4 &&
                            abs((argb and 0xFF) - (flap and 0xFF)) < 4
                        ) {
                            count++
                        }
                    }
                }
                val finger = fingerAt(frame.ms - PRESS_MS)
                val area = count / (SCALE * SCALE)
                rows +=
                    "${frame.ms} ${"%.1f".format(
                        Locale.ROOT,
                        finger,
                    )} ${"%.0f".format(Locale.ROOT, area)} ${"%.1f".format(Locale.ROOT, finger - lastFinger)} ${"%.0f".format(
                        Locale.ROOT,
                        area - lastArea,
                    )}"
                lastArea = area
                lastFinger = finger
            }
        }
        val name = if (slowdown == 1) "path-real" else "path-slow"
        val total = PRESS_MS + PATH_OUT_MS + PATH_HOLD_MS + PATH_BACK_MS + PATH_TAIL_MS
        saveVideo("sticker-fold/$name", scene, total, slowdown = slowdown, startNanos = 1_000_000_000L, frame = onFrame) { ms ->
            if (ms == lastMs) return@saveVideo
            if (ms < SETTLED_MS) note = scene.note() ?: note
            val into = ms - PRESS_MS
            val grab = Offset(note.left + GRAB_DP * SCALE, note.bottom - GRAB_DP * SCALE)
            val at = grab + Offset(1f, -1f) * (fingerAt(into) * SCALE / SQRT_TWO)
            when {
                ms >= PRESS_MS && lastMs < PRESS_MS -> scene.touch(PointerEventType.Press, grab, ms)
                into in 1 until PATH_OUT_MS + PATH_HOLD_MS + PATH_BACK_MS -> scene.touch(PointerEventType.Move, at, ms)
                into >= PATH_OUT_MS + PATH_HOLD_MS + PATH_BACK_MS && lastMs - PRESS_MS < PATH_OUT_MS + PATH_HOLD_MS + PATH_BACK_MS -> scene.touch(
                    PointerEventType.Release,
                    at,
                    ms,
                )
            }
            lastMs = ms
        }
    }

    @Test
    fun peelPath() {
        val rows = mutableListOf<String>()
        recordPath(1, rows)
        recordPath(SLOWDOWN, mutableListOf())
        File(System.getProperty("render.dir"), "sticker-fold/path.txt").writeText("ms finger area dfinger darea\n" + rows.joinToString("\n"))
    }

    private fun padScene(draft: StickerDraft) = ImageComposeScene(WIDTH_PX, HEIGHT_PX, Density(SCALE)) {
        val scheme = fallbackColorScheme(true)
        CompositionLocalProvider(LocalNow provides remember { mutableStateOf(DEMO_START) }, *LocalCardAmbient providesWithMedia remember { CardAmbient() }) {
            MaterialTheme(colorScheme = scheme, motionScheme = MotionScheme.expressive(), typography = fresenceTypography()) {
                Box(Modifier.fillMaxSize().background(scheme.surface)) {
                    PadLayers(draft)
                }
            }
        }
    }

    @Composable
    private fun BoxScope.PadLayers(draft: StickerDraft) {
        StickerDraftLayers(draft, onStick = { _, _ -> true }, onClose = {})
    }

    private fun ImageComposeScene.padSheet(): Rect? = boundsOf { it.config.getOrNull(SemanticsProperties.TestTag) == padSheetTag(0) }

    private fun settleMs(rows: List<Pair<Int, Float>>, from: Int): Int? {
        val end = rows.last().second
        return rows.firstOrNull { (ms, v) -> ms >= from && abs(v - end) <= REST_DP }?.first?.minus(from)
    }

    private fun overshootPast(rows: List<Pair<Int, Float>>, from: Int, sign: Float): Float {
        val end = rows.last().second
        return rows.filter { it.first >= from }.maxOf { (_, v) -> (v - end) * sign }.coerceAtLeast(0f)
    }

    private fun recordPad(slowdown: Int, panel: MutableList<Pair<Int, Float>> = mutableListOf()): List<Pair<Int, Rect>> {
        val rows = mutableListOf<Pair<Int, Rect>>()
        val draft = StickerDraft(Sample.friends, Sample.theo, "Theo", stage = StickerStage.PAD)
        padScene(draft).use { scene ->
            var lastMs = -1
            val name = if (slowdown == 1) "pad-real" else "pad-slow"
            saveVideo("sticker-fold/$name", scene, PAD_TOTAL_MS, slowdown = slowdown, startNanos = 1_000_000_000L) { ms ->
                if (ms == lastMs) return@saveVideo
                val sheet = scene.padSheet()
                val handle = scene.boundsOfAll { it.config.getOrNull(SemanticsProperties.TestTag) == "sticker-handle" }.minByOrNull { it.top }
                if (slowdown == 1 && handle != null) panel += ms to handle.top / SCALE
                if (slowdown == 1 && sheet != null && (ms < PAD_TAP_MS || draft.handoff.torn)) {
                    rows += ms to Rect(sheet.left / SCALE, sheet.top / SCALE, sheet.right / SCALE, sheet.bottom / SCALE)
                }
                if (ms >= PAD_TAP_MS && lastMs < PAD_TAP_MS) {
                    val at = (sheet ?: Rect.Zero).center
                    scene.touch(PointerEventType.Press, at, ms)
                    scene.touch(PointerEventType.Release, at, ms)
                }
                lastMs = ms
            }
            if (slowdown == 1) saveMockup("sticker-fold/pad-rest", scene.render(1_000_000_000L + (PAD_TOTAL_MS + REST_FRAME_MS) * NANOS_PER_MS))
        }
        return rows
    }

    // The pad opens (tray rises, pads pop) and a tap tears pad 0 into the editor: `pad-real.mp4`, `pad-slow.mp4`.
    // pad.txt has the top of pad 0 (tray and pop) and the width of the sheet (flight) per frame.
    @Test
    fun pad() {
        val panel = mutableListOf<Pair<Int, Float>>()
        val rows = recordPad(1, panel)
        recordPad(SLOWDOWN)
        val tops = rows.filter { it.first < PAD_TAP_MS }.map { it.first to it.second.top }
        val widths = rows.map { it.first to it.second.width }
        val trayRest = settleMs(tops, 0)
        val trayOvershoot = overshootPast(tops, 0, -1f)
        val flightRest = settleMs(widths, PAD_TAP_MS)
        val flightOvershoot = overshootPast(widths, PAD_TAP_MS, 1f)
        val grown = panel.filter { it.first >= PAD_TAP_MS }
        val panelRest = settleMs(grown, PAD_TAP_MS)
        val panelOvershoot = overshootPast(grown, PAD_TAP_MS, -1f)
        val panelDown = grown.zipWithNext().maxOf { (a, b) -> b.second - a.second }
        val panelAt = panel.toMap()
        fun dp(value: Float) = "%.2f".format(Locale.ROOT, value)
        File(System.getProperty("render.dir"), "sticker-fold/pad.txt").writeText(
            "tray rest=${trayRest}ms overshoot=${dp(trayOvershoot)}dp top=${dp(tops.last().second)}\n" +
                "flight rest=${flightRest}ms overshoot=${dp(flightOvershoot)}dp end=${dp(widths.last().second)}\n" +
                "panel rest=${panelRest}ms overshoot=${dp(panelOvershoot)}dp from=${dp(grown.first().second)} " +
                "end=${dp(grown.last().second)} maxDown=${dp(panelDown)}dp\n" +
                rows.joinToString("\n") { (ms, r) -> "$ms ${dp(r.top)} ${dp(r.width)} ${panelAt[ms]?.let(::dp)}" },
        )
        check(panelDown <= 0.5f) { "the panel moved down by ${dp(panelDown)} dp" }
        check(panelOvershoot < 1f) { "the panel overshot by ${dp(panelOvershoot)} dp" }
        val window = WIDTH_DP.toFloat() to HEIGHT_DP.toFloat()
        val flightSide = widths.last().second
        checkMove("sticker pad tray", sizeClass(window.first, TRAY_DP, window.first, window.second), trayOvershoot, trayRest)
        checkMove("sticker pad flight", sizeClass(flightSide, flightSide, window.first, window.second), flightOvershoot, flightRest)
    }
}
