package app.fresence.card.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.paint
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import androidx.compose.ui.util.lerp
import app.fresence.card.media.unfold.standingAt
import app.fresence.card.resources.Res
import app.fresence.card.resources.clip_preview_pause
import app.fresence.card.resources.clip_preview_play
import app.fresence.card.tile.SeekHandle
import app.fresence.card.tile.SeriesItem
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.clipPreview
import app.fresence.card.tile.meterSeek
import app.fresence.card.tile.rememberClipStill
import app.fresence.media.strip.FilmStripSize
import app.fresence.media.strip.rememberFilmStrip
import app.fresence.uikit.Haptic
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds

internal val FilmEdge = 24.dp
private const val FILM_COVERS_BY = 0.2f
private const val OPEN_ENOUGH = 0.5f
private val HandleTouch = 48.dp
private val TimeSides = 12.dp
private val TimeEnds = 6.dp
private val TimeOverRow = 12.dp
const val VIEWER_SEEK_TIME = "viewer_seek_time"

internal val SeriesItem.hasFilm: Boolean get() = this is SeriesItem.Reel && file != null

@Composable
internal fun Film(item: SeriesItem.Reel, opened: () -> Float) {
    val drawn by remember(item.id) { derivedStateOf { opened() > 0f } }
    val file = item.file
    if (!drawn || file == null) return
    val side = with(LocalDensity.current) { FilmStripSize.height.roundToPx() }
    val still = rememberClipStill(item.post, item.file, side) ?: remember(item.clip.thumbhash) { clipPreview(item.clip.thumbhash) }
    val strip = Modifier.requiredSize(FilmStripSize.width, FilmStripSize.height).graphicsLayer { alpha = (opened() / FILM_COVERS_BY).coerceIn(0f, 1f) }
    FilmFrames(file, still, strip)
}

/** Frames spread over the clip of [file], filling [modifier]; [still] stands in for each until it is decoded. */
@Composable
fun FilmFrames(file: String, still: ImageBitmap?, modifier: Modifier = Modifier) {
    val frames = rememberFilmStrip(file)
    Row(modifier) {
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
internal fun FilmControls(playback: SeriesPlayback, unrolled: () -> Float, cell: () -> PreviewCell?) {
    val open = { (cell()?.weight ?: 0f) * unrolled() }
    val rowHeight = with(LocalDensity.current) { ScreenRowHeight.toPx() }
    val overTheFilm = Modifier.standingAt { cell()?.let { Rect(it.left, 0f, it.right, rowHeight) } ?: Rect.Zero }
    Box(Modifier.fillMaxSize()) {
        FilmSeek(playback, open, cell, overTheFilm)
    }
}

@Composable
private fun FilmSeek(playback: SeriesPlayback, open: () -> Float, cell: () -> PreviewCell?, modifier: Modifier = Modifier) {
    val haptics = rememberHaptics()
    val seconds by remember(playback) { derivedStateOf { playback.playedSeconds } }
    val length = playback.length
    val film by rememberUpdatedState(cell)
    val handle = remember(playback, haptics) {
        SeekHandle(
            holds = { at -> film()?.let { abs(at.x - it.playheadAt(playback.progress, FilmEdge.toPx()) + it.left) <= HandleTouch.toPx() / 2 } == true },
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
            .then(modifier)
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

/** The time of a sought clip over the middle of its film, standing above the row. */
@Composable
internal fun SeekTime(playback: SeriesPlayback, cell: () -> PreviewCell?) {
    val seconds by remember(playback) { derivedStateOf { playback.playedSeconds } }
    val sought by remember(playback) { derivedStateOf { playback.gripped } }
    Text(
        playedOf(seconds, playback.length),
        Modifier.aboveTheRow { cell()?.centre ?: 0f }
            .hiddenWhile(!sought)
            .testTag(VIEWER_SEEK_TIME)
            .background(MaterialTheme.colorScheme.inverseSurface, CircleShape)
            .padding(horizontal = TimeSides, vertical = TimeEnds),
        color = MaterialTheme.colorScheme.inverseOnSurface,
        style = MaterialTheme.typography.labelLarge.copy(fontFeatureSettings = "tnum"),
        maxLines = 1,
    )
}

private fun Modifier.aboveTheRow(centre: () -> Float) = layout { measurable, constraints ->
    val placeable = measurable.measure(constraints.copy(minWidth = 0, minHeight = 0, maxHeight = Constraints.Infinity))
    layout(constraints.maxWidth, 0) {
        val left = (centre() - placeable.width / 2).roundToInt().coerceIn(0, (constraints.maxWidth - placeable.width).coerceAtLeast(0))
        placeable.place(left, -placeable.height - TimeOverRow.roundToPx())
    }
}

internal fun PreviewCell.playheadAt(played: Float, edge: Float): Float =
    if (width <= 2 * edge) centre else lerp(left + edge, right - edge, played.coerceIn(0f, 1f))
