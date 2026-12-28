package app.fresence.card.media

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.tile.SeriesItem
import app.fresence.uikit.theme.OnMedia
import app.fresence.uikit.theme.OnMediaTrack
import kotlin.math.floor
import kotlin.math.roundToInt

internal val SegmentHeight = 2.dp
private val SegmentGap = 4.dp
private val CrowdedGap = 2.dp
private const val CROWDED_FROM = 7

/** How much of segment [at] is filled while the pager stands at [position]; [seen] is the played part of a post on screen. */
internal fun segmentFill(at: Int, position: Float, seen: (Int) -> Float): Float {
    val low = floor(position).toInt()
    fun standing(on: Int) = when {
        at < on -> 1f
        at > on -> 0f
        else -> seen(at)
    }
    return lerp(standing(low), standing(low + 1), position - low)
}

@Composable
internal fun PostSegments(viewer: MediaViewerState, friend: TileSite, items: List<SeriesItem>, modifier: Modifier = Modifier) {
    val count = items.size
    if (count == 0 || count == 1 && items.single() is SeriesItem.Shot) return
    val last = count - 1
    val heading = { viewer.within(friend, viewer.heading.toFloat()).roundToInt().coerceIn(0, last) }
    val steps = if (count == 1) {
        Modifier
    } else {
        Modifier.testTag(VIEWER_DOTS).semantics {
            stateDescription = "${heading() + 1} / $count"
            progressBarRangeInfo = ProgressBarRangeInfo(heading().toFloat(), 0f..last.toFloat(), count - 2)
            setProgress { value ->
                viewer.pick(viewer.heading + value.roundToInt().coerceIn(0, last) - heading())
                true
            }
        }
    }
    Canvas(modifier.then(steps).fillMaxWidth().height(SegmentHeight)) {
        val gap = (if (count < CROWDED_FROM) SegmentGap else CrowdedGap).toPx()
        val width = (size.width - gap * last) / count
        val cap = size.height / 2
        val position = viewer.within(friend, viewer.position).coerceIn(0f, last.toFloat())
        fun line(at: Int, share: Float, color: Color) {
            val left = at * (width + gap) + cap
            drawLine(color, Offset(left, cap), Offset(left + (width - 2 * cap) * share, cap), size.height, StrokeCap.Round)
        }
        items.indices.forEach { at ->
            line(at, 1f, OnMediaTrack)
            val fill = segmentFill(at, position) { viewer.seenPart(items[it]) }
            if (fill > 0f) line(at, fill, OnMedia)
        }
    }
}

private fun MediaViewerState.seenPart(item: SeriesItem): Float = when (item) {
    is SeriesItem.Shot -> 1f
    is SeriesItem.Reel -> playbacks[item.id]?.progress ?: 0f
}
