package app.fresence.media

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.util.lerp
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.Settle
import app.fresence.uikit.theme.rubber
import app.fresence.uikit.theme.unrubber
import kotlinx.coroutines.CoroutineScope

data class MediaZoomPose(val scale: Float = 1f, val offset: Offset = Offset.Zero)

class MediaZoom(scope: CoroutineScope) {
    private val progress = Settle(1f, scope, Motion.panel(Motion.RestFraction))
    private var from by mutableStateOf(MediaZoomPose())
    private var to by mutableStateOf(MediaZoomPose())
    private var rawScale = 1f
    private var rawOffset = Offset.Zero
    private var interrupted: MediaZoomPose? = null
    val pose: MediaZoomPose
        get() = MediaZoomPose(lerp(from.scale, to.scale, progress.value), androidx.compose.ui.geometry.lerp(from.offset, to.offset, progress.value))
    val zoomed: Boolean get() = pose.scale != 1f || pose.offset != Offset.Zero
    val running: Boolean get() = progress.running

    private var fitted: Size? = null
    private var room: Rect? = null

    fun reset(pose: MediaZoomPose = MediaZoomPose()) {
        follow(pose)
        rawScale = pose.scale
        rawOffset = pose.offset
    }

    suspend fun zoomOut() {
        if (!zoomed) return
        settle(MediaZoomPose())
        progress.await()
    }

    fun fit(size: Size, room: Rect = Rect(Offset.Zero, size)) {
        val before = fitted
        val roomBefore = this.room
        fitted = size
        this.room = room
        if (before == null || before == size && roomBefore == room || !zoomed) return
        from = from.copy(offset = bounded(from.offset, from.scale, size))
        to = to.copy(offset = bounded(to.offset, to.scale, size))
        rawOffset = bounded(rawOffset, rawScale.coerceIn(1f, MaxScale), size)
    }

    fun grab(frame: Rect?) {
        val drawn = pose
        interrupted = to.takeIf { running }
        follow(drawn)
        rawScale = when {
            drawn.scale < 1f -> 1f + unrubber(drawn.scale - 1f, 1f)
            drawn.scale > MaxScale -> MaxScale + unrubber(drawn.scale - MaxScale, MaxScale)
            else -> drawn.scale
        }
        rawOffset = if (frame == null) {
            drawn.offset
        } else {
            val (x, y) = ranges(drawn.scale, frame.size)
            fun axis(value: Float, range: ClosedFloatingPointRange<Float>, dimension: Float): Float {
                val clamped = value.coerceIn(range)
                return clamped + unrubber(value - clamped, dimension.coerceAtLeast(1f))
            }
            Offset(axis(drawn.offset.x, x, frame.width), axis(drawn.offset.y, y, frame.height))
        }
    }

    // Returns the sideways pan past the media's edge that the caller took over, 0 while the media keeps it all.
    fun transform(zoom: Float, pan: Offset, centroid: Offset, frame: Rect, takesPastEdge: (Float) -> Boolean = { false }): Float {
        val old = pose
        interrupted = null
        rawScale = (rawScale * zoom).coerceIn(0.01f, 100f)
        val scale = when {
            rawScale < 1f -> 1f + rubber(rawScale - 1f, 1f)
            rawScale > MaxScale -> MaxScale + rubber(rawScale - MaxScale, MaxScale)
            else -> rawScale
        }
        val focal = centroid - frame.center
        rawOffset = focal - (focal - rawOffset) * (scale / old.scale) + pan
        val past = rawOffset.x - rawOffset.x.coerceIn(ranges(scale, frame.size).first)
        val taken = if (past != 0f && takesPastEdge(past)) past else 0f
        rawOffset = rawOffset.copy(x = rawOffset.x - taken)
        follow(MediaZoomPose(scale, bounded(rawOffset, scale, frame.size, resist = true)))
        return taken
    }

    fun release(frame: Rect) {
        val resumed = interrupted
        interrupted = null
        if (resumed != null) {
            settle(resumed)
            return
        }
        val drawn = pose
        val scale = drawn.scale.coerceIn(1f, MaxScale)
        settle(MediaZoomPose(scale, bounded(drawn.offset, scale, frame.size)))
    }

    fun doubleTap(at: Offset, frame: Rect) {
        val drawn = pose
        val heading = if (running) to else drawn
        if (heading.scale != 1f || heading.offset != Offset.Zero) {
            settle(MediaZoomPose())
        } else {
            val offset = (at - frame.center) * (1f - DoubleTapScale / heading.scale)
            settle(MediaZoomPose(DoubleTapScale, bounded(offset, DoubleTapScale, frame.size)))
        }
    }

    private fun follow(pose: MediaZoomPose) {
        progress.follow(1f)
        from = pose
        to = pose
    }

    private fun settle(pose: MediaZoomPose) {
        val drawn = this.pose
        progress.follow(0f)
        from = drawn
        to = pose
        progress.settle(1f)
    }

    private fun bounded(offset: Offset, scale: Float, size: Size, resist: Boolean = false): Offset {
        val (x, y) = ranges(scale, size)
        fun axis(value: Float, range: ClosedFloatingPointRange<Float>, dimension: Float): Float {
            val clamped = value.coerceIn(range)
            return clamped + if (resist) rubber(value - clamped, dimension.coerceAtLeast(1f)) else 0f
        }
        return Offset(axis(offset.x, x, size.width), axis(offset.y, y, size.height))
    }

    // The media keeps covering the part of the room it covers centred on its frame, so a centred zoom stays put and only
    // pans as far as leaves no gap there.
    private fun ranges(scale: Float, size: Size): Pair<ClosedFloatingPointRange<Float>, ClosedFloatingPointRange<Float>> {
        val room = room?.takeIf { fitted == size } ?: Rect(Offset.Zero, size)
        fun axis(dimension: Float, low: Float, high: Float): ClosedFloatingPointRange<Float> {
            val half = dimension * scale.coerceAtLeast(1f) / 2f
            val centre = dimension / 2f
            val covered = maxOf(low, centre - half)..minOf(high, centre + half)
            val from = covered.endInclusive - half - centre
            val to = covered.start + half - centre
            return if (from <= to) from..to else (from + to) / 2f..(from + to) / 2f
        }
        return axis(size.width, room.left, room.right) to axis(size.height, room.top, room.bottom)
    }

    companion object {
        const val MaxScale = 4f
        const val DoubleTapScale = 2.5f
    }
}

const val MEDIA_ZOOM_TAG = "media_zoom"
