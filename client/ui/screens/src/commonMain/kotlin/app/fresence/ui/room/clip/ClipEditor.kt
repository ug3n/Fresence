@file:Suppress("ktlint:compose:mutable-state-autoboxing")

package app.fresence.ui.room.clip

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.fresence.card.resources.clip_preview_pause
import app.fresence.card.resources.clip_preview_play
import app.fresence.card.resources.clip_sound_on
import app.fresence.card.tile.ClipGlyph
import app.fresence.card.tile.ClipGlyphDisc
import app.fresence.media.ClipVideo
import app.fresence.media.SeekRequest
import app.fresence.ui.clip.ClipCut
import app.fresence.ui.input.excludeSystemGestures
import app.fresence.ui.platform.ClipFrames
import app.fresence.ui.platform.ClipTake
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.clip_reset
import app.fresence.ui.resources.clip_sound_off
import app.fresence.ui.resources.clip_trim_end
import app.fresence.ui.resources.clip_trim_start
import app.fresence.ui.resources.clip_undo
import app.fresence.ui.room.sticker.EditorMaxWidth
import app.fresence.uikit.Haptic
import app.fresence.uikit.Haptics
import app.fresence.uikit.IconButton
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.awaitUntil
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.theme.MonoFamily
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.clock
import app.fresence.uikit.time.decimalSeparator
import kotlinx.coroutines.flow.collectIndexed
import kotlinx.coroutines.withTimeoutOrNull
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import app.fresence.card.resources.Res as CardRes

internal val ClipStripHeight = 56.dp
internal val ClipHandleWidth = 16.dp
val ClipTrimInset = 24.dp
private val HandleReach = 24.dp
private val SnapReach = 12.dp
private val EdgeWidth = 3.dp
private val PlayheadWidth = 3.dp
private val MarkReach = 8.dp
private val MarkDot = 3.dp
private val TickGap = 6.dp
private val WholeTick = 10.dp
private val TenthTick = 5.dp
private val PlaybackSlack = 100.milliseconds
private val Tenth = 100.milliseconds

// A fresh TextureView shows black for its first frames, so the player fades in only once playback has moved a few times.
private const val PLAYER_SETTLE_MOVES = 3
private val PlayerSettleLimit = 500.milliseconds
private const val STRIP_FRAMES = 8
private const val OUTSIDE_DIM = 0.62f
private const val TENTHS = 10

enum class TrimHandle { START, END }

data class TrimDrag(val handle: TrimHandle, val cut: ClipCut, val window: ClosedRange<Duration>?)

@Stable
class ClipEditor(val take: ClipTake, carried: ClipCut? = null) {
    var edits by mutableStateOf(ClipEdits(take.length, take.marks).let { fresh -> carried?.let { fresh.commit(it.copy(end = take.length)) } ?: fresh })
    var drag by mutableStateOf<TrimDrag?>(null)
    var scrub by mutableStateOf<Duration?>(null)
    var paused by mutableStateOf<Duration?>(null)
    var frozen by mutableStateOf<Duration?>(null)
    var position by mutableStateOf(Duration.ZERO)
    var length by mutableStateOf<Duration?>(null)

    val cut: ClipCut get() = drag?.cut ?: edits.cut

    val pausedAt: Duration? get() = paused?.coerceIn(cut.start, cut.end)

    fun freeze(): Pair<String, Duration> {
        val at = frozen ?: pausedAt ?: position.coerceIn(cut.start, cut.end)
        frozen = at
        return take.file to at
    }

    fun togglePause() {
        paused = if (paused == null) position.coerceIn(cut.start, cut.end) else null
    }

    val sent: ClipCut? get() = edits.cut.takeIf { edits.changed }

    val carried: ClipCut? get() = sent?.copy(end = Duration.INFINITE)
}

@Stable
private class TrimSeeks(private val editor: ClipEditor) {
    private var restart by mutableStateOf<Duration?>(null)
    private var restarts by mutableIntStateOf(0)

    val request: SeekRequest? get() = (editor.scrub ?: editor.frozen ?: restart)?.let { SeekRequest(it, restarts) }

    fun played(position: Duration) {
        val cut = editor.cut
        if (position >= cut.end || position < cut.start - PlaybackSlack) startOver()
    }

    fun startOver() {
        if (restart != null || editor.scrub != null || editor.frozen != null || editor.paused != null) return
        restarts++
        restart = editor.cut.start
    }

    fun reached(at: Duration) {
        if (at == restart) restart = null
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check", "ktlint:standard:max-line-length")
fun ClipTrimPlayer(editor: ClipEditor, modifier: Modifier, enabled: Boolean = true) {
    val seeks = remember(editor) { TrimSeeks(editor) }
    val haptics = rememberHaptics()
    val paused = editor.paused != null
    val shown = remember(editor) { Animatable(0f) }
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    var moves by remember(editor) { mutableIntStateOf(0) }
    LaunchedEffect(editor) {
        awaitUntil(PlayerSettleLimit) { moves >= PLAYER_SETTLE_MOVES }
        shown.animateTo(1f, fade)
    }
    Box(
        modifier.graphicsLayer { alpha = shown.value }.then(
            if (!enabled) {
                Modifier
            } else {
                Modifier.clickable(
                    interactionSource = null,
                    indication = null,
                    onClickLabel = stringResource(if (paused) CardRes.string.clip_preview_play else CardRes.string.clip_preview_pause),
                ) {
                    editor.togglePause()
                    haptics.play(if (paused) Haptic.CLIP_RESUMED else Haptic.CLIP_PAUSED)
                }
            },
        ),
        contentAlignment = Alignment.Center,
    ) {
        ClipVideo(
            editor.take.file,
            sound = !editor.cut.muted,
            limit = null,
            onEnded = { seeks.startOver() },
            modifier = Modifier.fillMaxSize(),
            onProgress = { position, length ->
                if (position != editor.position) moves++
                editor.position = position
                editor.length = length
                seeks.played(position)
            },
            pausedAt = editor.pausedAt,
            seek = seeks.request,
            onSeeked = { _, at -> seeks.reached(at) },
        )
        AnimatedVisibility(paused && enabled, enter = fadeIn(fade), exit = fadeOut(fade)) {
            ClipGlyphDisc(ClipGlyph.Play)
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-missing-check", "ktlint:standard:max-line-length")
fun BoxScope.ClipTrimBadges(editor: ClipEditor) {
    val shown = editor.drag?.let { if (it.handle == TrimHandle.START) it.cut.start else it.cut.end }
    if (shown != null) {
        val colors = MaterialTheme.colorScheme
        Text(
            preciseTime(shown, decimalSeparator()),
            Modifier.align(
                Alignment.TopCenter,
            ).padding(top = 32.dp).background(colors.inverseSurface, RoundedCornerShape(8.dp)).padding(horizontal = 8.dp, vertical = 4.dp),
            color = colors.inverseOnSurface,
            style = MaterialTheme.typography.labelLarge,
            fontFamily = MonoFamily,
        )
    }
}

const val CLIP_TRIM_PANEL_TAG = "clip-trim-panel"

@Composable
fun ClipTrimPanel(editor: ClipEditor, frames: ClipFrames, modifier: Modifier = Modifier, inset: Dp = ClipTrimInset) {
    Column(
        modifier.widthIn(max = EditorMaxWidth + inset * 2).fillMaxWidth().padding(horizontal = inset).testTag(CLIP_TRIM_PANEL_TAG),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(TickGap),
    ) {
        TrimStrip(editor, frames)
        ClipEditBar(editor)
    }
}

@Composable
private fun ClipEditBar(editor: ClipEditor) {
    val edits = editor.edits
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.weight(1f)) {
            val undo = stringResource(Res.string.clip_undo)
            Tooltip(undo) {
                IconButton(onClick = { editor.edits = edits.undo() }, enabled = edits.canUndo, shapes = IconButtonDefaults.shapes()) {
                    Symbol("undo", contentDescription = undo)
                }
            }
            AnimatedVisibility(edits.changed, enter = fadeIn(), exit = fadeOut()) {
                val reset = stringResource(Res.string.clip_reset)
                Tooltip(reset) {
                    IconButton(onClick = { editor.edits = edits.reset() }, shapes = IconButtonDefaults.shapes()) {
                        Symbol("restart_alt", contentDescription = reset)
                    }
                }
            }
        }
        val cut = editor.cut
        val played = if (editor.drag == null) (editor.position - cut.start).coerceIn(Duration.ZERO, cut.end - cut.start) else Duration.ZERO
        Text(
            "${clock(played).text()} / ${clock(cut.end - cut.start).text()}",
            style = MaterialTheme.typography.labelLarge,
            fontFamily = MonoFamily,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val muted = edits.cut.muted
        val sound = stringResource(if (muted) Res.string.clip_sound_off else CardRes.string.clip_sound_on)
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
            Tooltip(sound) {
                IconButton(onClick = { editor.edits = edits.toggleSound() }, shapes = IconButtonDefaults.shapes()) {
                    Symbol(if (muted) "volume_off" else "volume_up", contentDescription = sound)
                }
            }
        }
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun TrimStrip(editor: ClipEditor, source: ClipFrames) {
    val density = LocalDensity.current
    val haptics = rememberHaptics()
    val take = editor.take
    val whole = Duration.ZERO..take.length
    val window = editor.drag?.window ?: whole
    val side = with(density) { ClipStripHeight.roundToPx() }
    val wholeFrames = rememberStripFrames(source, take, whole, side)
    val zoomedFrames = rememberStripFrames(source, take, editor.drag?.window, side)
    val frames = standInFor(if (window == whole) wholeFrames else zoomedFrames, wholeFrames, take.cover)
    var trackWidth by remember { mutableStateOf(0f) }
    val colors = MaterialTheme.colorScheme
    val startLabel = stringResource(Res.string.clip_trim_start)
    val endLabel = stringResource(Res.string.clip_trim_end)
    Box(
        Modifier
            .fillMaxWidth()
            .height(ClipStripHeight)
            .onSizeChanged { trackWidth = it.width - with(density) { ClipHandleWidth.toPx() } * 2 }
            .excludeSystemGestures(HandleReach)
            .pointerInput(editor, haptics) { trimGestures(editor, { trackWidth }, haptics) },
    ) {
        Row(Modifier.fillMaxSize().padding(horizontal = ClipHandleWidth).clip(RoundedCornerShape(8.dp)).background(colors.surfaceContainerHighest)) {
            repeat(STRIP_FRAMES) { i ->
                AnimatedContent(frames[i], Modifier.weight(1f).fillMaxHeight(), transitionSpec = { fadeOver }) { frame ->
                    if (frame != null) Image(frame, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
        }
        val cut = editor.cut
        Canvas(Modifier.fillMaxSize().padding(horizontal = ClipHandleWidth)) {
            fun x(t: Duration) = size.width * span(t, window)
            drawTrim(x(cut.start), x(cut.end), colors.primary, colors.onPrimary, colors.scrim, (cut.start in window) to (cut.end in window))
            take.marks.filter { it in window }.forEach { mark ->
                val at = x(mark)
                drawLine(colors.onSurface, Offset(at, -MarkReach.toPx()), Offset(at, 0f), 2.dp.toPx(), StrokeCap.Round)
                drawCircle(colors.onSurface, MarkDot.toPx(), Offset(at, -MarkReach.toPx()))
            }
            if (editor.drag == null) {
                val p = x(editor.position.coerceIn(cut.start, cut.end))
                drawLine(colors.inverseSurface, Offset(p, -4.dp.toPx()), Offset(p, size.height + 4.dp.toPx()), PlayheadWidth.toPx(), StrokeCap.Round)
            }
            if (window != whole) drawTenths(window, colors.onSurfaceVariant) { x(it) }
        }
        val handleWidthPx = with(density) { ClipHandleWidth.toPx() }
        val separator = decimalSeparator()
        for ((handle, at) in listOf(TrimHandle.START to cut.start, TrimHandle.END to cut.end)) {
            val left = if (handle == TrimHandle.START) 0f else handleWidthPx
            Box(
                Modifier
                    .offset { IntOffset((left + trackWidth * span(at, window)).roundToInt(), 0) }
                    .width(ClipHandleWidth)
                    .fillMaxHeight()
                    .semantics {
                        contentDescription = if (handle == TrimHandle.START) startLabel else endLabel
                        stateDescription = preciseTime(at, separator)
                    },
            )
        }
    }
}

private fun DrawScope.drawTrim(from: Float, to: Float, color: Color, grip: Color, scrim: Color, shown: Pair<Boolean, Boolean>) {
    val dim = scrim.copy(alpha = OUTSIDE_DIM)
    val edge = EdgeWidth.toPx()
    val handle = ClipHandleWidth.toPx()
    val corner = CornerRadius(8.dp.toPx())
    clipPath(Path().apply { addRoundRect(RoundRect(0f, 0f, size.width, size.height, corner)) }) {
        drawRect(dim, Offset.Zero, Size(from, size.height))
        drawRect(dim, Offset(to, 0f), Size(size.width - to, size.height))
    }
    val startCorner = if (shown.first) corner else CornerRadius.Zero
    val endCorner = if (shown.second) corner else CornerRadius.Zero
    val frame = Path().apply {
        fillType = PathFillType.EvenOdd
        addRoundRect(
            RoundRect(
                left = if (shown.first) from - handle else from,
                top = 0f,
                right = if (shown.second) to + handle else to,
                bottom = size.height,
                topLeftCornerRadius = startCorner,
                topRightCornerRadius = endCorner,
                bottomRightCornerRadius = endCorner,
                bottomLeftCornerRadius = startCorner,
            ),
        )
        addRect(Rect(from, edge, to, size.height - edge))
    }
    drawPath(frame, color)
    for ((left, visible) in listOf(from - handle to shown.first, to to shown.second)) {
        if (!visible) continue
        val middle = left + handle / 2
        drawLine(grip, Offset(middle, size.height * 0.35f), Offset(middle, size.height * 0.65f), 2.dp.toPx(), StrokeCap.Round)
    }
}

private fun DrawScope.drawTenths(window: ClosedRange<Duration>, color: Color, x: (Duration) -> Float) {
    var i = (window.start / Tenth).toInt()
    var t = Tenth * i
    val top = size.height + TickGap.toPx()
    while (t <= window.endInclusive) {
        if (t >= window.start) {
            val length = if (i % TENTHS == 0) WholeTick else TenthTick
            drawLine(color, Offset(x(t), top), Offset(x(t), top + length.toPx()), 1.dp.toPx())
        }
        t += Tenth
        i++
    }
}

private suspend fun PointerInputScope.trimGestures(editor: ClipEditor, trackWidth: () -> Float, haptics: Haptics) = awaitEachGesture {
    val down = awaitFirstDown()
    down.consume()
    val handlePx = ClipHandleWidth.toPx()
    val whole = Duration.ZERO..editor.take.length
    val committed = editor.edits.cut
    fun xOf(t: Duration) = handlePx + trackWidth() * span(t, whole)
    val handle = listOf(TrimHandle.START to xOf(committed.start) - handlePx / 2, TrimHandle.END to xOf(committed.end) + handlePx / 2)
        .filter { abs(it.second - down.position.x) <= HandleReach.toPx() }
        .minByOrNull { abs(it.second - down.position.x) }
        ?.first
    var window = whole
    var anchorX = down.position.x
    var anchorT = when (handle) {
        TrimHandle.START -> committed.start
        TrimHandle.END -> committed.end
        null -> whole.start + (whole.endInclusive - whole.start) * ((anchorX - handlePx) / trackWidth()).toDouble().coerceIn(0.0, 1.0)
    }
    var x = anchorX
    fun update() {
        val width = trackWidth().coerceAtLeast(1f)
        val range = window.endInclusive - window.start
        val t = anchorT + range * ((x - anchorX) / width).toDouble()
        val snap = range * (SnapReach.toPx() / width).toDouble()
        val zoomed = window.takeIf { it != whole }
        val before = editor.drag?.cut
        when (handle) {
            TrimHandle.START -> editor.edits.startAt(t, snap).let { cut ->
                editor.drag = TrimDrag(handle, cut, zoomed)
                editor.scrub = cut.start
                if (before != null && cut.start != before.start && cut.start in editor.take.marks) haptics.play(Haptic.TRIM_SNAPPED)
                if (before != null && cut.end != before.end && cut.end == editor.take.length) haptics.play(Haptic.TRIM_SNAPPED)
            }
            TrimHandle.END -> editor.edits.endAt(t, snap).let { cut ->
                editor.drag = TrimDrag(handle, cut, zoomed)
                editor.scrub = cut.end
                if (before != null && cut.end != before.end && cut.end in editor.take.marks) haptics.play(Haptic.TRIM_SNAPPED)
                if (before != null && cut.start != before.start && cut.start == Duration.ZERO) haptics.play(Haptic.TRIM_SNAPPED)
            }
            null -> editor.scrub = t.coerceIn(editor.cut.start, editor.cut.end)
        }
    }
    try {
        update()
        while (true) {
            val event = withTimeoutOrNull(ClipLoupeDwell.inWholeMilliseconds) { awaitPointerEvent() }
            if (event == null) {
                val held = editor.drag
                if (held != null && window == whole && editor.take.length > ClipLoupeSpan) {
                    val at = if (held.handle == TrimHandle.START) held.cut.start else held.cut.end
                    window = loupeAround(at, editor.take.length)
                    anchorX = x
                    anchorT = at
                    haptics.play(Haptic.TRIM_ZOOMED)
                    update()
                }
                continue
            }
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (!change.pressed) break
            change.consume()
            if (change.position.x != x) {
                x = change.position.x
                update()
            }
        }
    } finally {
        editor.drag?.let { editor.edits = editor.edits.commit(it.cut) }
        if (editor.paused != null) editor.scrub?.let { editor.paused = it }
        editor.drag = null
        editor.scrub = null
    }
}

@Composable
private fun rememberStripFrames(source: ClipFrames, take: ClipTake, range: ClosedRange<Duration>?, side: Int): List<ImageBitmap?> {
    val frames = remember { mutableStateListOf<ImageBitmap?>() }
    LaunchedEffect(source, take, range, side) {
        if (range == null) return@LaunchedEffect frames.clear()
        source.frames(take.file, framesAcross(range), side).collectIndexed { i, frame -> if (i < frames.size) frames[i] = frame else frames += frame }
    }
    return frames
}

private val fadeOver = fadeIn(Motion.pageFade) togetherWith fadeOut(Motion.goneUnderPageFade)

private fun standInFor(frames: List<ImageBitmap?>, whole: List<ImageBitmap?>, cover: ImageBitmap?): List<ImageBitmap?> {
    val standIn = cover ?: whole.firstNotNullOfOrNull { it }
    return List(STRIP_FRAMES) { frames.getOrNull(it) ?: whole.getOrNull(it) ?: standIn }
}

private fun framesAcross(range: ClosedRange<Duration>): List<Duration> =
    List(STRIP_FRAMES) { i -> range.start + (range.endInclusive - range.start) * ((i + 0.5) / STRIP_FRAMES) }

private fun span(t: Duration, range: ClosedRange<Duration>): Float {
    val length = range.endInclusive - range.start
    if (length <= Duration.ZERO) return 0f
    return ((t - range.start) / length).toFloat().coerceIn(0f, 1f)
}

private fun preciseTime(t: Duration, separator: String): String {
    val tenths = t.inWholeMilliseconds / Tenth.inWholeMilliseconds
    return "${clock(t).text()}$separator${tenths % TENTHS}"
}
