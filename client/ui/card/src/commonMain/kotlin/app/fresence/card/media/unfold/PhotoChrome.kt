package app.fresence.card.media.unfold

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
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
import app.fresence.card.tile.Layers
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.ToggleGlyph
import app.fresence.uikit.theme.LocalDarkColorScheme
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs

internal val PhotoCorner = 28.dp
private val PhotoTop = RoundedCornerShape(topStart = PhotoCorner, topEnd = PhotoCorner)
private val ActionsInset = 8.dp
private val ActionsGap = 4.dp
private val AgeInset = 16.dp
private val ShadeHeight = 72.dp
private val ReplayDisc = 48.dp
private val ReplayGlyph = 24.dp
private const val SHADE_ALPHA = 0.55f
private const val AGE_ALPHA = 0.85f

@Composable
internal fun BoxScope.PhotoChrome(viewer: MediaViewerState, opening: TileOpening, playback: SeriesPlayback, pointed: InteractionSource) {
    val item = viewer.shownIn(opening, playback)
    val arrives = Modifier.graphicsLayer { alpha = chromeWindow(viewer.flight.p) }
    val onPage = Modifier.align(Alignment.Center).onPage(viewer.pager, opening, playback.id).then(arrives)
    val clip = playback.takeIf { it.playsAClipOf(opening) }
    ClipChrome(clip, Modifier.matchParentSize()) { of ->
        ToggleGlyph(of, Modifier.align(Alignment.Center).onPage(viewer.pager, opening, of.id).then(arrives), ReplayDisc, ReplayGlyph)
    }
    PlaybackFailedPill(playback.failed, onPage)
    CompositionLocalProvider(LocalStageReach provides viewer.showing, LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        MaterialTheme(colorScheme = LocalDarkColorScheme.current) {
            Box(Modifier.matchParentSize().then(arrives)) {
                TopShade()
                NotDownloadedSlot(item != null && item.file == null, item?.unavailable == true, Modifier.matchParentSize())
                if (item?.postedAt != null) Age(viewer, opening, item)
                Actions(opening, item, playback, pointed)
            }
        }
    }
}

private fun MediaViewerState.shownIn(opening: TileOpening, playback: SeriesPlayback): SeriesItem? = shown ?: opening.items.firstOrNull { it.id == playback.id }

private fun SeriesPlayback.playsAClipOf(opening: TileOpening): Boolean = opening.items.any { it.id == id && it is SeriesItem.Reel && it.file != null }

@Composable
private fun BoxScope.TopShade() {
    val scrim = MaterialTheme.colorScheme.scrim
    Box(
        Modifier.align(Alignment.TopCenter).fillMaxWidth().height(ShadeHeight)
            .background(Brush.verticalGradient(listOf(scrim.copy(alpha = SHADE_ALPHA), Color.Transparent)), PhotoTop),
    )
}

@Composable
private fun BoxScope.Age(viewer: MediaViewerState, opening: TileOpening, item: SeriesItem) {
    ViewerAge(
        opening,
        item,
        viewer.screenPager,
        Alignment.CenterStart,
        Modifier.align(Alignment.TopStart).padding(start = AgeInset, top = ActionsInset).height(PhotoButtonSize).graphicsLayer { alpha = AGE_ALPHA },
        MaterialTheme.typography.labelMedium,
    )
}

@Composable
private fun BoxScope.Actions(opening: TileOpening, item: SeriesItem?, playback: SeriesPlayback, pointed: InteractionSource) {
    Row(
        Modifier.align(Alignment.TopEnd).padding(ActionsInset),
        horizontalArrangement = Arrangement.spacedBy(ActionsGap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Cross(playback, pointed)
        OwnActions(opening, item)
        opening.share?.let { ViewerShare(it, item, PhotoButtonSize, onPhoto = true) }
    }
}

@Composable
internal fun ClipBar(viewer: MediaViewerState, opening: TileOpening, playback: SeriesPlayback, modifier: Modifier = Modifier) {
    CompositionLocalProvider(LocalStageReach provides viewer.showing, LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        ClipChrome(
            playback.takeIf { it.playsAClipOf(opening) },
            modifier.graphicsLayer { alpha = chromeWindow(viewer.flight.p) },
        ) { of ->
            Row(
                Modifier.fillMaxSize().arrivesWithItsPage(viewer, opening, of.id).padding(start = if (of.hasSound) ActionsInset else AgeInset, end = AgeInset),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (of.hasSound) SoundToggle(of, MaterialTheme.colorScheme.onSurface)
                SeekMeter(of, MaterialTheme.colorScheme.primary, Modifier.weight(1f).height(PhotoButtonSize))
            }
        }
    }
}

@Composable
private fun ClipChrome(clip: SeriesPlayback?, modifier: Modifier = Modifier, content: @Composable BoxScope.(SeriesPlayback) -> Unit) {
    Layers(clip, { it?.id }, modifier, covers = { false }) { of ->
        Box(Modifier.fillMaxSize()) { if (of != null) content(of) }
    }
}

@Composable
private fun Modifier.arrivesWithItsPage(viewer: MediaViewerState, opening: TileOpening, id: String): Modifier {
    var here by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { here = true }
    val arrival = animateFloatAsState(if (here) 1f else 0f, Motion.swapInOverlap)
    return graphicsLayer {
        alpha = arrival.value * (1f - abs(viewer.pager.pagesAway(opening, id) ?: 1f)).coerceAtLeast(0f)
    }
}

@Composable
private fun OwnActions(opening: TileOpening, item: SeriesItem?) {
    val own = opening.ownActions ?: return
    if (item == null) return
    val delete = rememberDeleteAsk(item.id)
    OwnBell(own, item, onPhoto = true)
    OwnDelete(own, item, delete.asking, onPhoto = true) { delete.asking = it }
}

@Composable
private fun Cross(playback: SeriesPlayback, pointed: InteractionSource) {
    val hovered by pointed.collectIsHoveredAsState()
    val fade by animateFloatAsState(if (hovered) 1f else 0f, if (hovered) Motion.swapInOverlap else Motion.swapOut)
    if (!hovered && fade == 0f) return
    Box(Modifier.graphicsLayer { alpha = fade }) {
        ViewerButton("close", stringResource(Res.string.action_close), VIEWER_CLOSE, PhotoButtonSize, onPhoto = true) { playback.fullscreen = false }
    }
}
