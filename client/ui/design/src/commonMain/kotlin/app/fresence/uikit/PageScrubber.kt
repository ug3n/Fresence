package app.fresence.uikit

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.roundToInt

const val PAGE_DOTS_MAX = 7

private val ScrubberHeight = 48.dp
private val ScrubberInset = 16.dp
private val TrackWidth = 240.dp
private val TrackPill = 32.dp
private val TickSize = 4.dp
private val ThumbHeight = 8.dp
private val ThumbActiveHeight = 12.dp
private val ThumbActiveWidth = 32.dp
private val BubbleGap = 4.dp
private val BubbleMaxWidth = 200.dp
private val TickMinStep = 6.dp

// Up to PAGE_DOTS_MAX pages it is pager dots, past that a track with a thumb; a tap selects a page, a drag across scrubs.
@Composable
@Suppress("ktlint:standard:max-line-length")
fun PageScrubber(
    count: Int,
    position: () -> Float,
    title: (Int) -> String,
    onSelect: (Int) -> Unit,
    onScrub: (Int) -> Unit,
    modifier: Modifier = Modifier,
    bubble: Boolean = true,
) {
    val latestPosition by rememberUpdatedState(position)
    val shown by remember(count) { derivedStateOf { latestPosition().roundToInt().coerceIn(0, (count - 1).coerceAtLeast(0)) } }
    val dots = count <= PAGE_DOTS_MAX
    val width = if (dots) pagerDotsWidth(count) + ScrubberInset * 2 else TrackWidth
    val colors = MaterialTheme.colorScheme
    val haptics = rememberHaptics()
    var scrubbing by remember { mutableStateOf(false) }
    val select by rememberUpdatedState(onSelect)
    val scrub by rememberUpdatedState(onScrub)
    val latestShown by rememberUpdatedState(shown)
    fun Density.indexAt(x: Float): Int {
        val span = width.toPx() - ScrubberInset.toPx() * 2
        val along = (x - ScrubberInset.toPx()) / span
        return (if (dots) (along * count).toInt() else (along * (count - 1)).roundToInt()).coerceIn(0, count - 1)
    }
    val label = title(shown)
    val density = LocalDensity.current
    var last by remember { mutableIntStateOf(0) }
    fun follow(x: Float) {
        val index = with(density) { indexAt(x) }
        if (index == last) return
        last = index
        haptics.play(Haptic.SCRUB_STEP)
        scrub(index)
    }
    val handlers = GestureHandlers(
        onDragStart = {
            scrubbing = true
            last = latestShown
            follow(it.position.x)
        },
        onDrag = { follow(it.position.x) },
        onTap = { select(with(density) { indexAt(it.position.x) }) },
        onEnd = { _, _ -> scrubbing = false },
    )
    Box(
        modifier.width(width).height(ScrubberHeight)
            .semantics {
                stateDescription = label
                progressBarRangeInfo = ProgressBarRangeInfo(shown.toFloat(), 0f..(count - 1).coerceAtLeast(1).toFloat(), (count - 2).coerceAtLeast(0))
                setProgress { value ->
                    select(value.roundToInt().coerceIn(0, count - 1))
                    true
                }
            }
            .onArrowKeys { select((shown + it).coerceIn(0, count - 1)) }
            .focusable()
            .pointerHoverIcon(PointerIcon.Hand)
            .gestureOwner(count, handlers, GestureAxis.Horizontal),
        Alignment.Center,
    ) {
        if (scrubbing && !dots) Box(Modifier.fillMaxWidth().height(TrackPill).clip(CircleShape).background(colors.surfaceContainerHighest))
        if (dots) {
            PagerDots(count, position)
        } else {
            Canvas(Modifier.fillMaxSize().padding(horizontal = ScrubberInset)) {
                val step = size.width / (count - 1)
                val y = size.height / 2
                drawLine(if (scrubbing) colors.outline else colors.outlineVariant, Offset(0f, y), Offset(size.width, y), 2.dp.toPx(), StrokeCap.Round)
                if (step >= TickMinStep.toPx()) repeat(count) { drawCircle(colors.outline, TickSize.toPx() / 2, Offset(it * step, y)) }
                val thumb = Size((if (scrubbing) ThumbActiveWidth else pagerDotsWidth(1)).toPx(), (if (scrubbing) ThumbActiveHeight else ThumbHeight).toPx())
                drawRoundRect(
                    if (scrubbing) colors.primary else colors.onSurface,
                    Offset(shown * step - thumb.width / 2, y - thumb.height / 2),
                    thumb,
                    CornerRadius(thumb.height / 2),
                )
            }
        }
        if (scrubbing && bubble) ScrubBubble(label, "${shown + 1} / $count", ScrubberInset + (width - ScrubberInset * 2) * shown / maxOf(1, count - 1), width)
    }
}

fun Modifier.onArrowKeys(onStep: (Int) -> Unit): Modifier = onKeyEvent { event ->
    val step = when (event.key) {
        Key.DirectionLeft -> -1
        Key.DirectionRight -> 1
        else -> return@onKeyEvent false
    }
    if (event.type == KeyEventType.KeyDown) onStep(step)
    true
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun BoxScope.ScrubBubble(
    title: String,
    caption: String?,
    thumb: Dp,
    width: Dp,
    top: Dp = (ScrubberHeight - TrackPill) / 2,
    maxWidth: Dp = BubbleMaxWidth,
) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier.align(Alignment.TopStart).layout { measurable, _ ->
            val bubble = measurable.measure(Constraints(maxWidth = maxWidth.roundToPx()))
            val room = width.roundToPx() - bubble.width
            val x = (thumb.roundToPx() - bubble.width / 2).coerceIn(minOf(0, room), maxOf(0, room))
            layout(0, 0) { bubble.place(x, top.roundToPx() - bubble.height - BubbleGap.roundToPx()) }
        },
    ) {
        Surface(color = colors.inverseSurface, shape = RoundedCornerShape(12.dp)) {
            Column(Modifier.padding(horizontal = 12.dp, vertical = 6.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(title, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (caption != null) Text(caption, style = MaterialTheme.typography.labelMedium, color = colors.inverseOnSurface.copy(alpha = 0.8f))
            }
        }
    }
}
