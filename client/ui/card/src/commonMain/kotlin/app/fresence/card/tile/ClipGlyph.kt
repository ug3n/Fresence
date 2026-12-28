package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.unit.Dp
import app.fresence.card.media.GlyphDisc
import app.fresence.card.media.StageGlyphSize
import app.fresence.card.media.StageGlyphTint
import app.fresence.card.media.stageGlyphScrim
import app.fresence.card.sky.symbol
import app.fresence.uikit.Symbol

private val BareGlyphInk = Color.White.copy(alpha = 0.4f)
private val BareGlyphHalo = Shadow(Color.Black.copy(alpha = 0.95f), Offset.Zero, blurRadius = 7f)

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
fun ClipGlyphDisc(
    glyph: ClipGlyph,
    modifier: Modifier = Modifier,
    disc: Dp = GlyphDisc,
    size: Dp = StageGlyphSize,
    bare: Boolean = false,
    ink: Color? = null,
) {
    val discless = bare || ink != null
    Box(
        modifier.size(disc).then(if (discless) Modifier else Modifier.background(stageGlyphScrim(MaterialTheme.colorScheme.scrim), CircleShape)),
        contentAlignment = Alignment.Center,
    ) {
        Symbol(glyph.symbol, size = size, tint = ink ?: if (bare) BareGlyphInk else StageGlyphTint, shadow = BareGlyphHalo.takeIf { bare })
    }
}
