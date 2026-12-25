package app.fresence.card.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.card.tile.ArtPalette
import app.fresence.card.tile.ArtStore
import app.fresence.card.tile.Exchange
import app.fresence.card.tile.FitText
import app.fresence.card.tile.idle
import app.fresence.card.tile.muted
import app.fresence.card.tile.slot
import fresence.content.v1.Media

private val StripEdge = 10.dp
private val StripTitleMin = 12.sp
private val StripArtistMin = 11.sp
internal const val PEEK_RADIUS = 0.9f
internal const val PEEK_CENTER_PAST_EDGE = 0.1f
internal const val PEEK_TEXT_CLEAR = 0.8f

@Composable
internal fun BoxWithConstraintsScope.VinylStrip(media: Media?, shown: Media, onRecord: Boolean, palette: ArtPalette, art: ArtStore) {
    val h = maxHeight
    val w = maxWidth
    val side = h * PEEK_RADIUS / DISC_OF_SIDE
    val swap = rememberRecordSwap()
    Box(Modifier.fillMaxSize().clipToBounds()) {
        Deck(
            media,
            onRecord,
            palette,
            art,
            Modifier
                .offset(w + h * PEEK_CENTER_PAST_EDGE - side * DECK_CENTER_X, h / 2 - side * DECK_CENTER_Y)
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .requiredSize(side),
            swap,
        )
        val titled = swap.held?.takeIf { media != null } ?: shown
        Exchange(
            titled,
            { it.idle },
            Modifier
                .align(Alignment.CenterStart)
                .padding(StripEdge)
                .width(w - h * PEEK_TEXT_CLEAR - StripEdge * 2)
                .graphicsLayer { alpha = swap.titles },
            slow = true,
        ) { track ->
            var oneLine by remember(track.title) { mutableStateOf(true) }
            Column {
                FitText(
                    track.title,
                    Modifier.slot("title"),
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = if (oneLine) 1 else 2,
                    minSize = StripTitleMin,
                    onFit = { if (!it) oneLine = false },
                )
                if (oneLine && !track.idle && track.artist.isNotEmpty()) {
                    FitText(
                        track.artist,
                        Modifier.slot("artist"),
                        color = muted(),
                        style = MaterialTheme.typography.bodySmall,
                        minSize = StripArtistMin,
                    )
                }
            }
        }
    }
}
