package app.fresence.card.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import app.fresence.card.tile.OwnPostActions
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.TileOpening
import app.fresence.uikit.theme.MediaDim
import app.fresence.uikit.theme.MediaShade
import app.fresence.uikit.theme.Motion

private val RoundButton = 48.dp
private val PanelSides = 12.dp
private val BesideButton = RoundButton + 8.dp
private val AnswerOverRow = 8.dp
private val HeaderFade = 96.dp
private val HeaderShade = arrayOf(0f to MediaDim, 0.55f to MediaDim.copy(alpha = 0.5f), 1f to Color.Transparent)
private val PanelFade = 48.dp

/** A friend's controls in the reach of the thumb. They stay in place at a page turn and are [seen] less the further the friend is. */
@Composable
internal fun ScreenPanel(viewer: MediaViewerState, friend: TileSite, opening: TileOpening, item: SeriesItem?, own: OwnPostActions?, seen: () -> Float) {
    val crosses = Modifier.crossesOver(seen)
    val current = Modifier.placedWhile { friend === viewer.tile }
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        opening.share?.let { ViewerShareAnswer(it, item, RoundButton, current.padding(bottom = AnswerOverRow)) }
        Column(
            Modifier.fillMaxWidth().shadesUp { viewer.shades * seen() }.padding(bottom = ScreenRowBottom).testTag(VIEWER_PANEL),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            ClipEdge(viewer, opening, seen)
            Box(Modifier.fillMaxWidth().height(ScreenRowHeight).padding(horizontal = PanelSides)) {
                val row = Modifier.reachesOut(FigureReachAbove, FigureReachBelow).then(crosses).padding(top = FigureReachAbove, bottom = FigureReachBelow)
                PostPreviews(viewer, friend, opening, row.fillMaxWidth().padding(start = if (own == null) 0.dp else BesideButton, end = BesideButton))
                if (own != null && item != null) Box(crosses.align(Alignment.CenterStart)) { OwnDelete(opening, own, item) }
                opening.share?.let { Box(current.align(Alignment.CenterEnd)) { ViewerShareButton(it, item, RoundButton) } }
            }
        }
    }
}

@Composable
internal fun Modifier.hiddenWhile(hidden: Boolean): Modifier {
    val shown = animateFloatAsState(if (hidden) 0f else 1f, if (hidden) Motion.stateLayerOut else Motion.stateLayerIn)
    return placedWhile { shown.value > 0f }.graphicsLayer { alpha = shown.value }
}

internal fun Modifier.shadesDown(share: () -> Float, from: () -> Float): Modifier = drawBehind {
    val top = from()
    val height = top + HeaderFade.toPx()
    drawRect(Brush.verticalGradient(*HeaderShade, startY = top, endY = height), size = Size(size.width, height), alpha = share())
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

internal fun Modifier.crossesOver(seen: () -> Float) = placedWhile { seen() > 0f }.graphicsLayer { alpha = seen() }

// Android clips a half transparent layer to its bounds: the layer is made as large as what it draws, the layout stays.
private fun Modifier.reachesOut(above: Dp, below: Dp) = layout { measurable, constraints ->
    val up = above.roundToPx()
    val more = up + below.roundToPx()
    val placeable = measurable.measure(constraints.offset(vertical = more))
    layout(placeable.width, placeable.height - more) { placeable.place(0, -up) }
}

// A layer at alpha 0 still takes touches and answers accessibility, a child that is not placed does neither.
internal fun Modifier.placedWhile(shown: () -> Boolean) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) { if (shown()) placeable.place(0, 0) }
}
