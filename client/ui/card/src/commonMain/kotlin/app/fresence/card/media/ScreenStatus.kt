package app.fresence.card.media

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import app.fresence.card.resources.Res
import app.fresence.card.resources.clip_playback_failed
import app.fresence.card.resources.media_not_downloaded
import app.fresence.card.resources.media_unavailable
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.MediaDim
import app.fresence.uikit.theme.OnMedia
import org.jetbrains.compose.resources.stringResource

internal val ScreenGlyphDisc = 72.dp
internal val ScreenGlyphSize = 48.dp
private val StatusDisc = 64.dp
private val StatusGlyph = 32.dp
private val DownloadRing = 48.dp
private const val STATUS_DISC_ALPHA = 0.16f
private const val RING_TRACK_ALPHA = 0.25f

@Composable
internal fun PlaybackBroken(failed: Boolean, modifier: Modifier = Modifier) {
    val shown = animateFloatAsState(if (failed) 1f else 0f, MaterialTheme.motionScheme.defaultEffectsSpec())
    val gone by remember { derivedStateOf { shown.value == 0f } }
    if (!failed && gone) return
    Dimmed(modifier.graphicsLayer { alpha = shown.value }) { StatusMark("refresh", stringResource(Res.string.clip_playback_failed)) }
}

@Composable
internal fun ScreenNotDownloaded(missing: Boolean, unavailable: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxSize()) {
        LeavesOnArrival(missing) {
            val outage = LocalMediaFetch.current.outage
            val waiting = stringResource(Res.string.media_not_downloaded)
            Dimmed(Modifier.testTag(NOT_DOWNLOADED_TAG)) {
                when {
                    unavailable -> StatusMark("refresh", stringResource(Res.string.media_unavailable))
                    outage == Outage.NETWORK -> StatusMark("wifi_off", waiting)
                    outage == Outage.SERVER -> StatusMark("cloud_off", waiting)
                    else -> CircularProgressIndicator(
                        Modifier.size(DownloadRing).semantics { contentDescription = waiting },
                        color = OnMedia,
                        trackColor = OnMedia.copy(alpha = RING_TRACK_ALPHA),
                    )
                }
            }
        }
    }
}

@Composable
private fun Dimmed(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Box(modifier.fillMaxSize().background(MediaDim), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun StatusMark(symbol: String, text: String) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(StatusDisc).background(OnMedia.copy(alpha = STATUS_DISC_ALPHA), CircleShape), contentAlignment = Alignment.Center) {
            Symbol(symbol, size = StatusGlyph, tint = OnMedia)
        }
        Text(text, color = OnMedia, style = MaterialTheme.typography.bodyMedium)
    }
}
