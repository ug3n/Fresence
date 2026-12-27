package app.fresence.card.media.unfold

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.media.LocalStageReach
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.NotDownloadedSlot
import app.fresence.card.media.OwnBell
import app.fresence.card.media.OwnDelete
import app.fresence.card.media.PhotoButtonSize
import app.fresence.card.media.PlaybackFailedPill
import app.fresence.card.media.SeekMeter
import app.fresence.card.media.SoundToggle
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.ViewerAge
import app.fresence.card.media.ViewerButton
import app.fresence.card.media.ViewerShare
import app.fresence.card.media.chromeWindow
import app.fresence.card.media.onPage
import app.fresence.card.media.pagesAway
import app.fresence.card.media.rememberDeleteAsk
import app.fresence.card.resources.Res
import app.fresence.card.resources.action_close
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.ToggleGlyph
import app.fresence.uikit.theme.LocalDarkColorScheme
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

internal val PhotoCorner = 28.dp
private val PhotoInset = 16.dp
private val ChromeGap = 8.dp
private val OwnGap = 4.dp
private val ScrimHeight = 96.dp
private const val SCRIM_ALPHA = 0.6f
private const val CHIP_ALPHA = 0.55f

@Composable
internal fun BoxScope.PhotoChrome(viewer: MediaViewerState, opening: TileOpening, playback: SeriesPlayback, pointed: InteractionSource) {
    val item = viewer.shown ?: opening.items.firstOrNull { it.id == playback.id }
    val arrives = Modifier.graphicsLayer { alpha = chromeWindow(viewer.flight.p) }
    val onPage = Modifier.align(Alignment.Center).onPage(viewer.pager, opening, playback.id).then(arrives)
    val clip = playback.takeIf { opening.items.any { it.id == playback.id && it is SeriesItem.Reel && it.file != null } }
    ClipChrome(clip, Modifier.matchParentSize()) { of ->
        ToggleGlyph(of, Modifier.align(Alignment.Center).onPage(viewer.pager, opening, of.id).then(arrives))
    }
    PlaybackFailedPill(playback.failed, onPage)
    CompositionLocalProvider(LocalStageReach provides viewer.showing, LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        MaterialTheme(colorScheme = LocalDarkColorScheme.current) {
            Box(Modifier.matchParentSize().then(arrives)) {
                NotDownloadedSlot(item != null && item.file == null, item?.unavailable == true, Modifier.matchParentSize())
                BottomBar(viewer, opening, clip, item)
                Cross(playback, pointed)
            }
        }
    }
}

@Composable
private fun BoxScope.BottomBar(viewer: MediaViewerState, opening: TileOpening, clip: SeriesPlayback?, item: SeriesItem?) {
    ClipChrome(clip, Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(ScrimHeight)) { of ->
        Box(
            Modifier.fillMaxSize().followsPageUntilLeft(viewer, opening, of.id)
                .clip(RoundedCornerShape(bottomStart = PhotoCorner, bottomEnd = PhotoCorner))
                .background(Brush.verticalGradient(listOf(Color.Transparent, MaterialTheme.colorScheme.scrim.copy(alpha = SCRIM_ALPHA)))),
        )
    }
    Row(
        Modifier.align(Alignment.BottomCenter).fillMaxWidth().padding(PhotoInset),
        horizontalArrangement = Arrangement.spacedBy(ChromeGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (item?.postedAt != null) {
            ViewerAge(
                opening,
                item,
                viewer.screenPager,
                Alignment.Center,
                Modifier.background(MaterialTheme.colorScheme.scrim.copy(alpha = CHIP_ALPHA), CircleShape).padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
        Box(Modifier.weight(1f).height(PhotoButtonSize)) {
            ClipChrome(clip, Modifier.fillMaxSize()) { of ->
                Row(Modifier.fillMaxSize().followsPageUntilLeft(viewer, opening, of.id), verticalAlignment = Alignment.CenterVertically) {
                    if (of.hasSound) SoundToggle(of)
                    SeekMeter(of, MaterialTheme.colorScheme.primary, Modifier.weight(1f).fillMaxHeight())
                }
            }
        }
        OwnActions(opening, item)
        opening.share?.let { ViewerShare(it, item, PhotoButtonSize, onPhoto = true) }
    }
}

@Composable
private fun ClipChrome(clip: SeriesPlayback?, modifier: Modifier = Modifier, content: @Composable BoxScope.(SeriesPlayback) -> Unit) {
    AnimatedContent(
        clip,
        modifier,
        transitionSpec = { EnterTransition.None togetherWith fadeOut(Motion.swapOut) using null },
        contentKey = { it?.id },
    ) { of ->
        Box(Modifier.fillMaxSize()) { if (of != null) content(of) }
    }
}

@Composable
private fun Modifier.followsPageUntilLeft(viewer: MediaViewerState, opening: TileOpening, id: String): Modifier {
    val lastAlpha = remember { floatArrayOf(0f) }
    return graphicsLayer {
        if (viewer.shown?.id == id) lastAlpha[0] = 1f - abs(viewer.pager.pagesAway(opening, id) ?: 1f).coerceAtMost(1f)
        alpha = lastAlpha[0]
    }
}

@Composable
private fun OwnActions(opening: TileOpening, item: SeriesItem?) {
    val own = opening.ownActions ?: return
    if (item == null) return
    val delete = rememberDeleteAsk(item.id)
    Row(
        horizontalArrangement = Arrangement.spacedBy(OwnGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OwnBell(own, item, onPhoto = true)
        OwnDelete(own, item, delete.asking, onPhoto = true) { delete.asking = it }
    }
}

@Composable
private fun BoxScope.Cross(playback: SeriesPlayback, pointed: InteractionSource) {
    val hovered by pointed.collectIsHoveredAsState()
    val fade by animateFloatAsState(if (hovered) 1f else 0f, if (hovered) Motion.swapInOverlap else Motion.swapOut)
    if (!hovered && fade == 0f) return
    Box(Modifier.align(Alignment.TopEnd).padding(PhotoInset).graphicsLayer { alpha = fade }) {
        ViewerButton("close", stringResource(Res.string.action_close), VIEWER_CLOSE, PhotoButtonSize, onPhoto = true) { playback.fullscreen = false }
    }
}
