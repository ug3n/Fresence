package app.fresence.card.media.unfold

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.onPage
import app.fresence.card.tile.Picture
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.rememberClipStill
import app.fresence.card.tile.stillSide
import kotlin.math.abs

private const val BACKDROP_DIM = 0.12f
private val BackdropBlur = 40.dp
private val BackdropDecode = IntSize(96, 96)

@Composable
internal fun BoxScope.Backdrops(viewer: MediaViewerState, opening: TileOpening) {
    val scrim = MaterialTheme.colorScheme.scrim.copy(alpha = BACKDROP_DIM)
    val side = opening.stillSide()
    Box(
        Modifier.matchParentSize().graphicsLayer {
            shape = RoundedCornerShape(PhotoCorner)
            clip = true
            alpha = viewer.flight.p.coerceIn(0f, 1f)
        },
    ) {
        opening.items.forEachIndexed { page, item ->
            if (abs(page - viewer.heading) > 1 && abs(page - viewer.at) > 1) return@forEachIndexed
            key(item.id) {
                Box(Modifier.matchParentSize().onPage(viewer.pager, opening, item.id)) {
                    Backdrop(item, side)
                    Box(Modifier.matchParentSize().background(scrim))
                }
            }
        }
    }
}

@Composable
private fun Backdrop(item: SeriesItem, side: Int) {
    when (item) {
        is SeriesItem.Reel -> rememberClipStill(item.post, item.file, side)
            ?.let { Image(it, null, Modifier.fillMaxSize().blur(BackdropBlur), contentScale = ContentScale.Crop) }
        is SeriesItem.Shot -> item.file?.let { Picture(it, onError = {}, Modifier.fillMaxSize().blur(BackdropBlur), decodeSize = BackdropDecode) }
    }
}
