@file:Suppress("ktlint:compose:compositionlocal-allowlist")

package app.fresence.card.tile

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.offset
import androidx.compose.ui.unit.toSize
import app.fresence.card.media.PLAYBACK_RIM_TAG
import app.fresence.media.EdgeTrack
import app.fresence.media.MIN_FRAME_INSET_PX
import app.fresence.media.MediaSlot
import app.fresence.media.insetByNormals
import app.fresence.media.mediaSlot
import fresence.content.v1.TileShape
import kotlin.math.roundToInt

internal class StageRim(val track: EdgeTrack) {
    fun pointAt(fraction: Float): Offset = track.pointAt(fraction)

    fun along(point: Offset): Float = track.fractionNear(point)

    fun encloses(point: Offset): Boolean = track.encloses(point)

    fun piece(fraction: Float, into: Path) = track.around(fraction / 2, track.length * fraction, into)

    fun tail(fraction: Float, into: Path) = track.around(1f - fraction / 2, track.length * fraction, into)

    fun played(progress: Float, unrolled: Float, into: Path) = piece(if (unrolled == 1f) progress else minOf(progress, unrolled / 2), into)
}

class StageRims {
    var built = 0
        private set

    private val cached = ArrayDeque<Pair<RimKey, StageRim>>()

    internal fun of(shape: TileShape, size: IntSize, density: Density, direction: LayoutDirection): StageRim? {
        if (size.width <= 0 || size.height <= 0) return null
        val key = RimKey(shape, size, density.density, direction)
        val hit = cached.indexOfFirst { it.first == key }
        if (hit >= 0) return cached.removeAt(hit).also(cached::addLast).second
        val box = size.toSize()
        built++
        val outline = shape.outline().createOutline(box, direction, density)
        val rim = EdgeTrack.inside(outline, box, with(density) { RimInset.toPx() })?.let(::StageRim) ?: return null
        cached.addLast(key to rim)
        if (cached.size > CACHED_RIMS) cached.removeFirst()
        return rim
    }

    private data class RimKey(val shape: TileShape, val size: IntSize, val density: Float, val direction: LayoutDirection)

    private companion object {
        const val CACHED_RIMS = 6
    }
}

@Stable
internal class StageRimSource(
    private val rims: StageRims,
    private val shape: TileShape,
    private val density: Density,
    private val direction: LayoutDirection,
    private val rested: IntSize?,
) {
    private var base: StageRim? = null
    private var baseSize = IntSize.Zero
    private val fitting = Matrix()
    private var scaleX = 1f
    private var scaleY = 1f

    fun exact(size: IntSize): StageRim? = rims.of(shape, size, density, direction)

    fun prepare(size: IntSize, settled: Boolean): StageRim? {
        if (size.width <= 0 || size.height <= 0) return null
        if (settled) {
            val rim = exact(size)
            base = rim
            baseSize = size
            scaleX = 1f
            scaleY = 1f
            return rim
        }
        if (base == null) {
            baseSize = rested?.takeIf { it.width > 0 && it.height > 0 } ?: size
            base = exact(baseSize)
        }
        scaleX = size.width.toFloat() / baseSize.width
        scaleY = size.height.toFloat() / baseSize.height
        return base
    }

    fun fit(path: Path) {
        if (scaleX == 1f && scaleY == 1f) return
        fitting.reset()
        fitting.scale(scaleX, scaleY)
        path.transform(fitting)
    }

    fun fit(point: Offset): Offset = Offset(point.x * scaleX, point.y * scaleY)
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun RimSeek(source: StageRimSource, playback: SeriesPlayback, modifier: Modifier) {
    val piece = remember { Path() }
    val tail = remember { Path() }
    val ink = Color.White
    val held by animateFloatAsState(if (playback.seek != null || playback.paused) 1f else 0f, MaterialTheme.motionScheme.fastEffectsSpec())
    Spacer(
        modifier.testTag(PLAYBACK_RIM_TAG).drawBehind {
            val rim = source.prepare(IntSize(size.width.roundToInt(), size.height.roundToInt()), settled = false) ?: return@drawBehind
            val stroke = Stroke(lerp(RimStroke, RimHeldStroke, held).toPx(), cap = StrokeCap.Round)
            rim.piece(0f, piece)
            source.fit(piece)
            rim.tail(0f, tail)
            source.fit(tail)
            piece.addPath(tail)
            drawPath(piece, StageTrack, style = stroke)
            rim.played(playback.progress, 0f, piece)
            source.fit(piece)
            drawPath(piece, ink, style = stroke)
        },
    )
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
internal fun RimFarewell(shape: TileShape, playback: SeriesPlayback, stageRims: StageRims?, modifier: Modifier) {
    if (LocalTileOpening.current == null) return
    val density = LocalDensity.current
    val direction = LocalLayoutDirection.current
    val rims = stageRims ?: remember { StageRims() }
    val source = remember(rims, shape, density, direction) { StageRimSource(rims, shape, density, direction, rested = null) }
    if (!playback.seekable) return
    RimSeek(source, playback, modifier)
}

private val RimStroke = 3.dp
private val RimHeldStroke = 6.dp
val RimInset = 5.dp

private val NormalInsetShapes = setOf(TileShape.TILE_SHAPE_COOKIE, TileShape.TILE_SHAPE_CLOVER)

internal class FramedShape(private val tile: Shape, private val band: Dp, private val inset: Boolean) : Shape {
    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        val px = with(density) { band.toPx() }
        if (px < MIN_FRAME_INSET_PX) return tile.createOutline(size, layoutDirection, density)
        val whole = tile.createOutline(Size(size.width + 2 * px, size.height + 2 * px), layoutDirection, density)
        return Outline.Generic(
            Path().apply {
                addOutline(if (inset) whole.insetByNormals(px) else whole)
                translate(Offset(-px, -px))
            },
        )
    }
}

@Composable
internal fun Modifier.rimFrame(tileShape: TileShape, slot: MediaSlot?, band: () -> Dp): Modifier {
    val shape = tileShape.slot()
    val framed = tileShape in NormalInsetShapes
    val placed = layout { measurable, constraints ->
        val pad = band().roundToPx().coerceAtLeast(0)
        val placeable = measurable.measure(constraints.offset(-2 * pad, -2 * pad))
        layout(constraints.constrainWidth(placeable.width + 2 * pad), constraints.constrainHeight(placeable.height + 2 * pad)) {
            placeable.place(pad, pad)
        }
    }
    if (!framed) return placed.mediaSlot(slot, shape)
    // The layer's clip is also its hit test, and path ops fail on the inset polygon, so every tap would miss the tile. The layer
    // clips to the uninset hull, which holds the inset frame, and the frame clips the drawing only.
    return placed.mediaSlot(slot, shape, drawn = { FramedShape(it, band(), inset = false) }).drawWithCache {
        val frame = Path().apply { addOutline(FramedShape(shape, band(), inset = true).createOutline(size, layoutDirection, this@drawWithCache)) }
        onDrawWithContent { clipPath(frame) { this@onDrawWithContent.drawContent() } }
    }
}
