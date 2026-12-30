package app.fresence.card.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.paint
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.media.unfold.standingAt
import app.fresence.card.resources.Res
import app.fresence.card.resources.clip_preview_pause
import app.fresence.card.resources.clip_preview_play
import app.fresence.card.tile.SeekHandle
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.animatedFill
import app.fresence.card.tile.clipPreview
import app.fresence.card.tile.meterSeek
import app.fresence.card.tile.rememberClipStill
import app.fresence.media.strip.FilmStripSize
import app.fresence.media.strip.rememberFilmStrip
import app.fresence.uikit.Haptic
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.theme.MediaDim
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.OnMediaBright
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.time.Duration.Companion.seconds

internal val FilmEdge = 24.dp
private const val FILM_COVERS_BY = 0.2f
private const val OPEN_ENOUGH = 0.5f
private val HandleTouch = 48.dp
private val TimeSide = 11.dp
private val TimeFoot = 6.dp
private val TimeShade = Brush.verticalGradient(0.45f to Color.Transparent, 1f to MediaDim)
private val FilmShape = RoundedCornerShape(PreviewCorner - PreviewRing)
private val TimeFreeFrom = 44.dp
private val TimeFades = 10.dp
private val TimeHalo = Shadow(Color.Black.copy(alpha = 0.75f), blurRadius = 8f)

internal val SeriesItem.hasFilm: Boolean get() = this is SeriesItem.Reel && file != null

@Composable
internal fun Film(item: SeriesItem.Reel, opened: () -> Float) {
    val drawn by remember(item.id) { derivedStateOf { opened() > 0f } }
    val frames = rememberFilmStrip(item.file.takeIf { drawn })
    if (!drawn) return
    val side = with(LocalDensity.current) { FilmStripSize.height.roundToPx() }
    val still = rememberClipStill(item.post, item.file, side) ?: remember(item.clip.thumbhash) { clipPreview(item.clip.thumbhash) }
    Row(Modifier.requiredSize(FilmStripSize.width, FilmStripSize.height).graphicsLayer { alpha = (opened() / FILM_COVERS_BY).coerceIn(0f, 1f) }) {
        frames.forEach { frame -> FilmFrame(still, frame, Modifier.weight(1f).fillMaxHeight()) }
    }
}

@Composable
private fun FilmFrame(still: ImageBitmap?, frame: ImageBitmap?, modifier: Modifier = Modifier) {
    val arrived = animateFloatAsState(if (frame != null) 1f else 0f, Motion.swapInOverlap)
    val covered by remember { derivedStateOf { arrived.value < 1f } }
    val under = if (covered && still != null) Modifier.paint(remember(still) { BitmapPainter(still) }, contentScale = ContentScale.Crop) else Modifier
    val over = if (frame != null) {
        Modifier.graphicsLayer { alpha = arrived.value }.paint(remember(frame) { BitmapPainter(frame) }, contentScale = ContentScale.Crop)
    } else {
        Modifier
    }
    // A Box without the lambda is a restartable function and opens a recompose scope of its own; with it the call is inline.
    Box(modifier.clipToBounds().then(under).then(over)) {}
}

@Composable
internal fun FilmControls(playback: SeriesPlayback, room: Float, unrolled: () -> Float, cell: () -> PreviewCell?) {
    val open = { (cell()?.weight ?: 0f) * unrolled() }
    Box(Modifier.fillMaxSize()) {
        FilmTimes(playback, room, open, cell)
        FilmSeek(playback, room, open, cell)
    }
}

@Composable
private fun FilmSeek(playback: SeriesPlayback, room: Float, open: () -> Float, cell: () -> PreviewCell?) {
    val haptics = rememberHaptics()
    val height = with(LocalDensity.current) { ScreenRowHeight.toPx() }
    val seconds by remember(playback) { derivedStateOf { playback.playedSeconds } }
    val length = playback.length
    val film by rememberUpdatedState(cell)
    val handle = remember(playback, haptics, room) {
        SeekHandle(
            holds = { at ->
                film()?.let {
                    val playhead = it.playheadAt(playback.progress, FilmEdge.toPx()) - it.squeezed(room).left
                    abs(at.x - playhead) <= HandleTouch.toPx() / 2
                } == true
            },
            tapped = {
                playback.togglePause()
                haptics.play(if (playback.paused) Haptic.CLIP_PAUSED else Haptic.CLIP_RESUMED)
            },
        )
    }
    val paused by remember(playback) { derivedStateOf { playback.paused || playback.ended } }
    val toggle = stringResource(if (paused) Res.string.clip_preview_play else Res.string.clip_preview_pause)
    val seeks = if (LocalStageReach.current) Modifier.meterSeek(playback, haptics, FilmEdge, handle) else Modifier
    Box(
        Modifier.placedWhile { playback.seekable && (playback.seeking || open() >= OPEN_ENOUGH) }
            .standingAt { cell()?.squeezed(room)?.let { Rect(it.left, 0f, it.right, height) } ?: Rect.Zero }
            .testTag(VIEWER_METER)
            .semantics {
                stateDescription = playedOf(seconds, length)
                progressBarRangeInfo = ProgressBarRangeInfo(seconds.toFloat(), 0f..length.inWholeSeconds.coerceAtLeast(1).toFloat())
                setProgress { to ->
                    if (!playback.seekable || !length.isPositive()) return@setProgress false
                    playback.seekBy(to.toDouble().seconds - playback.position)
                    true
                }
                onClick(toggle) {
                    playback.togglePause()
                    true
                }
            }
            .then(seeks),
    ) {}
}

@Composable
private fun FilmTimes(playback: SeriesPlayback, room: Float, open: () -> Float, cell: () -> PreviewCell?) {
    val density = LocalDensity.current
    val height = with(density) { ScreenRowHeight.toPx() }
    val seconds by remember(playback) { derivedStateOf { playback.playedSeconds } }
    val played = animatedFill({ playback.progress }, METER_FRAME_STEP, { playback.seeking })
    val corners = with(density) { FilmCorners(FilmEdge.toPx(), TimeFreeFrom.toPx(), TimeFades.toPx()) }
    val seen = { clear: Float -> (if (playback.gripped) 1f else clear) * open() }
    Box(Modifier.standingAt { cell()?.squeezed(room)?.let { Rect(it.left, 0f, it.right, height) } ?: Rect.Zero }) {
        Box(Modifier.matchParentSize().padding(PreviewRing).graphicsLayer { alpha = open() }.background(TimeShade, FilmShape))
        val start = Modifier.align(Alignment.BottomStart).graphicsLayer { alpha = seen(cell()?.let { corners.startClear(it, played.value) } ?: 0f) }
        val end = Modifier.align(Alignment.BottomEnd).graphicsLayer { alpha = seen(cell()?.let { corners.endClear(it, played.value) } ?: 0f) }
        FilmTime("$seconds", start)
        FilmTime("${playback.length.inWholeSeconds}", end)
    }
}

internal class FilmCorners(private val edge: Float, private val freeFrom: Float, private val fades: Float) {
    fun startClear(film: PreviewCell, played: Float): Float = clear(film.playheadAt(played, edge) - film.left)

    fun endClear(film: PreviewCell, played: Float): Float = clear(film.right - film.playheadAt(played, edge))

    private fun clear(toPlayhead: Float) = ((toPlayhead - freeFrom) / fades).coerceIn(0f, 1f)
}

@Composable
private fun FilmTime(text: String, modifier: Modifier = Modifier) {
    Text(
        text,
        modifier.padding(horizontal = TimeSide, vertical = TimeFoot),
        color = OnMediaBright,
        style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum", shadow = TimeHalo),
        maxLines = 1,
    )
}

internal fun PreviewCell.playheadAt(played: Float, edge: Float): Float =
    if (width <= 2 * edge) centre else lerp(left + edge, right - edge, played.coerceIn(0f, 1f))
