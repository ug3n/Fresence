package app.fresence.card.media

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import app.fresence.card.tile.PostRingEntry
import app.fresence.card.tile.TileOpening
import app.fresence.media.MediaSlot
import app.fresence.uikit.theme.FlightOrigin
import app.fresence.uikit.theme.inSight

@Stable
internal class TileSite(val account: String? = null, private val onPath: Boolean = false, private val opensPath: Boolean = !onPath) {
    var opening by mutableStateOf<TileOpening?>(null)
    var viewed by mutableStateOf<ViewedSeries?>(null)
    var owner by mutableStateOf<PostRingEntry?>(null)
    val friend: FriendPosts? get() = owner?.posts
    val slot = MediaSlot()
    var inset = 0.dp
    var alpha: () -> Float = { 1f }
    var pictureDrawnOf by mutableStateOf<String?>(null)
    var frame = Size.Zero
        private set
    private var placed: LayoutCoordinates? = null
    private var rect: Rect? = null

    val origin = FlightOrigin {
        val tile = placed ?: return@FlightOrigin null
        if (tile.isAttached) rect = Rect(tile.positionInRoot(), tile.size.toSize())
        rect
    }

    fun originIn(window: Rect) = FlightOrigin { origin.rect()?.takeIf { opensPath || it.inSight(window) } }

    fun placedAt(at: LayoutCoordinates) {
        placed = at
        frame = at.size.toSize()
    }

    fun left() {
        placed = null
        rect = null
        if (!onPath) return
        pictureDrawnOf = null
        viewed?.unhosted()
    }
}
