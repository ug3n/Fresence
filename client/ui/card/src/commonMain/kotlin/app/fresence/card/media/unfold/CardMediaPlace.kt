package app.fresence.card.media.unfold

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import app.fresence.card.media.MediaViewerState

@Stable
class CardMediaPlace {
    var viewer: MediaViewerState? by mutableStateOf(null)
    var lift: ListLift? by mutableStateOf(null)
    val p: Float get() = viewer?.flight?.p ?: 0f

    internal var card: LayoutCoordinates? = null
    internal var panel: LayoutCoordinates? = null

    internal fun holds(screen: LayoutCoordinates, at: Offset): Boolean =
        listOfNotNull(card, panel).any { it.isAttached && screen.localBoundingBoxOf(it).contains(at) }

    internal fun leave(gone: MediaViewerState) {
        if (viewer === gone) viewer = null
    }
}

fun Modifier.holdsCardMedia(place: CardMediaPlace): Modifier = onPlaced { place.card = it }
