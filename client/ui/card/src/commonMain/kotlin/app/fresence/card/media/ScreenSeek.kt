package app.fresence.card.media

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import app.fresence.card.tile.SeriesPlayback
import app.fresence.card.tile.TileOpening
import app.fresence.card.tile.animatedFill
import app.fresence.card.tile.meterSeek
import app.fresence.uikit.rememberHaptics
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.theme.OnMedia
import app.fresence.uikit.theme.OnMediaMuted
import kotlin.time.Duration.Companion.seconds

private val TrackHeight = 4.dp
private val HeldTrackHeight = 12.dp
private val BarHeight = 16.dp
private val HeldBarHeight = 28.dp
private val BarWidth = 4.dp
private const val SEEK_TRACK_ALPHA = 0.2f

@Composable
internal fun ScreenSeek(opening: TileOpening, modifier: Modifier = Modifier) {
    val playback = opening.series ?: return
    Row(
        modifier.arrivesOnItsPage(opening, playback),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PlayedTime(playback)
        FlatSeekMeter(playback, Modifier.weight(1f).fillMaxHeight().padding(horizontal = 12.dp))
        PlayTime(playback.length, OnMediaMuted, MaterialTheme.typography.labelMedium)
        if (playback.hasSound) SoundToggle(playback, ButtonGround.SCREEN)
    }
}

@Composable
internal fun PlayedTime(playback: SeriesPlayback, large: Boolean = false) {
    val seconds by remember(playback) { derivedStateOf { (playback.length * playback.progress.toDouble()).inWholeSeconds } }
    PlayTime(seconds.seconds, OnMedia, if (large) MaterialTheme.typography.headlineMedium else MaterialTheme.typography.labelMedium)
}

@Composable
private fun FlatSeekMeter(playback: SeriesPlayback, modifier: Modifier = Modifier) {
    val fill = animatedFill({ playback.progress }, METER_FRAME_STEP, { playback.seeking })
    val track = animateDpAsState(if (playback.seeking) HeldTrackHeight else TrackHeight, Motion.arrive())
    val bar = animateDpAsState(if (playback.seeking) HeldBarHeight else BarHeight, Motion.arrive())
    Box(modifier.testTag(VIEWER_METER).meterSeek(playback, rememberHaptics()), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxWidth().height(HeldBarHeight)) {
            val mid = size.height / 2
            val head = size.width * fill.value
            val stroke = track.value.toPx()
            fun along(from: Float, to: Float, color: Color) {
                if (to - from > stroke) drawLine(color, Offset(from + stroke / 2, mid), Offset(to - stroke / 2, mid), stroke, StrokeCap.Round)
            }
            along(0f, size.width, OnMedia.copy(alpha = SEEK_TRACK_ALPHA))
            along(0f, head, OnMedia)
            val width = BarWidth.toPx()
            val reach = (bar.value.toPx() - width) / 2
            val x = head.coerceIn(width / 2, size.width - width / 2)
            drawLine(OnMedia, Offset(x, mid - reach), Offset(x, mid + reach), width, StrokeCap.Round)
        }
    }
}
