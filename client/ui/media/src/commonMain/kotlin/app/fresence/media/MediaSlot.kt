package app.fresence.media

import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.RoundedPolygon

// The one shape a slot draws its media in, at rest and in the flight: `corner` is the rounding a flight morphs from or to
// (null: half of the slot's short side), `polygon` the outline a flight morphs a rectangle into.
@Immutable
class SlotShape private constructor(private val outline: Shape, val corner: Dp?, val polygon: RoundedPolygon?, internal val roundedRect: Boolean) :
    Shape by outline {
    // A rounded rectangle is drawn by the flight's own rounded clip, so only another outline is a covering shape of its own.
    internal val covering: Shape get() = if (roundedRect) RectangleShape else outline

    fun atZoom(scale: Float): SlotShape = if (!roundedRect || corner == null || scale <= 1f) this else rounded(corner / scale)

    override fun equals(other: Any?): Boolean =
        other is SlotShape && outline == other.outline && corner == other.corner && polygon == other.polygon && roundedRect == other.roundedRect

    override fun hashCode(): Int = outline.hashCode() * 31 + (corner?.hashCode() ?: 0)

    companion object {
        fun rounded(corner: Dp): SlotShape = SlotShape(RoundedCornerShape(corner), corner, null, true)

        val Rectangle: SlotShape = SlotShape(RectangleShape, 0.dp, null, true)

        val Circle: SlotShape = SlotShape(CircleShape, null, null, true)

        fun of(outline: Shape, corner: Dp, polygon: RoundedPolygon? = null): SlotShape = SlotShape(outline, corner, polygon, false)
    }
}

// What a flight reads of one end: the shape its host declared by `mediaSlot`.
@Stable
class MediaSlot(shape: SlotShape = SlotShape.Rectangle) {
    var shape: SlotShape by mutableStateOf(shape)
        internal set
}

// Clips the media at rest and declares the same shape to the flight; a host never clips its media in any other way.
// `drawn` derives the clip actually drawn from the declared shape: a zoomed media scales the clip with the layer, a framed tile insets it.
@Composable
fun Modifier.mediaSlot(slot: MediaSlot?, shape: SlotShape, drawn: (SlotShape) -> Shape = { it }, clips: () -> Boolean = { true }): Modifier {
    if (slot != null) SideEffect { slot.shape = shape }
    return graphicsLayer {
        this.shape = drawn(shape)
        clip = clips()
    }
}
