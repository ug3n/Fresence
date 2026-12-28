package app.fresence.card.tile

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.asSkiaPath
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import app.fresence.card.sky.at
import app.fresence.media.FlightClip
import app.fresence.media.FlightCut
import app.fresence.media.MediaSlot
import app.fresence.media.SlotShape
import fresence.content.v1.TileShape
import org.jetbrains.skia.Point
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class FlightClipShapeTest {
    private val density = Density(2.6f)
    private val screen = Size(1080f, 1500f)
    private val tile = Size(900f, 700f)
    private val polygonShapes = listOf(TileShape.TILE_SHAPE_COOKIE, TileShape.TILE_SHAPE_CLOVER)

    private fun flight(tile: SlotShape, screenShape: SlotShape = SlotShape.Rectangle, screen: Size, tileSize: Size, cut: FlightCut, band: Dp = 0.dp) =
        FlightClip(MediaSlot(tile), MediaSlot(screenShape), { screen }, { tileSize }, cut, { band })

    private fun clip(shape: TileShape) = flight(shape.slot(), screen = screen, tileSize = tile, cut = FlightCut.OriginShape)

    private fun sizeAt(f: Float) = Size(screen.width + (tile.width - screen.width) * f, screen.height + (tile.height - screen.height) * f)

    private fun cornerBoxes(size: Size): List<Rect> {
        val w = size.width / 3
        val h = size.height / 3
        return listOf(
            Rect(0f, 0f, w, h),
            Rect(size.width - w, 0f, size.width, h),
            Rect(0f, size.height - h, w, size.height),
            Rect(size.width - w, size.height - h, size.width, size.height),
        )
    }

    private fun cutArea(overlay: Path, content: Path, box: Rect): Int {
        val outer = overlay.asSkiaPath()
        val inner = content.asSkiaPath()
        var count = 0
        var y = box.top
        while (y < box.bottom) {
            var x = box.left
            while (x < box.right) {
                if (outer.contains(Point(x, y)) && !inner.contains(Point(x, y))) count++
                x += SAMPLE
            }
            y += SAMPLE
        }
        return count
    }

    @Test
    fun theFourCornersOfThePhotoAreCutTogetherNotTwoFirst() {
        for (shape in polygonShapes) {
            val clip = clip(shape)
            for (step in 1..8) {
                val f = step * 0.05f
                val size = sizeAt(f)
                val overlay = clip.overlayPath(Rect(0f, 0f, size.width, size.height), density)
                val content = clip.shapeIn(size, LayoutDirection.Ltr, density)
                val cuts = cornerBoxes(size).map { cutArea(overlay, content, it) }
                assertTrue(cuts.max() <= cuts.min() * 1.75f, "$shape at $f: corners cut $cuts")
            }
        }
    }

    @Test
    fun theFullScreenPhotoIsNotClipped() {
        for (shape in polygonShapes) {
            val clip = clip(shape)
            val overlay = clip.overlayPath(Rect(0f, 0f, screen.width, screen.height), density)
            val content = clip.shapeIn(screen, LayoutDirection.Ltr, density)
            cornerBoxes(screen).forEach { assertEquals(0, cutArea(overlay, content, it), "$shape") }
        }
    }

    @Test
    fun onLandingTheClipIsTheTilesOwnShape() {
        for (shape in polygonShapes) {
            val landed = clip(shape).shapeIn(tile, LayoutDirection.Ltr, density)
            val own = Path().apply { addOutline(shape.outline().createOutline(tile, LayoutDirection.Ltr, density)) }
            val differing = differingSamples(landed, own)
            assertTrue(differing < 20, "$shape differs at $differing samples")
        }
    }

    @Test
    fun aSquarePhotoFlyingOutOfAWideThumbOverHalfTheScreenTallensOverTheFlightInsteadOfJumpingOnLanding() {
        val square = Size(1080f, 1080f)
        val thumb = Size(800f, 530f)
        val clip = flight(SlotShape.rounded(16.dp), SlotShape.rounded(28.dp), square, thumb, cut = FlightCut.OriginAspect)
        val heights = (20 downTo 0).map { step ->
            val f = step / 20f
            val size = Size(square.width + (thumb.width - square.width) * f, square.height + (thumb.height - square.height) * f)
            clip.overlayPath(Rect(Offset.Zero, size), density).getBounds().height / size.height
        }
        val steps = heights.zipWithNext { a, b -> b - a }
        assertTrue(steps.all { it <= MAX_CROP_STEP }, "the shown share of the photo's height per step $steps")
        assertEquals(1f, heights.last(), 0.01f, "the landed photo is still cropped to the thumb")
    }

    @Test
    fun aPhotoUnfoldingInItsCardFillsItsWholeFlightRectInsteadOfASmallCircleInIt() {
        val photo = Size(900f, 1200f)
        val face = Size(44f, 44f)
        val clip = flight(SlotShape.Circle, SlotShape.rounded(28.dp), photo, face, cut = FlightCut.Corners)
        for (step in 0..20) {
            val f = step / 20f
            val size = Size(face.width + (photo.width - face.width) * f, face.height + (photo.height - face.height) * f)
            val bounds = Rect(Offset.Zero, size)
            assertEquals(bounds, clip.visibleIn(bounds))
            val shown = Path().apply { op(clip.overlayPath(bounds, density), clip.shapeIn(size, LayoutDirection.Ltr, density), PathOperation.Intersect) }
            assertEquals(bounds, shown.getBounds(), "at $f")
            val corner = with(density) { 28.dp.toPx() }
            val rounded = Path().apply { addOutline(RoundedCornerShape(corner).createOutline(size, LayoutDirection.Ltr, density)) }
            assertEquals(0, cutArea(rounded, shown, bounds), "corners rounder than the open photo's at $f")
        }
    }

    @Test
    fun aClipLandingInARingedTileKeepsItsShapeWhenTheTileTakesOver() {
        val band = 9.dp
        for (shape in polygonShapes) {
            val clip = flight(shape.slot(), screen = screen, tileSize = tile, cut = FlightCut.OriginShape, band = band)
            val landed = clip.shapeIn(tile, LayoutDirection.Ltr, density)
            val frame = Path().apply { addOutline(FramedShape(shape.outline(), band, inset = true).createOutline(tile, LayoutDirection.Ltr, density)) }
            val differing = differingSamples(landed, frame)
            assertTrue(differing < 20, "$shape differs from the ringed tile frame at $differing samples")
        }
    }

    @Test
    fun aRoundedPhotoIsCutByRoundedRectsTheGpuClipsWithoutAMaskUploadedEveryFrame() {
        val slots = listOf(SlotShape.rounded(RoundedTileRadius), SlotShape.Circle, SlotShape.Rectangle)
        val tiles = listOf(tile, Size(110f, 110f), Size(300f, 520f))
        val cases = slots.flatMap { slot -> FlightCut.entries.flatMap { cut -> tiles.map { Triple(slot, cut, it) } } }
        for ((slot, cut, tileSize) in cases) {
            val clip = flight(slot, SlotShape.rounded(28.dp), screen, tileSize, cut)
            for (step in 0..20) {
                val f = step / 20f
                val size = Size(screen.width + (tileSize.width - screen.width) * f, screen.height + (tileSize.height - screen.height) * f)
                val at = "$cut from $tileSize at $f"
                val outline = clip.outlineIn(size, LayoutDirection.Ltr, density)
                assertTrue(outline.all { path -> path.asSkiaPath().let { it.isRRect != null || it.isRect != null || it.isOval != null } }, "a plain path, $at")
                val both = Path.combine(
                    PathOperation.Intersect,
                    clip.overlayPath(Rect(Offset.Zero, size), density),
                    clip.shapeIn(size, LayoutDirection.Ltr, density),
                )
                val drawn = outline.reduce { a, b -> Path.combine(PathOperation.Intersect, a, b) }
                val differing = differingSamples(drawn, both)
                assertTrue(differing <= 2, "$differing samples cut differently, $at")
            }
        }
    }

    @Test
    fun aRingedRoundedPhotoLandsWithTheTileRadiusNotASmallerConcentricOne() {
        val band = 9.dp
        val clip = flight(SlotShape.rounded(RoundedTileRadius), SlotShape.rounded(RoundedTileRadius), screen, tile, cut = FlightCut.OriginShape, band = band)
        val bounds = Rect(0f, 0f, tile.width, tile.height)
        val landed = Path().apply { op(clip.overlayPath(bounds, density), clip.shapeIn(tile, LayoutDirection.Ltr, density), PathOperation.Intersect) }
        val rounded = Path().apply { addOutline(RoundedCornerShape(RoundedTileRadius).createOutline(tile, LayoutDirection.Ltr, density)) }
        val differing = differingSamples(landed, rounded)
        assertTrue(differing <= 2, "the landed photo differs from the tile radius at $differing samples")
    }

    @Test
    fun aRoundedPhotoFlyingBetweenItsTileAndASquareScreenFrameRoundsFromTheTileRadiusToSquareWithoutAStep() {
        val clip = flight(SlotShape.rounded(RoundedTileRadius), SlotShape.Rectangle, screen, tile, cut = FlightCut.OriginShape)
        val tileRadius = with(density) { RoundedTileRadius.toPx() }
        val radii = (0..20).map { step ->
            val size = sizeAt(1f - step / 20f)
            cornerRadius(clip.overlayPath(Rect(0f, 0f, size.width, size.height), density))
        }
        assertEquals(tileRadius, radii.first(), CORNER_SLACK, "the landed tile corner $radii")
        assertEquals(0f, radii.last(), CORNER_SLACK, "the corner of the full screen photo $radii")
        radii.zipWithNext().forEach { (a, b) ->
            assertTrue(b <= a + CORNER_SLACK, "the corner grew while the photo grew $radii")
            assertTrue(a - b <= tileRadius / 4, "the corner stepped from $a to $b $radii")
        }
    }

    private fun differingSamples(a: Path, b: Path): Int {
        val first = a.asSkiaPath()
        val second = b.asSkiaPath()
        var y = 0f
        var differing = 0
        while (y < tile.height) {
            var x = 0f
            while (x < tile.width) {
                if (first.contains(Point(x, y)) != second.contains(Point(x, y))) differing++
                x += SAMPLE
            }
            y += SAMPLE
        }
        return differing
    }

    @Test
    fun theShapeDoesNotJumpToSharpCornersAsTheFlightLeavesTheRoundedScreenFrame() {
        val photo = Size(984f, 656f)
        val square = Size(410f, 410f)
        for (shape in polygonShapes) {
            val clip = flight(shape.slot(), SlotShape.rounded(28.dp), photo, square, cut = FlightCut.OriginShape)
            for (f in listOf(0.02f, 0.05f, 0.1f)) {
                val size = Size(photo.width + (square.width - photo.width) * f, photo.height + (square.height - photo.height) * f)
                val turn = sharpestTurn(clip.shapeIn(size, LayoutDirection.Ltr, density))
                assertTrue(turn < 15f, "$shape at $f turns $turn degrees at once")
            }
        }
    }

    private fun sharpestTurn(path: Path): Float {
        val measure = PathMeasure().apply { setPath(path, true) }
        var previous: Float? = null
        var sharpest = 0f
        var at = 0f
        while (at < measure.length) {
            val tangent = measure.getTangent(at)
            val angle = Math.toDegrees(atan2(tangent.y, tangent.x).toDouble()).toFloat()
            previous?.let { sharpest = maxOf(sharpest, abs(angle - it).let { turn -> if (turn > 180f) 360f - turn else turn }) }
            previous = angle
            at += SAMPLE
        }
        return sharpest
    }

    @Test
    fun aWidePhotoFlyingToTheAvatarIsACircleByTwiceTheAvatarNotAWidePill() {
        val avatar = Size(104f, 104f)
        val photo = Size(1080f, 720f)
        val clip = flight(SlotShape.rounded(20.dp), screen = photo, tileSize = avatar, cut = FlightCut.OriginAspect)
        fun boundsAt(f: Float) = Rect(Offset.Zero, Size(photo.width + (avatar.width - photo.width) * f, photo.height + (avatar.height - photo.height) * f))
        val full = clip.overlayPath(boundsAt(0f), density).getBounds()
        assertEquals(photo.width, full.width, 0.5f)
        val twice = boundsAt((photo.width - 2 * avatar.width) / (photo.width - avatar.width))
        val shape = clip.overlayPath(twice, density)
        val box = shape.getBounds()
        assertEquals(box.width, box.height, 0.5f, "a square crop, not $box")
        val skia = shape.asSkiaPath()
        assertTrue(skia.contains(Point(box.center.x, box.center.y)))
        assertTrue(!skia.contains(Point(box.left + box.width * 0.1f, box.top + box.height * 0.1f)), "rounded to a circle")
    }

    @Test
    fun aPhotoOfAnyRatioLeavesTheTileAs16dpCornersAndLandsInTheViewerAs28dpWithoutAJump() {
        val tilePx = Size(300f, 300f)
        val screens = listOf(Size(900f, 900f), Size(900f, 1200f), Size(900f, 675f), Size(900f, 450f), Size(450f, 900f))
        for (viewer in screens) {
            val clip = flight(SlotShape.rounded(16.dp), SlotShape.rounded(28.dp), viewer, tilePx, cut = FlightCut.OriginAspect)
            fun cornerAt(f: Float): Float {
                val size = Size(viewer.width + (tilePx.width - viewer.width) * f, viewer.height + (tilePx.height - viewer.height) * f)
                return cornerRadius(clip.overlayPath(Rect(Offset.Zero, size), density))
            }
            assertEquals(28f * density.density, cornerAt(0f), 2f, "$viewer lands as the viewer frame")
            assertEquals(16f * density.density, cornerAt(1f), 2f, "$viewer leaves as the tile")
            val radii = (0..40).map { cornerAt(it / 40f) }
            radii.zipWithNext().forEachIndexed { step, (a, b) -> assertTrue(abs(a - b) < 6f, "$viewer jumps from $a to $b at step $step") }
        }
    }

    private fun cornerRadius(path: Path): Float {
        val bounds = path.getBounds()
        val skia = path.asSkiaPath()
        var missing = 0
        val box = 90
        for (y in 0 until box) for (x in 0 until box) if (!skia.contains(Point(bounds.left + x + 0.5f, bounds.top + y + 0.5f))) missing++
        return kotlin.math.sqrt(missing / (1f - Math.PI.toFloat() / 4f))
    }

    private companion object {
        const val SAMPLE = 4f
        const val MAX_CROP_STEP = 0.1f
        const val CORNER_SLACK = 2f
    }
}
