package app.fresence.card.media

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import app.fresence.card.tile.RoundedTileRadius
import app.fresence.media.SlotShape

sealed interface ViewerOrigin {
    val bounds: Rect
    val shape: SlotShape

    data class Thumb(val id: String, override val bounds: Rect) : ViewerOrigin {
        override val shape: SlotShape = SlotShape.Circle
    }

    data class Point(val centre: Offset, val radiusPx: Float) : ViewerOrigin {
        override val bounds: Rect = Rect(centre, radiusPx)
        override val shape: SlotShape = SlotShape.rounded(RoundedTileRadius)
    }
}
