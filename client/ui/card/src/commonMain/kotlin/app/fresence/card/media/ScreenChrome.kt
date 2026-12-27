package app.fresence.card.media

import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.constrainHeight
import androidx.compose.ui.unit.constrainWidth
import androidx.compose.ui.unit.dp
import app.fresence.card.resources.Res
import app.fresence.card.resources.action_close
import app.fresence.card.tile.POST_RING_NAME
import app.fresence.card.tile.PostRingEntry
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.ShareAction
import app.fresence.card.tile.TileOpening
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

const val VIEWER_PANEL = "viewer_panel"
const val VIEWER_HEADER = "viewer_header"

private val PanelEdge = 16.dp
private val ScreenInset = 8.dp
private val HeaderHeight = 48.dp
private val HeaderAvatar = 36.dp
private val PanelMaxWidth = 358.dp
private val PanelMinWidth = 280.dp
private val PanelInset = 8.dp
private val PanelCorner = 32.dp
private val PanelButton = 48.dp
private val PanelMeterRow = 48.dp
private val StripInset = 12.dp
private val FloorGap = 8.dp
private val PanelSides = (PanelInset + PanelButton + StripInset) * 2

@Composable
internal fun ScreenChrome(opening: TileOpening, owner: PostRingEntry?, modifier: Modifier = Modifier) {
    val viewer = opening.viewer ?: return
    val item = viewer.shown
    val reel = rememberPostReel(viewer)
    val shown = animateFloatAsState(if (viewer.controls) 1f else 0f, if (viewer.controls) Motion.stateLayerIn else Motion.stateLayerOut)
    Box(modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard)) {
        NotDownloadedSlot(item != null && item.file == null, item?.unavailable == true, Modifier.align(Alignment.Center))
        Box(Modifier.fillMaxSize().placedWhile { shown.value > 0f }.graphicsLayer { alpha = shown.value }) {
            ScreenHeader(opening, owner, item, reel)
            Column(
                Modifier.align(Alignment.BottomCenter).padding(horizontal = PanelEdge).padding(bottom = ScreenInset).widthIn(max = PanelMaxWidth),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                if (item != null) OwnFloor(opening, item)
                Spacer(Modifier.height(FloorGap))
                ViewerPanel(opening, viewer, item, reel)
            }
        }
    }
}

@Composable
private fun BoxScope.ScreenHeader(opening: TileOpening, owner: PostRingEntry?, item: SeriesItem?, reel: PostReel) {
    val colors = MaterialTheme.colorScheme
    val counting = animateFloatAsState(if (reel.scrubbing) 1f else 0f, Motion.swapInOverlap)
    Row(
        Modifier.align(Alignment.TopCenter).padding(horizontal = PanelEdge).padding(top = ScreenInset).widthIn(max = PanelMaxWidth).height(HeaderHeight)
            .background(colors.surfaceContainerHigh, CircleShape).holdsTouches().testTag(VIEWER_HEADER).padding(start = 6.dp, end = 18.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        owner?.avatar?.invoke(HeaderAvatar)
        Text(
            owner?.name?.invoke().orEmpty(),
            Modifier.weight(1f, fill = false).testTag(POST_RING_NAME),
            color = colors.onSurface,
            style = MaterialTheme.typography.titleMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Box(contentAlignment = Alignment.CenterStart) {
            ViewerAge(
                opening,
                item,
                opening.viewer?.screenPager,
                Alignment.CenterStart,
                Modifier.graphicsLayer { alpha = 1f - counting.value },
                MaterialTheme.typography.bodyMedium,
                color = colors.onSurfaceVariant,
            )
            if (counting.value > 0f) {
                Text(
                    "${reel.heading + 1} / ${opening.items.size}",
                    Modifier.graphicsLayer { alpha = counting.value },
                    color = colors.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun OwnFloor(opening: TileOpening, item: SeriesItem) {
    val own = opening.ownActions ?: return
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(FloorGap), verticalAlignment = Alignment.Bottom) {
        OwnBell(own, item)
        Box(Modifier.weight(1f).height(PanelButton).wrapContentHeight(Alignment.Bottom, unbounded = true)) { own.rooms?.invoke(item, null) }
        OwnDelete(opening, own, item)
    }
}

@Composable
private fun ViewerPanel(opening: TileOpening, viewer: MediaViewerState, item: SeriesItem?, reel: PostReel) {
    val colors = MaterialTheme.colorScheme
    val metered = opening.meteredReel != null && !reel.scrubbing
    val meterRow by animateDpAsState(if (metered) PanelMeterRow else 0.dp, Motion.panel(Dp.VisibilityThreshold))
    BoxWithConstraints(contentAlignment = Alignment.BottomCenter) {
        val width = (stripLength(opening.items.size) + PanelSides).coerceIn(PanelMinWidth, PanelMaxWidth).coerceAtMost(maxWidth)
        val drawnWidth by animateDpAsState(width, Motion.panel(Dp.VisibilityThreshold))
        Column(
            Modifier.wide { drawnWidth }.clip(RoundedCornerShape(PanelCorner)).background(colors.surfaceContainerHigh).holdsTouches().testTag(VIEWER_PANEL)
                .padding(PanelInset),
        ) {
            Box(Modifier.fillMaxWidth().tall { meterRow }, contentAlignment = Alignment.TopCenter) {
                if (metered) ClipMeterRow(opening, Modifier.fillMaxWidth().wrapContentHeight(Alignment.Top, unbounded = true).height(PanelMeterRow))
            }
            Box(Modifier.fillMaxWidth().height(PanelButton)) {
                val share = opening.share
                val answering = (share as? ShareAction)?.reply?.value != null
                val stripAlpha = animateFloatAsState(if (answering) 0f else 1f, Motion.swapInOverlap)
                if (opening.items.size > 1) {
                    PostStrip(
                        reel,
                        opening.items,
                        width - PanelSides,
                        Modifier.align(Alignment.Center).placedWhile { stripAlpha.value > 0f }.graphicsLayer { alpha = stripAlpha.value },
                    )
                }
                if (share != null) Box(Modifier.align(Alignment.CenterStart)) { ViewerShare(share, item, PanelButton) }
                Box(Modifier.align(Alignment.CenterEnd)) {
                    ViewerButton("close", stringResource(Res.string.action_close), VIEWER_CLOSE, PanelButton) { viewer.showFullScreen(false) }
                }
            }
        }
    }
}

private fun Modifier.wide(width: () -> Dp) = layout { measurable, constraints ->
    val across = constraints.constrainWidth(width().coerceAtLeast(0.dp).roundToPx())
    val placeable = measurable.measure(constraints.copy(minWidth = across, maxWidth = across))
    layout(across, placeable.height) { placeable.place(0, 0) }
}

private fun Modifier.tall(height: () -> Dp) = layout { measurable, constraints ->
    val down = constraints.constrainHeight(height().coerceAtLeast(0.dp).roundToPx())
    val placeable = measurable.measure(constraints.copy(minHeight = down, maxHeight = down))
    layout(placeable.width, down) { placeable.place(0, 0) }
}

// A layer at alpha 0 still takes touches and answers accessibility, a child that is not placed does neither.
private fun Modifier.placedWhile(shown: () -> Boolean) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints)
    layout(placeable.width, placeable.height) { if (shown()) placeable.place(0, 0) }
}
