package app.fresence.card.media.unfold

import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import app.fresence.card.media.LocalMediaScreen
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.MediaViewing
import app.fresence.card.media.aspect
import app.fresence.uikit.closesOnTapOutside
import app.fresence.uikit.scroll.WheelLatch

@Stable
class CardMediaPlace {
    var viewer: MediaViewerState? by mutableStateOf(null)
    var lift: ListLift? by mutableStateOf(null)
    var room: Float by mutableFloatStateOf(0f)
    val p: Float get() = viewer?.flight?.p ?: 0f

    /** Sets [lift] for the posts of the viewer holding the place. [rowTop] is where their row stands with the list not lifted. */
    fun liftFor(rowTop: Float, width: Float, tileRow: Float, viewport: Rect, sizes: UnfoldSizes) {
        val opening = viewer?.tile?.opening ?: return
        val items = opening.items.takeIf { it.isNotEmpty() } ?: return
        val posts = items.map { UnfoldPost(openedShapes[it.id] ?: it.aspect() ?: 1f) }
        val under = sizes.underPhoto(own = opening.ownActions != null)
        val tallest = (tallestPost(sizes.photoWidth(width), posts) + under).coerceAtLeast(sizes.postRoom(room, items.size))
        lift = listLift(rowTop, if (items.size > 1) sizes.cellHeight else 0f, tallest, tileRow, viewport, sizes)
    }

    internal var openedShapes: Map<String, Float> = emptyMap()
    internal var wheel: WheelLatch? = null
    internal var card: LayoutCoordinates? = null
    internal var panel: LayoutCoordinates? = null
    internal val faces = HashMap<String, LayoutCoordinates>()

    internal fun face(id: String): Rect? {
        val row = panel?.takeIf { it.isAttached } ?: return null
        val face = faces[id]?.takeIf { it.isAttached } ?: return null
        return row.localBoundingBoxOf(face, clipBounds = false)
    }

    internal fun holds(screen: LayoutCoordinates, at: Offset): Boolean =
        listOfNotNull(card, panel).any { it.isAttached && screen.localBoundingBoxOf(it).contains(at) }

    internal fun leave(gone: MediaViewerState) {
        if (viewer === gone) viewer = null
    }
}

fun Modifier.holdsCardMedia(place: CardMediaPlace): Modifier = onPlaced { place.card = it }

@Composable
fun Modifier.closesCardMediaOnTap(place: CardMediaPlace): Modifier {
    val screen = LocalMediaScreen.current ?: return this
    return closesOnTapOutside(place, inside = { false }) { if (!screen.popup.dismiss()) place.viewer?.showFullScreen(false) }
}

fun Modifier.cardMediaFace(viewing: MediaViewing?, itemId: String): Modifier {
    val place = viewing?.viewer?.place ?: return this
    return onPlaced { place.faces[itemId] = it }
}
