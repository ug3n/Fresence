package app.fresence.desktop.explore

import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.animation.core.VectorConverter
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.ImageComposeScene
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import app.fresence.desktop.SizeClass
import app.fresence.desktop.VideoFrame
import app.fresence.desktop.boundsOf
import app.fresence.desktop.checkMove
import app.fresence.desktop.saveMockup
import app.fresence.desktop.saveVideo
import app.fresence.desktop.touch
import app.fresence.ui.clip.ClipHints
import app.fresence.ui.room.clip.CLIP_FOCUS_TAG
import app.fresence.ui.room.clip.CLIP_LANDING_TAG
import app.fresence.ui.room.clip.CLIP_MORPH_TAG
import app.fresence.ui.room.clip.CLIP_SEND_TAG
import app.fresence.ui.room.clip.ClipControl
import app.fresence.ui.room.clip.ClipFocusRadius
import app.fresence.ui.room.clip.ClipStage
import app.fresence.ui.room.clip.FOCUS_RING_GROWTH
import app.fresence.uikit.theme.Motion
import java.io.File
import kotlin.math.abs
import kotlin.math.sign
import kotlin.math.sin
import kotlin.test.Test

private const val SCALE = CUE_SCALE
private const val NANOS_PER_MS = 1_000_000L
private const val SLOWDOWN = 3
private const val TAP_MS = 80
private const val FLOW_MS = 22_000
private const val AUTO_STOP_SKIP_MS = 48_000
private const val AUTO_STOP_MS = 14_000
private const val REST_DP = 0.5f
private const val ARRIVAL_DP = 10f
private const val LUMINANCE_REST = 2f
private const val PROBE_PX = 4

private const val PRESS_AT = 300
private const val RELEASE_AT = 2200
private const val FLASH_ON_AT = 3600
private const val FLASH_OFF_AT = 5400
private const val HOLD_AGAIN_AT = 7000
private const val RELEASE_AGAIN_AT = 8000
private const val STOP_AT = 9600
private const val EDIT_AT = 11_800
private const val DONE_AT = 13_800
private const val MORE_AT = 15_400
private const val STOP_AGAIN_AT = 17_200
private const val SEND_AT = 19_000
private const val LANDED_AT = 21_000

private const val FOCUS_MS = 7600
private const val FOCUS_AT = 2800
private const val FOCUS_AGAIN_AT = 3400
private const val FOCUS_LATE_AT = 5600

private class Curve(val name: String, val from: Float, val to: Float, val overshootDp: Float, val restMs: Int?, val arrivalDpPerS: Float?) {
    fun line() = "$name from=${"%.1f".format(from)} to=${"%.1f".format(to)} overshoot=${"%.2f".format(overshootDp)}dp " +
        "rest=${restMs}ms arrival=${arrivalDpPerS?.toInt()}dp/s"
}

private fun curve(name: String, points: List<Pair<Int, Float>>, startMs: Int, endMs: Int): Curve {
    val window = points.filter { it.first in startMs until endMs }
    val first = window.first().second
    val final = window.last().second
    val direction = sign(final - first)
    val overshoot = if (direction == 0f) 0f else maxOf(0f, window.maxOf { (it.second - final) * direction }) + 0f
    val lastOff = window.indexOfLast { abs(it.second - final) > REST_DP }
    val rest = if (lastOff < 0) 0 else window.getOrNull(lastOff + 1)?.first?.minus(startMs)
    val near = window.zipWithNext().firstOrNull { (_, b) -> abs(b.second - final) <= ARRIVAL_DP && abs(first - final) > ARRIVAL_DP }
    val speed = near?.let { (a, b) -> abs(b.second - a.second) / (b.first - a.first) * 1000 }
    return Curve(name, first, final, overshoot, rest, speed)
}

private fun SemanticsNode.hasText(text: String) = config.getOrNull(SemanticsProperties.Text)?.any { it.text == text } == true

private fun SemanticsNode.describes(text: String) = config.getOrNull(SemanticsProperties.ContentDescription)?.any { it == text } == true

private fun SemanticsNode.tagged(tag: String) = config.getOrNull(SemanticsProperties.TestTag) == tag

private class Signals {
    val deleteX = mutableListOf<Pair<Int, Float>>()
    val pillLeft = mutableListOf<Pair<Int, Float>>()
    val pillRight = mutableListOf<Pair<Int, Float>>()
    val backdrop = mutableListOf<Pair<Int, Float>>()

    fun bounds(scene: ImageComposeScene, ms: Int) {
        scene.boundsOf { it.describes("Delete") }?.let { deleteX += ms to it.center.x / SCALE }
        val pill = scene.boundsOf { it.tagged(CLIP_LANDING_TAG) } ?: scene.boundsOf { it.tagged(CLIP_MORPH_TAG) }
            ?: scene.boundsOf { it.tagged(CLIP_SEND_TAG) } ?: scene.boundsOf { it.describes("Stop") }
        if (pill != null) {
            pillLeft += ms to pill.left / SCALE
            pillRight += ms to pill.right / SCALE
        }
    }

    fun pixels(frame: VideoFrame) {
        val at = (PROBE_PX * frame.width + PROBE_PX) * 4
        val b = frame.bgra[at].toInt() and 0xFF
        val g = frame.bgra[at + 1].toInt() and 0xFF
        val r = frame.bgra[at + 2].toInt() and 0xFF
        backdrop += frame.ms to (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f * 100f
    }
}

private class Timeline(private val rig: CueRig, private val scene: ImageComposeScene) {
    private class Action(val at: Int, val run: () -> Unit) {
        var done = false
    }

    private val actions = mutableListOf<Action>()
    private val startMs = rig.nowNanos() / NANOS_PER_MS
    private var videoMs = 0

    private fun clockMs() = (startMs + videoMs).toInt()

    fun at(ms: Int, run: () -> Unit) {
        actions += Action(ms, run)
    }

    fun tap(ms: Int, point: (Rect) -> Offset = { it.center }, match: (SemanticsNode) -> Boolean) {
        var target = Offset.Zero
        at(ms) {
            target = scene.boundsOf(match)?.let(point) ?: error("nothing to tap at $ms ms")
            scene.touch(PointerEventType.Press, target, clockMs())
        }
        at(ms + TAP_MS) { scene.touch(PointerEventType.Release, target, clockMs()) }
    }

    fun expect(ms: Int, stage: ClipStage) = at(ms) {
        check(rig.control.gesture.stage == stage) { "at $ms ms the stage is ${rig.control.gesture.stage}, expected $stage" }
    }

    fun run(ms: Int) {
        videoMs = ms
        actions.filter { !it.done && ms >= it.at }.sortedBy { it.at }.forEach {
            it.done = true
            it.run()
        }
    }
}

class ClipHandsFreeMotion {
    private fun level(control: ClipControl) = 0.2f + 0.3f * abs(sin(control.now.inWholeMilliseconds / 130.0)).toFloat()

    private fun flow(slowdown: Int): Signals? {
        val signals = Signals()
        cueRig("en", ClipHints.Learned, hasTorch = true, level = ::level, fontScale = 1f) { rig ->
            rig.settle()
            val timeline = Timeline(rig, rig.scene)
            val control = rig.control
            timeline.at(PRESS_AT) { control.press() }
            timeline.at(RELEASE_AT) { control.release() }
            timeline.expect(RELEASE_AT + 400, ClipStage.LOCKED)
            timeline.tap(FLASH_ON_AT) { it.describes("Flash") }
            timeline.tap(FLASH_OFF_AT) { it.describes("Flash") }
            timeline.at(HOLD_AGAIN_AT) { control.press() }
            timeline.expect(HOLD_AGAIN_AT + 400, ClipStage.HOLDING)
            timeline.at(RELEASE_AGAIN_AT) { control.release() }
            timeline.expect(RELEASE_AGAIN_AT + 400, ClipStage.LOCKED)
            timeline.tap(STOP_AT) { it.describes("Stop") }
            timeline.expect(STOP_AT + 400, ClipStage.REVIEWING)
            timeline.tap(EDIT_AT) { it.hasText("Edit") }
            timeline.tap(DONE_AT) { it.hasText("Done") }
            timeline.tap(MORE_AT) { it.hasText("Record more") }
            timeline.expect(MORE_AT + 400, ClipStage.LOCKED)
            timeline.tap(STOP_AGAIN_AT) { it.describes("Stop") }
            timeline.expect(STOP_AGAIN_AT + 400, ClipStage.REVIEWING)
            timeline.tap(SEND_AT) { it.tagged(CLIP_SEND_TAG) }
            timeline.expect(LANDED_AT, ClipStage.IDLE)
            val name = "clip-hands-free/flow-${if (slowdown == 1) "real" else "slow"}"
            saveVideo(name, rig.scene, FLOW_MS, slowdown, startNanos = rig.nowNanos(), frame = { if (slowdown == 1) signals.pixels(it) }) { ms ->
                rig.advanceClock(ms)
                timeline.run(ms)
                if (slowdown == 1) signals.bounds(rig.scene, ms)
            }
        }
        return signals.takeIf { slowdown == 1 }
    }

    private fun autoStop() {
        cueRig(
            "en",
            ClipHints.Learned,
            hasTorch = true,
            fontScale = 1f,
            level = { control ->
                val seconds = control.now.inWholeMilliseconds / 1000f
                if (seconds in SILENT_FROM_S..SILENT_TO_S) 0f else level(control)
            },
        ) { rig ->
            rig.settle()
            rig.control.press()
            rig.advance(1500)
            rig.control.release()
            rig.advance(400)
            rig.skip(AUTO_STOP_SKIP_MS)
            check(rig.control.gesture.stage == ClipStage.LOCKED) { "the take ended before the clip started: ${rig.control.gesture.stage}" }
            saveVideo("clip-hands-free/auto-stop", rig.scene, AUTO_STOP_MS, 1, startNanos = rig.nowNanos()) { ms -> rig.advanceClock(ms) }
            check(rig.control.gesture.stage == ClipStage.REVIEWING) { "60 s did not stop the take: ${rig.control.gesture.stage}" }
        }
    }

    private fun luminanceRest(points: List<Pair<Int, Float>>, from: Int, to: Int): Pair<Int?, Boolean> {
        val window = points.filter { it.first in from until to }
        val final = window.last().second
        val last = window.indexOfLast { abs(it.second - final) > LUMINANCE_REST }
        val rest = if (last < 0) 0 else window.getOrNull(last + 1)?.first?.minus(from)
        val direction = sign(final - window.first().second)
        val monotonic = window.zipWithNext().all { (a, b) -> (b.second - a.second) * direction >= -0.5f }
        return rest to monotonic
    }

    private fun verify(signals: Signals): List<String> {
        val lines = mutableListOf<String>()
        fun move(curve: Curve, size: SizeClass) {
            lines += curve.line()
            checkMove(curve.name, size, curve.overshootDp, curve.restMs)
        }
        move(curve("hold to hands-free: Delete x", signals.deleteX, RELEASE_AT, FLASH_ON_AT), SizeClass.Between)
        move(curve("hands-free to hold: Delete x", signals.deleteX, HOLD_AGAIN_AT, RELEASE_AGAIN_AT), SizeClass.Between)
        move(curve("Stop to send step: pill left", signals.pillLeft, STOP_AT, EDIT_AT), SizeClass.Large)
        move(curve("Stop to send step: pill right", signals.pillRight, STOP_AT, EDIT_AT), SizeClass.Large)
        move(curve("Record more: pill left", signals.pillLeft, MORE_AT, STOP_AGAIN_AT), SizeClass.Large)
        move(curve("Record more: pill right", signals.pillRight, MORE_AT, STOP_AGAIN_AT), SizeClass.Large)
        move(curve("Send to record button: pill left", signals.pillLeft, SEND_AT, LANDED_AT), SizeClass.Large)
        move(curve("Send to record button: pill right", signals.pillRight, SEND_AT, LANDED_AT), SizeClass.Large)
        for ((name, from, to) in listOf(Triple("Flash on", FLASH_ON_AT, FLASH_OFF_AT), Triple("Flash off", FLASH_OFF_AT, HOLD_AGAIN_AT))) {
            val (rest, monotonic) = luminanceRest(signals.backdrop, from, to)
            lines += "$name: backdrop luminance rest=${rest}ms monotonic=$monotonic"
            check(monotonic) { "$name: the backdrop does not fade in one direction" }
        }
        return lines
    }

    @Test
    fun stills() {
        cueRig("en", ClipHints.Learned, hasTorch = true, level = ::level, fontScale = 1f) { rig ->
            rig.settle()
            rig.control.press()
            rig.advance(5200)
            rig.control.release()
            rig.advance(1000)
            saveMockup("clip-hands-free/hands-free", rig.shot())
            rig.control.pause()
            rig.advance(1500)
            check(rig.control.gesture.stage == ClipStage.REVIEWING) { "Stop did not open the send step: ${rig.control.gesture.stage}" }
            saveMockup("clip-hands-free/send-step", rig.shot())
        }
    }

    private fun focusFlow(slowdown: Int) {
        cueRig("en", ClipHints.Learned, hasTorch = true, level = ::level, fontScale = 1f) { rig ->
            rig.settle()
            val timeline = Timeline(rig, rig.scene)
            timeline.at(PRESS_AT) { rig.control.press() }
            timeline.at(RELEASE_AT) { rig.control.release() }
            timeline.expect(FOCUS_AT - 1, ClipStage.LOCKED)
            timeline.tap(FOCUS_AT, { Offset(it.left + it.width * 0.3f, it.top + it.height * 0.35f) }) { it.tagged(CUE_PREVIEW_TAG) }
            timeline.at(FOCUS_AT + 300) { check(rig.scene.boundsOf { it.tagged(CLIP_FOCUS_TAG) } != null) { "no focus ring after the tap" } }
            timeline.tap(FOCUS_AGAIN_AT, { Offset(it.left + it.width * 0.7f, it.top + it.height * 0.6f) }) { it.tagged(CUE_PREVIEW_TAG) }
            timeline.at(FOCUS_LATE_AT - 1) { check(rig.scene.boundsOf { it.tagged(CLIP_FOCUS_TAG) } == null) { "the focus ring stayed past its hold" } }
            timeline.tap(FOCUS_LATE_AT, { Offset(it.left + it.width * 0.5f, it.top + it.height * 0.5f) }) { it.tagged(CUE_PREVIEW_TAG) }
            timeline.expect(FOCUS_MS - 1, ClipStage.LOCKED)
            saveVideo("clip-hands-free/focus-${if (slowdown == 1) "real" else "slow"}", rig.scene, FOCUS_MS, slowdown, startNanos = rig.nowNanos()) { ms ->
                rig.advanceClock(ms)
                timeline.run(ms)
            }
        }
    }

    private fun ringCurve(): Curve {
        val spec = Motion.arrive<Float>(Motion.RestFraction).vectorize(Float.VectorConverter)
        val from = AnimationVector1D(FOCUS_RING_GROWTH)
        val to = AnimationVector1D(1f)
        val still = AnimationVector1D(0f)
        val endMs = (spec.getDurationNanos(from, to, still) / NANOS_PER_MS).toInt()
        val radius = ClipFocusRadius.value
        val points = (0..endMs).map { ms -> ms to spec.getValueFromNanos(ms * NANOS_PER_MS, from, to, still).value * radius }
        return curve("focus ring radius", points, 0, endMs + 1)
    }

    @Test
    fun focus() {
        focusFlow(slowdown = 1)
        focusFlow(slowdown = SLOWDOWN)
        val ring = ringCurve()
        checkMove(ring.name, SizeClass.Small, ring.overshootDp, ring.restMs)
        val file = File(System.getProperty("render.dir"), "clip-hands-free/focus.txt")
        file.parentFile.mkdirs()
        file.writeText(ring.line())
    }

    private fun holdFlow(slowdown: Int) {
        var finger by mutableStateOf<Offset?>(null)
        val layer: @Composable (ClipControl) -> Unit = {
            Canvas(Modifier.fillMaxSize()) { finger?.let { drawCircle(Color.White.copy(alpha = FINGER_ALPHA), FINGER_RADIUS * SCALE, it) } }
        }
        cueRig("en", ClipHints.Learned, hasTorch = true, level = ::level, fontScale = 1f, layer = layer) { rig ->
            rig.settle()
            val fab = rig.scene.boundsOf { it.describes("Photos and clips") }?.center ?: error("no record button")
            var down = fab
            val dp = { x: Float, y: Float -> Offset(x * SCALE, y * SCALE) }
            val strokes = listOf(
                listOf(HOLD_PRESS_AT to Offset.Zero, HOLD_UP_AT to dp(0f, -110f), HOLD_SIDE_AT to dp(50f, -90f), HOLD_LIFT_AT to dp(20f, -60f)),
                listOf(GRAB_AT to Offset.Zero, GRAB_FLING_AT to dp(40f, -120f), GRAB_WANDER_AT to dp(-30f, -80f), GRAB_LIFT_AT to dp(70f, -70f)),
                listOf(SLOW_GRAB_AT to Offset.Zero, SLOW_GRAB_AT + SLOW_WAIT_MS to Offset.Zero, SLOW_LIFT_AT to dp(0f, -90f)),
            )
            fun along(stroke: List<Pair<Int, Offset>>, ms: Int): Offset {
                val (a, b) = stroke.zipWithNext().firstOrNull { ms < it.second.first } ?: return stroke.last().second
                return a.second + (b.second - a.second) * ((ms - a.first).toFloat() / (b.first - a.first)).coerceIn(0f, 1f)
            }
            var stroke: List<Pair<Int, Offset>>? = null
            saveVideo("clip-hold/hold-${if (slowdown == 1) "real" else "slow"}", rig.scene, HOLD_FLOW_MS, slowdown, startNanos = rig.nowNanos()) { ms ->
                rig.advanceClock(ms)
                val active = strokes.firstOrNull { ms >= it.first().first && ms < it.last().first }
                val current = stroke
                when {
                    active != null && current == null -> {
                        down = if (active === strokes.first()) fab else rig.scene.boundsOf { it.describes("Stop") }?.center ?: error("no Stop at $ms ms")
                        rig.scene.touch(PointerEventType.Press, down, ms)
                        finger = down
                        stroke = active
                    }
                    current != null && active === current -> {
                        val at = down + along(current, ms)
                        rig.scene.touch(PointerEventType.Move, at, ms)
                        finger = at
                    }
                    current != null -> {
                        rig.scene.touch(PointerEventType.Release, down + current.last().second, ms)
                        finger = null
                        stroke = null
                    }
                }
            }
        }
    }

    @Test
    fun hold() {
        holdFlow(slowdown = 1)
        holdFlow(slowdown = SLOWDOWN)
    }

    @Test
    fun handsFree() {
        val signals = flow(slowdown = 1)!!
        flow(slowdown = SLOWDOWN)
        autoStop()
        val lines = verify(signals)
        val file = File(System.getProperty("render.dir"), "clip-hands-free/summary.txt")
        file.parentFile.mkdirs()
        file.writeText(lines.joinToString("\n"))
    }
}

private const val HOLD_FLOW_MS = 9000
private const val HOLD_PRESS_AT = 300
private const val HOLD_UP_AT = 1100
private const val HOLD_SIDE_AT = 1600
private const val HOLD_LIFT_AT = 2100
private const val GRAB_AT = 3300
private const val GRAB_FLING_AT = 3450
private const val GRAB_WANDER_AT = 4100
private const val GRAB_LIFT_AT = 4800
private const val SLOW_GRAB_AT = 6200
private const val SLOW_WAIT_MS = 400
private const val SLOW_LIFT_AT = 7500
private const val FINGER_RADIUS = 10f
private const val FINGER_ALPHA = 0.5f
private const val SILENT_FROM_S = 52f
private const val SILENT_TO_S = 56f
