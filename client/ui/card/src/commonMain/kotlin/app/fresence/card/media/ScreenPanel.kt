package app.fresence.card.media

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.OwnPostActions
import app.fresence.card.tile.RoomsPlace
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileOpening
import app.fresence.uikit.theme.MediaShade
import app.fresence.uikit.theme.Motion

private val RoundButton = 48.dp
private val PanelSides = 12.dp
private val BesideButton = RoundButton + 8.dp
private val RoomsRow = 48.dp
private val SeekRow = 48.dp
private val RowStart = 16.dp
private val RowSides = 4.dp
private val TimeGap = 8.dp
private val HeaderFade = 120.dp
private val PanelFade = 48.dp

private val TileOpening.scrubbed: Boolean get() = series?.seeking == true

/** A friend's controls in the reach of the thumb. They stay in place at a page turn and are [seen] less the further the friend is. */
@Composable
internal fun ScreenPanel(viewer: MediaViewerState, friend: TileSite, opening: TileOpening, item: SeriesItem?, own: OwnPostActions?, seen: () -> Float) {
    val metered = opening.meteredReel != null
    val seekRow = animateDpAsState(if (metered) SeekRow else 0.dp, Motion.panel(Dp.VisibilityThreshold))
    val crosses = Modifier.placedWhile { seen() > 0f }.graphicsLayer { alpha = seen() }
    Column(
        Modifier.fillMaxWidth().shadesUp { viewer.shades * seen() }.padding(bottom = ScreenRowBottom).testTag(VIEWER_PANEL),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Column(crosses, horizontalAlignment = Alignment.CenterHorizontally) {
            val playback = opening.series
            if (playback != null && opening.scrubbed) {
                Box(Modifier.padding(bottom = TimeGap)) { PlayedTime(playback, large = true) }
            }
            if (own != null && item != null) OwnRooms(own, item, Modifier.hiddenWhile(opening.scrubbed))
            Box(Modifier.fillMaxWidth().tall { seekRow.value }, contentAlignment = Alignment.TopCenter) {
                if (metered) ScreenSeek(opening, Modifier.padding(start = RowStart, end = RowSides).unboundedHeight(SeekRow))
            }
        }
        Box(Modifier.fillMaxWidth().height(ScreenRowHeight).padding(horizontal = PanelSides)) {
            PostPreviews(viewer, friend, crosses.fillMaxWidth().padding(start = if (own == null) 0.dp else BesideButton, end = BesideButton))
            if (own != null && item != null) Box(crosses.align(Alignment.CenterStart)) { OwnDelete(opening, own, item) }
            opening.share?.let { share ->
                Box(Modifier.align(Alignment.CenterEnd).placedWhile { friend === viewer.tile }) { ViewerShare(share, item, RoundButton) }
            }
        }
    }
}

@Composable
private fun OwnRooms(own: OwnPostActions, item: SeriesItem, modifier: Modifier = Modifier) {
    val rooms = own.rooms ?: return
    Box(modifier.fillMaxWidth().padding(horizontal = PanelSides).height(RoomsRow).wrapContentHeight(Alignment.Bottom, unbounded = true)) {
        rooms(item, RoomsPlace.Screen)
    }
}

@Composable
internal fun Modifier.hiddenWhile(hidden: Boolean): Modifier {
    val shown = animateFloatAsState(if (hidden) 0f else 1f, if (hidden) Motion.stateLayerOut else Motion.stateLayerIn)
    return placedWhile { shown.value > 0f }.graphicsLayer { alpha = shown.value }
}

@Composable
internal fun Modifier.shadesDown(share: () -> Float, from: () -> Float): Modifier {
    val shade = surfaceShade()
    return drawBehind {
        val top = from()
        val height = top + HeaderFade.toPx()
        drawRect(Brush.verticalGradient(shade.reversed(), startY = top, endY = height), size = Size(size.width, height), alpha = share())
    }
}

@Composable
private fun surfaceShade(): List<Color> = MaterialTheme.colorScheme.surface.let { listOf(it.copy(alpha = 0f), it.copy(alpha = MediaShade.alpha)) }

@Composable
private fun Modifier.shadesUp(share: () -> Float): Modifier {
    val shade = surfaceShade()
    return drawBehind {
        val fade = PanelFade.toPx()
        drawRect(
            Brush.verticalGradient(shade, startY = -fade, endY = 0f),
            topLeft = Offset(0f, -fade),
            size = Size(size.width, size.height + fade),
            alpha = share(),
        )
    }
}

private fun Modifier.unboundedHeight(height: Dp) = wrapContentHeight(Alignment.Top, unbounded = true).height(height)

private fun Modifier.tall(height: () -> Dp) = layout { measurable, constraints ->
    val down = constraints.constrainHeight(height().coerceAtLeast(0.dp).roundToPx())
    val placeable = measurable.measure(constraints.copy(minHeight = down, maxHeight = down))
    layout(placeable.width, down) { placeable.place(0, 0) }
}

// A layer at alpha 0 still takes touches and answers accessibility, a child that is not placed does neither.
internal fun Modifier.placedWhile(shown: () -> Boolean) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) { if (shown()) placeable.place(0, 0) }
}
