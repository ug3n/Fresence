package app.fresence.ui.room

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.AnimationState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateTo
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.toRect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fresence.model.UploadId
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.room.clip.ClipFabGlyph
import app.fresence.ui.room.clip.ClipFabSize
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.Motion
import kotlin.math.PI
import kotlin.math.ceil

internal val FabRingSize = ClipFabSize + 14.dp
internal val FabRingStroke = 4.dp
private val FabBadgeSize = 22.dp
private val FabBadgeGlyph = 15.dp
private const val FAB_RING_TRACK_ALPHA = 0.22f
private const val ARC_GAP = 5f
private const val MOST_ARCS = 20

@Immutable
data class FabUpload(val sending: Boolean = false, val checked: Boolean = false)

// Degrees clockwise from the top, round caps included.
internal data class RingArc(val start: Float, val end: Float) {
    val length: Float get() = end - start
}

// One arc per upload. A fraction of `parts` is the arc a new upload is still opening; a lone upload has no gap.
internal fun ringArcs(parts: Float): List<RingArc> {
    val each = 360f / parts
    val gap = ARC_GAP * (parts - 1).coerceIn(0f, 1f)
    return (0 until ceil(parts).toInt()).map { RingArc(each * it + gap / 2, minOf(each * (it + 1), 360f) - gap / 2) }
        .filter { it.length > 0f }
}

// Where the coloured line's path ends: it runs through the arcs alone, so no time is spent in a gap, and it never goes
// back when the arcs move.
internal class RingFront {
    private var reached = Float.NEGATIVE_INFINITY

    fun at(total: Float, arcs: List<RingArc>, cap: Float): Float {
        var left = total.coerceIn(0f, 1f) * arcs.fold(0f) { sum, arc -> sum + arc.length }
        val arc = arcs.firstOrNull { arc -> (left <= arc.length).also { if (!it) left -= arc.length } }
        val tip = (if (arc != null) arc.start + left else arcs.last().end) - cap
        reached = maxOf(reached, tip)
        return reached
    }
}

internal fun DrawScope.uploadArcs(parts: Float, total: Float, front: RingFront, color: Color, track: Color) {
    val line = FabRingStroke.toPx()
    val inset = Offset(line / 2, line / 2)
    val box = Size(size.width - line, size.height - line)
    val cap = (line / box.width) * (180f / PI.toFloat())
    val arcs = ringArcs(parts)
    fun pieces(ink: Color) = arcs.forEach { arc ->
        val own = minOf(cap, arc.length / 2)
        // Two round caps meeting at one point would darken its edge, so a closed ring is stroked whole.
        if (arc.length >= 360f) {
            drawArc(ink, -90f, 360f, false, inset, box, style = Stroke(line))
        } else {
            val stroke = Stroke(line * own / cap, cap = StrokeCap.Round)
            drawArc(ink, -90f + arc.start + own, maxOf(arc.length - own * 2, 0.01f), false, inset, box, style = stroke)
        }
    }
    pieces(track)
    val tip = front.at(total, arcs, cap)
    if (total <= 0f) return
    // The line is cut by the arcs, so it grows into the next one without a dot popping up there.
    val from = minOf(arcs.first().start + cap, tip)
    fun coloured() = drawArc(color, -90f + from, tip - from + 0.01f, false, inset, box, style = Stroke(line, cap = StrokeCap.Round))
    // A closed ring cuts nothing off the line, and a mask would only shimmer along its edge.
    if (arcs.first().length >= 360f) {
        coloured()
        return
    }
    val canvas = drawContext.canvas
    canvas.saveLayer(size.toRect(), Paint())
    coloured()
    canvas.saveLayer(size.toRect(), Paint().apply { blendMode = BlendMode.DstIn })
    pieces(color)
    canvas.restore()
    canvas.restore()
}

@Composable
internal fun UploadArcs(progress: () -> Float, parts: () -> Float, front: () -> RingFront, track: Color, modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    val told = modifier.requiredSize(FabRingSize).semantics(mergeDescendants = true) {
        progressBarRangeInfo = ProgressBarRangeInfo(progress().coerceIn(0f, 1f), 0f..1f)
    }
    Canvas(told) { uploadArcs(parts(), progress(), front(), color, track) }
}

@Composable
internal fun FabGlyph(checked: Boolean, tint: () -> Color, content: @Composable () -> Unit) {
    val shown by animateFloatAsState(if (checked) 1f else 0f, Motion.swapIn)
    Box(contentAlignment = Alignment.Center) {
        Box(Modifier.graphicsLayer { alpha = 1f - shown }) { content() }
        Box(Modifier.graphicsLayer { alpha = shown }) { Symbol("check", size = ClipFabGlyph, tint = tint()) }
    }
}

internal class RingLine(val send: Any?) {
    private val uploads = mutableSetOf<UploadId>()
    private val line = AnimationState(0f)
    private var aim = 0f
    private var moving = false
    val front = RingFront()

    suspend fun follow(ids: Set<UploadId>, sent: Float) {
        uploads += ids
        aim = maxOf(aim, sent)
        // A retarget keeps the clock of the move it cuts, or every update costs a standing frame.
        val cutsAMove = moving
        moving = true
        line.animateTo(aim, Motion.uploadFollow, sequentialAnimation = cutsAMove)
        moving = false
    }

    fun uploadsAs(id: UploadId) {
        uploads += id
    }

    fun holds(id: UploadId): Boolean = id in uploads

    fun rest() {
        moving = false
    }

    fun drawn(): Float = line.value
}

internal class UploadRing {
    private var current = RingLine(null)

    // A new name starts a new line; the one it replaces keeps what it has drawn while it fades.
    fun line(of: Any?): RingLine {
        if (of != current.send) current = RingLine(of)
        return current
    }

    // `of` names the line, `ids` the uploads that may take it over.
    suspend fun follow(ids: Set<UploadId>, sent: Float, of: Any?) = line(of).follow(ids, sent)

    fun uploadsAs(id: UploadId, of: Any) {
        if (of == current.send) current.uploadsAs(id)
    }

    fun rest() = current.rest()

    fun drawn(): Float = current.drawn()

    fun takeOver(id: UploadId, fallback: Float): Float = if (current.holds(id)) drawn() else fallback
}

@Composable
internal fun FabOutboxMark(
    sending: Boolean,
    sendingProgress: Float,
    waiting: Boolean,
    modifier: Modifier = Modifier,
    uploads: Set<UploadId> = emptySet(),
    ring: UploadRing = remember { UploadRing() },
    send: Any? = null,
    parts: Int = 1,
) {
    LaunchedEffect(ring, sending, send, uploads, sendingProgress) { if (sending) ring.follow(uploads, sendingProgress, send) else ring.rest() }
    DisposableEffect(ring) { onDispose(ring::rest) }
    val colors = MaterialTheme.colorScheme
    val enter = fadeIn(Motion.swapIn)
    val exit = fadeOut(Motion.swapOut)
    Box(modifier) {
        // A fading layer is clipped to its own node, so the ring's node has the ring's size, not the button's.
        AnimatedVisibility(sending, Modifier.align(Alignment.Center).requiredSize(FabRingSize), enter, exit) {
            val track = colors.primary.copy(alpha = FAB_RING_TRACK_ALPHA)
            val swap: AnimatedContentTransitionScope<Any?>.() -> ContentTransform = {
                fadeIn(Motion.swapIn) togetherWith fadeOut(Motion.swapOut)
            }
            AnimatedContent(lastWhile(send, sending), transitionSpec = swap, label = "upload ring") { of ->
                val line = remember { ring.line(of) }
                val arcs = lastWhile(parts.coerceIn(1, MOST_ARCS), sending && of == send)
                val split by animateFloatAsState(arcs.toFloat(), Motion.ringSplit)
                UploadArcs(line::drawn, { split }, line::front, track, Modifier.fillMaxSize())
            }
        }
        AnimatedVisibility(waiting && !sending, Modifier.align(Alignment.TopEnd), enter, exit) {
            Box(Modifier.size(FabBadgeSize).background(colors.surface, CircleShape), contentAlignment = Alignment.Center) {
                Symbol("schedule", size = FabBadgeGlyph, tint = colors.onSurfaceVariant)
            }
        }
    }
}
