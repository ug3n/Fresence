package app.fresence.ui.media.capture

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.tile.polygon
import app.fresence.media.EdgeTrack
import app.fresence.media.TileMorph
import app.fresence.ui.room.clip.tileShape
import app.fresence.uikit.theme.VideoPalette
import fresence.local.v1.ViewfinderShape

private const val RING_GROUND = 0.4f
private const val RING_START = 0.06f
private val RingWidth = 3.dp
private val RingInset = 3.dp

private val ringGround = VideoPalette.CameraBackdrop.copy(alpha = RING_GROUND)

internal class ShotOutline(viewfinder: ViewfinderShape) {
    private val morph = viewfinder.tileShape?.polygon?.let { TileMorph(it) }
    private val circle = viewfinder == ViewfinderShape.VIEWFINDER_SHAPE_CIRCLE
    private val tile = RoundedCornerShape(TileCorner)
    val asTaken = if (morph == null && !circle) tile else Opening(0f)

    // `opened` runs from the shape of the viewfinder (0) to the whole picture (1).
    fun at(opened: Float): Shape = when {
        opened <= 0f -> asTaken
        opened >= 1f || asTaken === tile -> tile
        else -> Opening(opened)
    }

    private inner class Opening(private val opened: Float) : Shape {
        override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
            val corner = with(density) { TileCorner.toPx() }
            if (morph == null) return Outline.Rounded(size.rounded(lerp(size.minDimension / 2, corner, opened)))
            val taken = morph.pathIn(size, 1f - opened)
            if (opened == 0f) return Outline.Generic(taken)
            return Outline.Generic(Path.combine(PathOperation.Intersect, Path().apply { addRoundRect(size.rounded(corner)) }, taken))
        }
    }
}

private fun Size.rounded(corner: Float) = RoundRect(0f, 0f, width, height, CornerRadius(corner))

internal fun Modifier.cutTo(outline: ShotOutline, opened: () -> Float) = graphicsLayer {
    shape = outline.at(opened())
    clip = true
    compositingStrategy = CompositingStrategy.Offscreen
}

internal fun Modifier.uploadRing(outline: () -> Shape, sent: () -> Float) = drawWithCache {
    val stroke = Stroke(RingWidth.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
    val track = EdgeTrack.inside(outline().createOutline(size, layoutDirection, this), size, RingInset.toPx() + stroke.width / 2)
    val travelled = Path()
    onDrawBehind {
        if (track == null) return@onDrawBehind
        drawPath(track.path, ringGround, style = stroke)
        track.travelled(sent().coerceIn(RING_START, 1f), travelled)
        drawPath(travelled, VideoPalette.OnCamera, style = stroke)
    }
}
