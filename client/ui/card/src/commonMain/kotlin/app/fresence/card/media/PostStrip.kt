package app.fresence.card.media

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.media.unfold.standingAt
import app.fresence.card.tile.SeriesItem
import app.fresence.uikit.GestureAxis
import app.fresence.uikit.GestureEffect
import app.fresence.uikit.GestureHandlers
import app.fresence.uikit.Symbol
import app.fresence.uikit.gestureOwner
import app.fresence.uikit.onArrowKeys
import app.fresence.uikit.rememberHaptics
import kotlin.math.roundToInt

fun viewerThumbTag(id: String) = "viewer_thumb_$id"

private val ThumbShape = RoundedCornerShape(12.dp)
private val ThumbPlayDisc = 20.dp
private val ThumbPlayGlyph = 14.dp
private const val THUMB_DIMMED = 0.6f
private const val THUMB_DISC_ALPHA = 0.55f

@Composable
internal fun rememberPostReel(viewer: MediaViewerState): PostReel {
    val scope = rememberCoroutineScope()
    val haptics = rememberHaptics()
    val reel = remember(viewer) { PostReel(viewer, scope, haptics) }
    LaunchedEffect(reel) { reel.turnPages() }
    return reel
}

@Composable
internal fun PostStrip(reel: PostReel, items: List<SeriesItem>, room: Dp, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    val count = items.size
    val ids = items.map { it.id }
    remember(reel, ids) { reel.shows(items) }
    LaunchedEffect(reel, ids) { reel.closeUp() }
    val row = remember(count, room, density) { StripRow(count, with(density) { room.toPx() }, density) }
    val latest by rememberUpdatedState(row)
    val seen by remember(row, reel) { derivedStateOf { row.seen(reel.position) } }
    val shown = reel.heading.coerceIn(0, (count - 1).coerceAtLeast(0))
    val handlers = GestureHandlers(
        onDragStart = {
            reel.take()
            reel.move(latest.posts(it.step.x))
        },
        onDrag = { reel.move(latest.posts(it.step.x)) },
        onTap = { reel.pick(latest.at(it.position.x, reel.position)) },
        onEnd = { effect, touch -> reel.letGo(if (effect == GestureEffect.Released) latest.posts(touch.velocity().x) else 0f) },
    )
    Box(
        modifier.width(room).height(StripThumb).testTag(VIEWER_DOTS)
            .semantics {
                stateDescription = "${shown + 1} / $count"
                progressBarRangeInfo = ProgressBarRangeInfo(shown.toFloat(), 0f..(count - 1).coerceAtLeast(1).toFloat(), (count - 2).coerceAtLeast(0))
                setProgress { value ->
                    reel.pick(value.roundToInt().coerceIn(0, count - 1))
                    true
                }
            }
            .onArrowKeys { reel.pick((shown + it).coerceIn(0, count - 1)) }
            .focusable()
            .clip(ThumbShape)
            .gestureOwner(reel, handlers, GestureAxis.Horizontal),
    ) {
        reel.gone?.let { item -> key(item.id) { PostThumb(item, { 0f }, { reel.presence(item.id) }) { reel.holeIn(row) } } }
        for (at in seen) {
            val item = items.getOrNull(at) ?: continue
            key(item.id) {
                PostThumb(item, { row.grown(at, reel.position) }, { reel.presence(item.id) }) { row.cell(at, reel.position, reel.shift) }
            }
        }
    }
}

@Composable
private fun PostThumb(item: SeriesItem, grown: () -> Float, presence: () -> Float, stands: () -> Rect) {
    val colors = MaterialTheme.colorScheme
    val side = with(LocalDensity.current) { StripThumbWide.roundToPx() }
    Box(Modifier.standingAt(stands).graphicsLayer { alpha = presence() }.testTag(viewerThumbTag(item.id)), contentAlignment = Alignment.Center) {
        Box(
            Modifier.fillMaxSize().graphicsLayer { alpha = lerp(THUMB_DIMMED, 1f, grown()) }.clip(ThumbShape).background(colors.surfaceContainerHighest),
        ) { SeriesStill(item, cropped = true, side, Modifier.requiredSize(StripThumbWide, StripThumb), live = false) }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = grown() }.border(2.dp, colors.primary, ThumbShape))
        if (item is SeriesItem.Reel) {
            Box(Modifier.size(ThumbPlayDisc).background(Color.Black.copy(alpha = THUMB_DISC_ALPHA), CircleShape), contentAlignment = Alignment.Center) {
                Symbol("play_arrow", size = ThumbPlayGlyph, tint = Color.White)
            }
        }
    }
}
