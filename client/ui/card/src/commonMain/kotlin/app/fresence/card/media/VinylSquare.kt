package app.fresence.card.media

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.AnimationVector1D
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.card.motion.ShownTimeKeeper
import app.fresence.card.tile.ArtPalette
import app.fresence.card.tile.ArtStore
import app.fresence.card.tile.Exchange
import app.fresence.card.tile.FitText
import app.fresence.card.tile.idle
import app.fresence.card.tile.muted
import app.fresence.card.tile.slot
import app.fresence.uikit.snapshot.snapshotFlow
import app.fresence.uikit.theme.Motion
import fresence.content.v1.Media
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private val Edge = 10.dp
private val VinylTitleMin = 12.sp
internal const val RISING_SIDE = 1.44f
internal const val RISING_CENTER_X = 0.5f
internal const val RISING_CENTER_Y = 0.98f
private const val KICK_DEGREES = 720f
private const val KICK_CUT_DEGREES = 300f

@Stable
internal class RecordSwap(private val scope: CoroutineScope) {
    var held by mutableStateOf<Media?>(null)
    var titles by mutableFloatStateOf(1f)
        private set
    private var turn: Job? = null
    private val time = ShownTimeKeeper()

    fun turnTo(next: Media?, kick: Animatable<Float, AnimationVector1D>) {
        turn?.cancel()
        turn = scope.launch { time.run { spin(next, kick) } }
    }

    private suspend fun spin(next: Media?, kick: Animatable<Float, AnimationVector1D>) = coroutineScope {
        val start = kick.value
        val cut = start + KICK_CUT_DEGREES
        val end = start + KICK_DEGREES
        launch { kick.animateTo(end, Motion.recordKick) }
        snapshotFlow { kick.value }.first {
            titles = minOf(titles, 1f - (it - start) / KICK_CUT_DEGREES)
            it >= cut
        }
        titles = 0f
        held = next
        snapshotFlow { kick.value }.first {
            titles = maxOf(titles, (it - cut) / (end - cut))
            it >= end
        }
    }
}

@Composable
internal fun rememberRecordSwap(): RecordSwap {
    val scope = rememberCoroutineScope()
    return remember { RecordSwap(scope) }
}

@Composable
internal fun BoxWithConstraintsScope.VinylSquare(media: Media?, shown: Media, onRecord: Boolean, palette: ArtPalette, art: ArtStore) {
    val w = maxWidth
    val side = w * RISING_SIDE
    val swap = rememberRecordSwap()
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Deck(
            media,
            onRecord,
            palette,
            art,
            Modifier
                .offset(w * RISING_CENTER_X - side * DECK_CENTER_X, w * RISING_CENTER_Y - side * DECK_CENTER_Y)
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .requiredSize(side),
            swap,
        )
        val titled = swap.held?.takeIf { media != null } ?: shown
        Exchange(
            titled,
            { it.idle },
            Modifier.align(Alignment.TopStart).fillMaxWidth().padding(Edge).graphicsLayer { alpha = swap.titles },
            slow = true,
        ) { track ->
            Column {
                FitText(
                    track.title,
                    Modifier.slot("title"),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    minSize = VinylTitleMin,
                )
                if (!track.idle && track.artist.isNotEmpty()) {
                    Text(
                        track.artist,
                        Modifier.slot("artist"),
                        color = muted(),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
