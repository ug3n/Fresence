package app.fresence.card.tile

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import fresence.content.v1.Media

private const val PLACEHOLDER_ALPHA = 0.1f
private const val HASH_MIX = -0x61c88647
private const val HASH_SHIFT = 16

private val ArtlessSeeds = listOf(0xFFE57373, 0xFFFFB74D, 0xFFD4C050, 0xFF81C784, 0xFF4DB6AC, 0xFF64B5F6, 0xFF9575CD, 0xFFF06292).map(::Color)

class ArtPalette(
    val fill: Color,
    val content: Color,
    val accent: Color,
    val shade: Color,
    val placeholder: Color = content.copy(alpha = PLACEHOLDER_ALPHA).compositeOver(fill),
)

fun artlessSeed(media: Media): Color = artlessSeed(artlessKey(media.artist, media.title))

internal fun artlessKey(artist: String?, title: String): String = artist?.takeIf { it.isNotBlank() } ?: title

internal fun artlessSeed(key: String): Color = ArtlessSeeds[((key.hashCode() * HASH_MIX) ushr HASH_SHIFT) % ArtlessSeeds.size]

@Composable
fun neutralPalette(): ArtPalette {
    val content = LocalContentColor.current
    return ArtPalette(Color.Transparent, content, content, Color.Black)
}

@Composable
fun quietPalette(): ArtPalette {
    val scheme = MaterialTheme.colorScheme
    return ArtPalette(scheme.surfaceContainerHighest, scheme.onSurface, scheme.onSurfaceVariant, Color.Black)
}
