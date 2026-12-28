@file:Suppress("ktlint:compose:compositionlocal-allowlist", "ktlint:compose:lambda-param-in-effect")

package app.fresence.uikit

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Rect
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.SettleValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.drop
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds

const val FRAME_SCREEN = "screen"
const val FRAME_ACTION = "action"
const val FRAME_STATE = "state"

// The names are the keys of app.fresence.devreport.ReportState, which :core cannot import from here.
object StatePart {
    const val ROOM = "room"
    const val SCROLL = "scroll"
    const val VIEWER = "viewer"
}

private const val ACTION_SEPARATOR = "+"
private val MOVEMENT_QUIET = 80.milliseconds
private const val MOTION_SAMPLE_CAPACITY = 1024
private const val MOTION_TAIL_FRAMES = 3

enum class FrameCount(val key: String) {
    EXPANDED_CARDS("expanded_cards"),
    TILES("tiles"),
    ANIMATED_TILES("animated_tiles"),
}

val FRAME_MARK_KEYS = listOf(FRAME_SCREEN) + FrameCount.entries.map { it.key } + FRAME_ACTION

enum class FrameAction(val code: String) {
    ROUTE_PUSH("route_push"),
    BACK_SWIPE("back_swipe"),
    LAUNCH_ENTRY("launch_entry"),
    ROOM_SWITCH("room_switch"),
    SCROLL("scroll"),
    CARD_TOGGLE("card_toggle"),
    DEVICE_SWIPE("device_swipe"),
    MEDIA_FLIGHT("media_flight"),
    MEDIA_MENU("media_menu"),
    STICKER_PILE("sticker_pile"),
    STICKER_POKE("sticker_poke"),
    STICKER_DESK("sticker_desk"),
    PLACES_DRAWER("places_drawer"),
    LIST_CHECK("list_check"),
    TIME_FOLD("time_fold"),
    APP_OPEN("app_open"),
    SHEET("sheet"),
    SEND_FLIGHT("send_flight"),
    ISLAND("island"),
    HOLD_MENU("hold_menu"),
    ROOM_PANEL("room_panel"),
    CLIP_OVERLAY("clip_overlay"),
    NOTICE("notice"),
    FEEDBACK_SEND("feedback_send"),
    SWAP("swap"),
    EDITOR_SHEET("editor_sheet"),
    CARD_ARRIVAL("card_arrival"),
    ENTRANCE("entrance"),
    POST_PANEL("post_panel"),
    POST_SWIPE("post_swipe"),
    DISCLOSURE("disclosure"),
}

interface MotionProgress {
    val value: Float
    val target: Float

    // The bounds last drawn, read at the start of the next frame: a sample's rect is the pose of the frame before it.
    val drawn: Rect? get() = null

    val lead: MotionLead? get() = null
}

class MotionLead(val frameNanos: Long, val from: Float, val drawn: Float)

fun Animatable<Float, AnimationVector1D>.motionProgress(): MotionProgress = AnimatableProgress(this)

fun SettleValue.motionProgress(): MotionProgress = SettleProgress(this)

private class SettleProgress(private val settle: SettleValue) : MotionProgress {
    override val value get() = settle.value
    override val target get() = settle.target
    override val lead get() = settle.lead?.let { MotionLead(it.frameNanos, it.from, it.drawn) }
}

private class AnimatableProgress(private val animatable: Animatable<Float, AnimationVector1D>) : MotionProgress {
    override val value get() = animatable.value
    override val target get() = animatable.targetValue
}

class MotionSamples(capacity: Int = MOTION_SAMPLE_CAPACITY) {
    val frameNanos = LongArray(capacity)
    val values = FloatArray(capacity)
    val targets = FloatArray(capacity)
    val drawn = arrayOfNulls<Rect>(capacity)
    var size = 0
        private set
    var overflow = 0
        private set
    private var moved = false

    fun record(frameNanos: Long, value: Float, target: Float, drawn: Rect? = null): Boolean {
        val last = size - 1
        val changed = size == 0 || value != values[last] || target != targets[last] || drawn != this.drawn[last]
        if (changed || moved) add(frameNanos, value, target, drawn)
        moved = changed && size > 1
        return changed
    }

    private fun add(frameNanos: Long, value: Float, target: Float, drawn: Rect?) {
        if (size == this.frameNanos.size) {
            overflow++
            return
        }
        this.frameNanos[size] = frameNanos
        values[size] = value
        targets[size] = target
        this.drawn[size] = drawn
        size++
    }

    fun copy(): MotionSamples = MotionSamples(size).also { copy ->
        for (i in 0 until size) copy.add(frameNanos[i], values[i], targets[i], drawn[i])
        copy.overflow = overflow
    }

    fun logLines(action: FrameAction): List<String> = listOf("episode action=${action.code} samples=$size overflow=$overflow") + (0 until size).map { i ->
        val rect = drawn[i]?.let { " rect=${it.left},${it.top},${it.right},${it.bottom}" }.orEmpty()
        "sample action=${action.code} at=${frameNanos[i]} value=${values[i]} target=${targets[i]}$rect"
    }

    fun clear() {
        size = 0
        overflow = 0
        moved = false
    }
}

fun interface MotionLog {
    fun write(action: FrameAction, samples: MotionSamples)
}

class FrameMarks(private val sink: (key: String, value: String?) -> Unit) {
    private val counts = FrameCount.entries.associateWith { 0 }.toMutableMap()
    private val actions = FrameAction.entries.associateWith { 0 }.toMutableMap()
    private val screens = mutableListOf<String>()
    private var screen: String? = null
    private var parent: FrameMarks? = null
    private var shown = true
    private val states = mutableMapOf<String, String>()
    val moving: Boolean get() = actions.values.any { it > 0 }

    init {
        FrameCount.entries.forEach { sink(it.key, "0") }
    }

    fun enter(screen: String) {
        screens += screen
        parent?.let { if (shown) it.enter(screen) } ?: reportScreen()
    }

    fun leave(screen: String) {
        screens.remove(screen)
        parent?.let { if (shown) it.leave(screen) } ?: reportScreen()
    }

    private fun reportScreen() {
        val top = screens.lastOrNull()
        if (top == screen) return
        screen = top
        sink(FRAME_SCREEN, top)
    }

    fun state(part: String, value: String?) {
        if (value == null) states.remove(part) else states[part] = value
        val parent = parent ?: return sink(FRAME_STATE, states.entries.sortedBy { it.key }.joinToString(";") { "${it.key}=${it.value}" }.ifEmpty { null })
        if (shown) parent.state(part, value)
    }

    fun change(count: FrameCount, delta: Int) {
        val before = counts.getValue(count)
        val value = (before + delta).coerceAtLeast(0)
        counts[count] = value
        val parent = parent ?: return sink(count.key, value.toString())
        if (shown && value != before) parent.change(count, value - before)
    }

    fun change(action: FrameAction, delta: Int) {
        val before = actions.getValue(action)
        val value = (before + delta).coerceAtLeast(0)
        actions[action] = value
        val parent = parent ?: return sink(FRAME_ACTION, actions.filterValues { it > 0 }.keys.joinToString(ACTION_SEPARATOR) { it.code }.ifEmpty { null })
        if (shown && value != before) parent.change(action, value - before)
    }

    fun page(shown: Boolean): FrameMarks = FrameMarks { _, _ -> }.also {
        it.parent = this
        it.shown = shown
    }

    fun show(on: Boolean) {
        val parent = parent ?: return
        if (on == shown) return
        shown = on
        val sign = if (on) 1 else -1
        counts.forEach { (count, value) -> if (value > 0) parent.change(count, sign * value) }
        actions.forEach { (action, value) -> if (value > 0) parent.change(action, sign * value) }
        screens.forEach { if (on) parent.enter(it) else parent.leave(it) }
        states.forEach { (part, value) -> parent.state(part, value.takeIf { on }) }
    }

    companion object {
        val None = FrameMarks { _, _ -> }

        var motionLog: MotionLog? = null
    }
}

val LocalFrameMarks = compositionLocalOf { FrameMarks.None }

@Composable
fun rememberPageMarks(shown: () -> Boolean): FrameMarks {
    val marks = LocalFrameMarks.current
    val page = remember(marks) { marks.page(Snapshot.withoutReadObservation(shown)) }
    LaunchedEffect(page) { snapshotFlow(shown).collect { page.show(it) } }
    return page
}

@Composable
fun MarkScreen(name: String) {
    val marks = LocalFrameMarks.current
    DisposableEffect(marks, name) {
        marks.enter(name)
        onDispose { marks.leave(name) }
    }
}

@Composable
@NonRestartableComposable
fun MarkFrames(count: FrameCount, active: Boolean = true) {
    val marks = LocalFrameMarks.current
    DisposableEffect(marks, active) {
        if (active) marks.change(count, 1)
        onDispose { if (active) marks.change(count, -1) }
    }
}

@Composable
@NonRestartableComposable
fun MarkFrames(action: FrameAction, progress: MotionProgress? = null, active: () -> Boolean) {
    val marks = LocalFrameMarks.current
    LaunchedEffect(marks, action) {
        var marked = false
        try {
            snapshotFlow(active).collect { now ->
                if (now != marked) marks.change(action, if (now) 1 else -1)
                marked = now
            }
        } finally {
            if (marked) marks.change(action, -1)
        }
    }
    LogProgress(action, progress, active)
}

@Composable
private fun LogProgress(action: FrameAction, progress: MotionProgress?, active: () -> Boolean) {
    val log = FrameMarks.motionLog
    if (progress == null || log == null) return
    val running by rememberUpdatedState(active)
    LaunchedEffect(log, action, progress) {
        val samples = MotionSamples()
        try {
            snapshotFlow { running() }.collectLatest { now ->
                if (now) {
                    if (samples.size == 0) {
                        progress.lead?.let {
                            samples.record(it.frameNanos, it.from, progress.target)
                            samples.record(it.frameNanos, it.drawn, progress.target)
                        }
                    }
                    while (true) withFrameNanos { samples.record(it, progress.value, progress.target, progress.drawn) }
                } else if (samples.size > 0) {
                    var tail = 0
                    var changed = true
                    while (changed && tail++ < MOTION_TAIL_FRAMES) {
                        changed = withFrameNanos { samples.record(it, progress.value, progress.target, progress.drawn) }
                    }
                    log.write(action, samples)
                    samples.clear()
                }
            }
        } finally {
            if (samples.size > 0) log.write(action, samples)
        }
    }
}

@Composable
fun MarkMovement(action: FrameAction, quiet: Duration = MOVEMENT_QUIET, progress: MotionProgress? = null, position: () -> Float) {
    val current by rememberUpdatedState(position)
    var moving by remember(action) { mutableStateOf(false) }
    LaunchedEffect(action) {
        snapshotFlow { current() }.drop(1).collectLatest {
            moving = true
            delay(quiet)
            moving = false
        }
    }
    MarkFrames(action, progress) { moving }
}
