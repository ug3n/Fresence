package app.fresence.card.media.unfold

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import app.fresence.card.media.ButtonGround
import app.fresence.card.media.LocalStageReach
import app.fresence.card.media.METER_FRAME_STEP
import app.fresence.card.media.MediaViewerState
import app.fresence.card.media.NotDownloadedSlot
import app.fresence.card.media.OwnDelete
import app.fresence.card.media.PhotoButtonSize
import app.fresence.card.media.PhotoGlyphSize
import app.fresence.card.media.PhotoTouchSize
import app.fresence.card.media.PlaybackFailedPill
import app.fresence.card.media.SoundToggle
import app.fresence.card.media.VIEWER_CLOSE
import app.fresence.card.media.VIEWER_METER
import app.fresence.card.media.ViewerAge
import app.fresence.card.media.ViewerButton
import app.fresence.card.media.ViewerShare
import app.fresence.card.media.chromeWindow
import app.fresence.card.media.edgeWindow
import app.fresence.card.media.onPage
import app.fresence.card.resources.Res
import app.fresence.card.resources.action_close
import app.fresence.card.tile.Layers
import app.fresence.card.tile.LinearMeter
import app.fresence.card.tile.RoomsPlace
import app.fresence.card.tile.RoundedTileRadius
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.ToggleGlyph
import app.fresence.card.tile.meterSeek
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.theme.LocalDarkColorScheme
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt

internal val PhotoCorner = RoundedTileRadius
private val PhotoShape = RoundedCornerShape(PhotoCorner)
private val OnPhoto = Color.White
private val GlyphEdge = 6.dp
private val TouchOut = (PhotoTouchSize - PhotoGlyphSize) / 2 - GlyphEdge
private val PhotoActionsOverlap = (-8).dp
private val OwnRowSides = 8.dp
private val ActionsGap = 4.dp
private val OwnRowInset = 4.dp
private val ReplayDisc = 48.dp
private val ReplayGlyph = 28.dp
internal const val VIEWER_WAVE = "viewer_wave"
private val SeekTouch = 24.dp
private val WaveSide = 14.dp
private val WaveBottom = 2.dp
private val AgeOverWave = 18.dp
private val TopShadeHeight = 56.dp
private val BottomShadeHeight = 48.dp
private const val TOP_SHADE_ALPHA = 0.5f
private const val BOTTOM_SHADE_ALPHA = 0.55f

@Composable
internal fun BoxScope.PhotoChrome(viewer: MediaViewerState, opening: TileOpening, playback: SeriesPlayback, picture: () -> Rect) {
    val item = viewer.shownIn(opening, playback)
    val arrives = Modifier.graphicsLayer { alpha = chromeWindow(viewer.flight.p) }
    val onPage = Modifier.align(Alignment.Center).onPage(viewer.pager, opening, playback.id).then(arrives)
    val clip = playback.takeIf { it.playsAClipOf(opening) }
    ClipChrome(clip, { it?.id }, Modifier.matchParentSize()) { of ->
        ToggleGlyph(of, Modifier.align(Alignment.Center).onPage(viewer.pager, opening, of.id).then(arrives), ReplayDisc, ReplayGlyph, bare = true)
    }
    PlaybackFailedPill(playback.failed, onPage)
    CompositionLocalProvider(LocalStageReach provides viewer.showing, LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        MaterialTheme(colorScheme = LocalDarkColorScheme.current) {
            Box(Modifier.matchParentSize().then(arrives).clip(PhotoShape)) {
                NotDownloadedSlot(item != null && item.file == null, item?.unavailable == true, Modifier.matchParentSize())
                Box(Modifier.standingAt(picture).shadedEdges(MaterialTheme.colorScheme.scrim) { edgeWindow(viewer.flight.p) }) {
                    if (item?.postedAt != null) Age(viewer, opening, item)
                    Actions(opening, item, playback)
                    ClipChrome(clip, { it != null }, Modifier.matchParentSize()) { of -> ClipControls(of) { viewer.clipShare(opening) } }
                }
            }
        }
    }
}

private fun Modifier.shadedEdges(shade: Color, strength: () -> Float) = drawWithCache {
    val top = TopShadeHeight.toPx()
    val bottom = BottomShadeHeight.toPx()
    val above = Brush.verticalGradient(listOf(shade.copy(alpha = TOP_SHADE_ALPHA), Color.Transparent), 0f, top)
    val below = Brush.verticalGradient(listOf(Color.Transparent, shade.copy(alpha = BOTTOM_SHADE_ALPHA)), size.height - bottom, size.height)
    onDrawBehind {
        val alpha = strength()
        drawRect(above, size = Size(size.width, top), alpha = alpha)
        drawRect(below, Offset(0f, size.height - bottom), Size(size.width, bottom), alpha = alpha)
    }
}

private fun MediaViewerState.shownIn(opening: TileOpening, playback: SeriesPlayback): SeriesItem? = shown ?: opening.items.firstOrNull { it.id == playback.id }

private fun SeriesPlayback.playsAClipOf(opening: TileOpening): Boolean = opening.items.any { it.id == id && it is SeriesItem.Reel && it.file != null }

/** How much of what the drawn pictures show is a clip with its line under the age. */
private fun MediaViewerState.clipShare(opening: TileOpening): Float {
    val drawn = stack.drawn
    val clips = drawn.entries.sumOf { (id, share) ->
        if (opening.items.any { it.id == id && it is SeriesItem.Reel && it.file != null }) share.toDouble() else 0.0
    }
    return (clips / drawn.values.sum().coerceAtLeast(Float.MIN_VALUE)).toFloat()
}

@Composable
private fun BoxScope.Age(viewer: MediaViewerState, opening: TileOpening, item: SeriesItem) {
    val overWave = Modifier.offset {
        val share = viewer.clipShare(opening)
        IntOffset(((WaveSide - GlyphEdge).toPx() * share).roundToInt(), -(AgeOverWave.toPx() * share).roundToInt())
    }
    ViewerAge(
        opening,
        item,
        viewer.screenPager,
        Alignment.CenterStart,
        Modifier.align(Alignment.BottomStart).padding(start = GlyphEdge, bottom = GlyphEdge).then(overWave),
        MaterialTheme.typography.labelMedium,
        ButtonGround.PHOTO,
    )
}

@Composable
private fun BoxScope.Actions(opening: TileOpening, item: SeriesItem?, playback: SeriesPlayback) {
    Row(
        Modifier.align(Alignment.TopEnd).offset(TouchOut, -TouchOut),
        horizontalArrangement = Arrangement.spacedBy(PhotoActionsOverlap),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val share = opening.share.takeIf { opening.ownActions == null }
        share?.let { ViewerShare(it, item, PhotoTouchSize, ButtonGround.PHOTO) }
        ViewerButton("close", stringResource(Res.string.action_close), VIEWER_CLOSE, PhotoTouchSize, ground = ButtonGround.PHOTO) {
            playback.fullscreen = false
        }
    }
}

@Composable
private fun BoxScope.ClipControls(playback: SeriesPlayback, share: () -> Float) {
    var sounds by remember { mutableStateOf(false) }
    SideEffect { if (playback.soundKnown) sounds = playback.hasSound }
    if (sounds) {
        Box(Modifier.align(Alignment.TopStart).offset(-TouchOut, -TouchOut)) { SoundToggle(playback, ButtonGround.PHOTO) }
    }
    SeekLine(playback, share)
}

/** The line leaves through the foot of the picture by as far as the age comes down, so the two never cross. */
@Composable
private fun BoxScope.SeekLine(playback: SeriesPlayback, share: () -> Float) {
    Box(
        Modifier.align(Alignment.BottomCenter).padding(start = WaveSide, end = WaveSide, bottom = WaveBottom).fillMaxWidth().height(SeekTouch)
            .testTag(VIEWER_METER).meterSeek(playback, rememberHaptics()),
        contentAlignment = Alignment.Center,
    ) {
        LinearMeter(
            { playback.progress },
            wavy = !playback.paused && !playback.ended && !playback.failed,
            modifier = Modifier.fillMaxWidth().graphicsLayer { translationY = AgeOverWave.toPx() * (1f - share()) }.testTag(VIEWER_WAVE),
            color = OnPhoto,
            tickStep = METER_FRAME_STEP,
            follows = { playback.seeking },
            holdMs = 0L,
        )
    }
}

@Composable
internal fun OwnRow(viewer: MediaViewerState, opening: TileOpening, playback: SeriesPlayback, modifier: Modifier = Modifier) {
    val own = opening.ownActions ?: return
    val item = viewer.shownIn(opening, playback) ?: return
    val buttons = @Composable {
        Row(horizontalArrangement = Arrangement.spacedBy(ActionsGap)) {
            OwnDelete(opening, own, item, ButtonGround.CARD)
            opening.share?.let { ViewerShare(it, item, PhotoButtonSize, ButtonGround.CARD) }
        }
    }
    CompositionLocalProvider(LocalStageReach provides viewer.showing, LocalMinimumInteractiveComponentSize provides Dp.Unspecified) {
        Box(
            modifier.graphicsLayer { alpha = chromeWindow(viewer.flight.p) }.padding(horizontal = OwnRowSides, vertical = OwnRowInset)
                .wrapContentHeight(Alignment.Bottom, unbounded = true),
            contentAlignment = Alignment.CenterEnd,
        ) {
            val rooms = own.rooms
            if (rooms == null) buttons() else rooms(item, RoomsPlace.Card(buttons))
        }
    }
}

@Composable
private fun ClipChrome(
    clip: SeriesPlayback?,
    key: (SeriesPlayback?) -> Any?,
    modifier: Modifier = Modifier,
    content: @Composable BoxScope.(SeriesPlayback) -> Unit,
) {
    Layers(clip, key, modifier, covers = { false }) { of ->
        Box(Modifier.fillMaxSize()) { if (of != null) content(of) }
    }
}
