package app.fresence.card.media.unfold

import androidx.compose.ui.geometry.Rect

class ListLift(val lift: Float, val photoLimit: Float)

/**
 * How far the list moves up when a card opens, and how tall the photo may then be. [rowTop] and [viewport] share one
 * coordinate space, [rowHeight] is 0 for one post, [tileRow] runs from the last tile row's top to [rowTop].
 */
fun listLift(rowTop: Float, rowHeight: Float, tallest: Float, tileRow: Float, viewport: Rect, sizes: UnfoldSizes): ListLift {
    val photoTop = rowTop + rowHeight + if (rowHeight > 0f) sizes.gap else 0f
    val floor = viewport.bottom - sizes.edge
    val needed = photoTop + tallest - floor
    val upToTileRow = (rowTop - viewport.top - tileRow - sizes.gap).coerceAtLeast(0f)
    val kept = needed.coerceIn(0f, upToTileRow)
    val forMinPhotoUnderThumbnails = minOf(needed, photoTop + sizes.minPhoto - floor, rowTop - viewport.top)
    val lift = maxOf(kept, forMinPhotoUnderThumbnails)
    return ListLift(lift, (floor + lift - photoTop).coerceAtLeast(0f))
}
