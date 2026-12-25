package app.fresence.card.media

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import app.fresence.card.tile.ArtPalette
import app.fresence.card.tile.ArtStore
import fresence.content.v1.Media

internal const val CELL_DISC = 0.92f

@Composable
internal fun BoxWithConstraintsScope.VinylCell(media: Media?, shown: Media, onRecord: Boolean, palette: ArtPalette, art: ArtStore) {
    val w = maxWidth
    val side = w * CELL_DISC / (2 * DISC_OF_SIDE)
    Box(Modifier.fillMaxSize().clipToBounds().semantics { contentDescription = shown.title }) {
        Deck(
            media,
            onRecord,
            palette,
            art,
            Modifier
                .offset(w / 2 - side * DECK_CENTER_X, w / 2 - side * DECK_CENTER_Y)
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .requiredSize(side),
            rememberRecordSwap(),
            withArm = false,
        )
    }
}
