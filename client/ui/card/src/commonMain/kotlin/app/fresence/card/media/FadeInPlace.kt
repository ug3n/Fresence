package app.fresence.card.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Paint
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import app.fresence.card.tile.SeriesItem
import app.fresence.media.SlotShape
import app.fresence.uikit.position

/** A picture a pick found on the screen, [shift] pages off the middle. */
internal data class LeftPicture(val item: SeriesItem, val shift: Float, val share: Float, val key: Any = Any())

@Stable
internal class LeftPictures(private val viewer: MediaViewerState) {
    private var held by mutableStateOf(emptyList<LeftPicture>())

    // Layout and draw move to the picked page only from the composition that holds [pictures]: a draw in between would show it bare.
    var picked by mutableStateOf<Int?>(null)
        private set

    val pictures: List<LeftPicture> get() = if (picked != null || viewer.fadesInPlace) held else emptyList()

    fun leaveFor(page: Int) {
        if (picked == null) {
            viewer.stack.freeze()
            held = standing()
        }
        picked = page
    }

    fun take(): Int? = picked.also { picked = null }

    private fun standing(): List<LeftPicture> {
        val risen = viewer.stack.risen
        val position = viewer.pager.position
        val sinking = pictures.map { it.copy(share = it.share * (1f - risen)) }
        val pointed = pagesAt(position, viewer.count).keys.mapNotNull { page -> viewer.itemAt(page)?.let { LeftPicture(it, page - position, risen) } }
        return (sinking + pointed).filter { it.share > 0f }
    }
}

internal val MediaViewerState.fadesInPlace: Boolean get() = stack.fading && !stacked

internal fun Modifier.risesInPlace(viewer: MediaViewerState?): Modifier = if (viewer == null) {
    this
} else {
    graphicsLayer { alpha = if (viewer.fadesInPlace) viewer.stack.risen else 1f }
}

@Composable
internal fun BoxScope.FadesInPlace(
    screen: MediaScreen,
    viewer: MediaViewerState,
    rest: ScreenMediaRest?,
    side: Int,
    content: @Composable BoxScope.() -> Unit,
) {
    // A draw may come before the composition that adds or drops the pictures being left, so the layers follow the composed ones.
    val pictures = viewer.left.pictures
    val picked = viewer.left.picked
    SideEffect { if (picked != null) viewer.showPicked() }
    val fades = { pictures.isNotEmpty() && viewer.fadesInPlace }
    Box(Modifier.matchParentSize().fadeLayer(screen) { if (fades()) 1f else null }, contentAlignment = Alignment.Center) {
        Box(
            Modifier.matchParentSize().fadeLayer(screen) { if (fades()) viewer.stack.risen else null },
            contentAlignment = Alignment.Center,
            content = content,
        )
        pictures.forEach { picture ->
            key(picture.key) {
                Box(
                    Modifier.matchParentSize().fadeLayer(screen, BlendMode.Plus) { if (fades()) picture.share * (1f - viewer.stack.risen) else 0f },
                    contentAlignment = Alignment.Center,
                ) {
                    val standing = Modifier.restsOn(rest).graphicsLayer {
                        translationX = picture.shift * viewer.pager.restPitch
                        scaleX = viewer.pulledScale
                        scaleY = viewer.pulledScale
                    }
                    SeriesStill(picture.item, cropped = false, side, standing, SlotShape.rounded(LocalViewerCorner.current))
                }
            }
        }
    }
}

// A flight draws past the box, which would cut a graphicsLayer; the bounds of saveLayer are a size hint, so they take the window.
@Composable
private fun Modifier.fadeLayer(screen: MediaScreen, blend: BlendMode = BlendMode.SrcOver, layerAlpha: () -> Float?): Modifier {
    var laid by remember { mutableStateOf<LayoutCoordinates?>(null) }
    return onPlaced { laid = it }.drawWithContent {
        val seen = layerAlpha() ?: return@drawWithContent drawContent()
        val at = laid?.takeIf { it.isAttached && seen > 0f } ?: return@drawWithContent
        drawIntoCanvas { canvas ->
            val paint = Paint().apply {
                alpha = seen
                blendMode = blend
            }
            canvas.saveLayer(Rect(Offset.Zero, screen.window).translate(-at.positionInRoot()), paint)
            drawContent()
            canvas.restore()
        }
    }
}
