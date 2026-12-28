@file:Suppress(
    "ktlint:compose:compositionlocal-allowlist",
    "ktlint:compose:lambda-param-in-effect",
    "ktlint:compose:multiple-emitters-check",
    "ktlint:standard:max-line-length",
)

package app.fresence.media

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.center
import androidx.compose.ui.geometry.translate
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.rectangle
import kotlin.math.abs

private fun tileness(size: Size, screen: Size, tile: Size): Float {
    if (screen.isEmpty() || tile.isEmpty()) return 1f
    val across = screen.width - tile.width
    val along = screen.height - tile.height
    val (grown, span) = if (abs(across) >= abs(along)) (size.width - tile.width) to across else (size.height - tile.height) to along
    return if (abs(span) < 1f) 1f else 1f - (grown / span).coerceIn(0f, 1f)
}

/** What the picture is cut to on its way: the origin's aspect and roundness, the origin's own shape, or only corners that round off over the whole flight rect. */
enum class FlightCut { OriginAspect, OriginShape, Corners }

class FlightClip(
    private val tileSlot: MediaSlot,
    private val screenSlot: MediaSlot,
    private val screenFrame: () -> Size,
    private val tileFrame: () -> Size,
    private val cut: FlightCut,
    private val tileInset: () -> Dp = { 0.dp },
) {
    private val plain: Shape get() = tileSlot.shape.covering
    private val morphsTo: RoundedPolygon? get() = tileSlot.shape.polygon

    private fun tileCornerPx(tile: Size, density: Density): Float = tileSlot.shape.corner?.let { with(density) { it.toPx() } } ?: (tile.minDimension / 2)

    private fun screenCornerPx(density: Density): Float = screenSlot.shape.corner?.let { with(density) { it.toPx() } } ?: 0f

    private var grownFor = Size.Zero
    private var grown = 1f
    private var morphFor = Size.Zero
    private var morphOf: RoundedPolygon? = null
    private var morph: TileMorph? = null

    // Path.combine loses the rounded rect, and Skia then draws the mask of a plain path on the CPU and uploads it in every frame.
    fun outlineIn(size: Size, layoutDirection: LayoutDirection, density: Density): List<Path> {
        val corners = overlay(Rect(Offset.Zero, size), density)
        val shape = roundedShapeIn(size, layoutDirection, density)
            ?: return listOf(Path.combine(PathOperation.Intersect, corners.path(), shapeIn(size, layoutDirection, density)))
        return when {
            shape.holds(corners) -> listOf(corners)
            corners.holds(shape) -> listOf(shape)
            else -> listOf(corners, shape)
        }.map { it.path() }
    }

    fun overlayPath(bounds: Rect, density: Density): Path = overlay(bounds, density).path()

    private fun overlay(bounds: Rect, density: Density): RoundRect {
        val tile = tileFrame()
        if (cut == FlightCut.OriginAspect && !tile.isEmpty()) return croppedToTile(bounds, tile, density)
        val screenCorner = screenCornerPx(density)
        val tileCorner = tileCornerPx(tile, density)
        val tileness = tilenessAt(bounds.size)
        val corner = lerp(screenCorner, tileCorner, tileness)
        return RoundRect(bounds, CornerRadius(corner))
    }

    // An origin with no tile of its own (an avatar, a thumb) takes its own aspect and roundness while still a few times its size,
    // so the photo does not pass over the name as a wide pill.
    private fun croppedToTile(bounds: Rect, tile: Size, density: Density): RoundRect {
        val rect = croppedRect(bounds, tile)
        val tileCorner = tileCornerPx(tile, density)
        val screenCorner = screenCornerPx(density)
        val roundness = (tileCorner / tile.minDimension).coerceAtMost(FLIGHT_ROUNDNESS_MAX)
        val corner = lerp(screenCorner, rect.minDimension * roundness, croppedShare(bounds, tile))
        return RoundRect(rect, CornerRadius(corner))
    }

    fun visibleIn(bounds: Rect): Rect {
        val tile = tileFrame()
        return if (cut == FlightCut.OriginAspect && !tile.isEmpty()) croppedRect(bounds, tile) else bounds
    }

    private fun croppedShare(bounds: Rect, tile: Size): Float {
        val doneAt = tilenessAt(tile * CROP_DONE_AT_TILES).coerceAtLeast(CROP_RELEASE_LEAST_SHARE)
        return (tilenessAt(bounds.size) / doneAt).coerceIn(0f, 1f)
    }

    private fun croppedRect(bounds: Rect, tile: Size): Rect {
        val cropped = croppedShare(bounds, tile)
        val aspect = tile.width / tile.height
        val fit = if (bounds.width / bounds.height > aspect) Size(bounds.height * aspect, bounds.height) else Size(bounds.width, bounds.width / aspect)
        val size = Size(lerp(bounds.width, fit.width, cropped), lerp(bounds.height, fit.height, cropped))
        return Rect(bounds.center - Offset(size.width / 2, size.height / 2), size)
    }

    private fun tilenessAt(size: Size): Float = tileness(size, screenFrame(), tileFrame())

    fun shapeIn(bounds: Size, layoutDirection: LayoutDirection, density: Density): Path {
        val frame = screenFrame().takeUnless { it.isEmpty() } ?: bounds
        morphFrom(frame, density)?.let { return it.framedPathIn(bounds, tilenessAt(bounds), with(density) { tileInset().toPx() }) }
        if (cut == FlightCut.Corners) return Path().apply { addRect(Rect(Offset.Zero, bounds)) }
        val size = grownSize(bounds, frame, layoutDirection, density)
        return Path().apply {
            addOutline(plain.createOutline(size, layoutDirection, density))
            translate(centring(size, bounds))
        }
    }

    private fun roundedShapeIn(bounds: Size, layoutDirection: LayoutDirection, density: Density): RoundRect? {
        if (morphsTo != null) return null
        if (cut == FlightCut.Corners) return RoundRect(Rect(Offset.Zero, bounds))
        val frame = screenFrame().takeUnless { it.isEmpty() } ?: bounds
        val size = grownSize(bounds, frame, layoutDirection, density)
        return when (val outline = plain.createOutline(size, layoutDirection, density)) {
            is Outline.Rounded -> outline.roundRect
            is Outline.Rectangle -> RoundRect(outline.rect)
            is Outline.Generic -> null
        }?.translate(centring(size, bounds))
    }

    private fun centring(size: Size, bounds: Size) = Offset((bounds.width - size.width) / 2, (bounds.height - size.height) / 2)

    private fun grownSize(bounds: Size, frame: Size, layoutDirection: LayoutDirection, density: Density): Size {
        if (frame != grownFor) {
            grown = coveringGrow(frame, plain, layoutDirection, density)
            grownFor = frame
        }
        return bounds * lerp(grown, 1f, tilenessAt(bounds))
    }

    // The unit square is stretched to the bounds, so a rounding over the longer side keeps both radii inside the screen frame's own corner.
    private fun morphFrom(frame: Size, density: Density): TileMorph? {
        val polygon = morphsTo ?: return null
        val made = morph
        if (made != null && frame == morphFor && polygon === morphOf) return made
        val rounding = screenCornerPx(density) / frame.maxDimension
        return TileMorph(polygon, rounding.coerceIn(0f, MORPH_ROUNDING_MAX)).also {
            morph = it
            morphFor = frame
            morphOf = polygon
        }
    }
}

private fun RoundRect.path(): Path = Path().also { it.addRoundRect(this) }

private fun RoundRect.holds(inner: RoundRect): Boolean {
    fun corner(outerRadius: CornerRadius, innerRadius: CornerRadius, across: Float, along: Float): Boolean {
        val outer = outerRadius.x
        val own = innerRadius.x
        val apart = Offset((outer - across - own).coerceAtLeast(0f), (outer - along - own).coerceAtLeast(0f))
        return apart.getDistance() + own <= outer.coerceAtLeast(own) + SAME_EDGE_PX
    }
    val left = inner.left - left
    val top = inner.top - top
    val right = right - inner.right
    val bottom = bottom - inner.bottom
    return minOf(left, top, minOf(right, bottom)) >= -SAME_EDGE_PX &&
        corner(topLeftCornerRadius, inner.topLeftCornerRadius, left, top) &&
        corner(topRightCornerRadius, inner.topRightCornerRadius, right, top) &&
        corner(bottomRightCornerRadius, inner.bottomRightCornerRadius, right, bottom) &&
        corner(bottomLeftCornerRadius, inner.bottomLeftCornerRadius, left, bottom)
}

class TileMorph(polygon: RoundedPolygon, startRounding: Float = 0f) {
    private val morph =
        Morph(RoundedPolygon.rectangle(width = 1f, height = 1f, rounding = CornerRounding(startRounding), centerX = 0.5f, centerY = 0.5f), polygon)

    private val centre = polygon.cubics.flatMap {
        listOf(Offset(it.anchor0X, it.anchor0Y), Offset(it.control0X, it.control0Y), Offset(it.control1X, it.control1Y), Offset(it.anchor1X, it.anchor1Y))
    }.let { points ->
        Offset((points.minOf { it.x } + points.maxOf { it.x }) / 2, (points.minOf { it.y } + points.maxOf { it.y }) / 2)
    }

    fun pathIn(size: Size, progress: Float): Path {
        val path = Path()
        morph.asCubics(progress).forEachIndexed { index, cubic ->
            if (index == 0) path.moveTo(cubic.anchor0X * size.width, cubic.anchor0Y * size.height)
            path.cubicTo(
                cubic.control0X * size.width,
                cubic.control0Y * size.height,
                cubic.control1X * size.width,
                cubic.control1Y * size.height,
                cubic.anchor1X * size.width,
                cubic.anchor1Y * size.height,
            )
        }
        path.close()
        path.translate((size.center - Offset(centre.x * size.width, centre.y * size.height)) * progress)
        return path
    }

    // Lands on the frame rimFrame clips a ringed tile to, so the outline does not change when the tile takes over.
    fun framedPathIn(size: Size, progress: Float, tileInset: Float): Path {
        val inset = tileInset * progress
        if (inset < MIN_FRAME_INSET_PX) return pathIn(size, progress)
        val whole = pathIn(Size(size.width + 2 * inset, size.height + 2 * inset), progress)
        return Path().apply {
            addOutline(Outline.Generic(whole).insetByNormals(inset))
            translate(Offset(-inset, -inset))
        }
    }
}

private fun coveringGrow(frame: Size, outline: Shape, layoutDirection: LayoutDirection, density: Density): Float {
    if (frame.isEmpty()) return 1f
    val rect = Path().apply { addRect(Rect(0f, 0f, frame.width, frame.height)) }
    fun covers(grow: Float): Boolean {
        val size = frame * grow
        val shape = Path().apply { addOutline(outline.createOutline(size, layoutDirection, density)) }
        shape.translate(Offset.Zero - Offset(size.width - frame.width, size.height - frame.height) / 2f)
        val missed = Path.combine(PathOperation.Difference, rect, shape).getBounds()
        return missed.width < COVERAGE_SLACK_PX || missed.height < COVERAGE_SLACK_PX
    }
    var low = 1f
    var high = OUTLINE_MAX_GROW
    repeat(COVERAGE_STEPS) {
        val middle = (low + high) / 2
        if (covers(middle)) high = middle else low = middle
    }
    return high
}

private const val MORPH_ROUNDING_MAX = 0.5f
private const val CROP_DONE_AT_TILES = 2f
private const val CROP_RELEASE_LEAST_SHARE = 0.5f

// Skia clips a rounded rect with half-size corners as an oval, a GPU pipeline of its own that compiled for 13-21 ms on the first
// frame it was drawn on the Pixel 6 Pro; just under a half keeps the clip a rounded rect like the frames before it.
private const val FLIGHT_ROUNDNESS_MAX = 0.49f
private const val OUTLINE_MAX_GROW = 3f
private const val COVERAGE_STEPS = 12
private const val COVERAGE_SLACK_PX = 0.5f
private const val SAME_EDGE_PX = 0.01f
const val MIN_FRAME_INSET_PX = 0.5f
