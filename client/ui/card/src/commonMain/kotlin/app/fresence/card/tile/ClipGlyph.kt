package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.Dp
import app.fresence.card.media.GlyphDisc
import app.fresence.card.media.PhotoHalo
import app.fresence.card.media.PhotoInk
import app.fresence.card.media.StageGlyphSize
import app.fresence.card.media.StageGlyphTint
import app.fresence.card.media.stageGlyphScrim
import app.fresence.card.sky.symbol
import app.fresence.uikit.Symbol

enum class ClipGlyph(val symbol: String) {
    Play("play_arrow"),
    Replay("replay"),
}

internal fun SeriesPlayback.glyph(): ClipGlyph? = when {
    failed -> null
    ended -> ClipGlyph.Replay
    paused -> ClipGlyph.Play
    else -> null
}

@Composable
fun ClipGlyphDisc(glyph: ClipGlyph, modifier: Modifier = Modifier, disc: Dp = GlyphDisc, size: Dp = StageGlyphSize, bare: Boolean = false) {
    Box(
        modifier.size(disc).then(if (bare) Modifier else Modifier.background(stageGlyphScrim(MaterialTheme.colorScheme.scrim), CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        Symbol(glyph.symbol, size = size, tint = if (bare) PhotoInk else StageGlyphTint, shadow = PhotoHalo.takeIf { bare })
    }
}
