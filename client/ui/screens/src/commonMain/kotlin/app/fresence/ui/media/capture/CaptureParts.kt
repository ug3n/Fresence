package app.fresence.ui.media.capture

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import app.fresence.uikit.Pressable
import app.fresence.uikit.Symbol
import app.fresence.uikit.theme.cardSurface
import app.fresence.uikit.theme.flexFamily

internal val CardCorner = 32.dp
internal val TileCorner = 20.dp
internal val SmallCorner = 16.dp
internal val ShutterCorner = 28.dp
internal const val SCRIM = 0.6f
internal const val DIMMED = 0.35f
private const val TILE_TINT = 0.08f
private const val FILL_TINT = 0.3f

@Immutable
internal data class CaptureInk(val page: Color, val ink: Color, val muted: Color, val tile: Color, val fill: Color, val solid: Color, val onSolid: Color)

@Composable
internal fun captureInk(): CaptureInk {
    val colors = MaterialTheme.colorScheme
    val tile = lerp(colors.cardSurface, colors.onSurface, TILE_TINT)
    return CaptureInk(
        page = colors.cardSurface,
        ink = colors.onSurface,
        muted = colors.onSurfaceVariant,
        tile = tile,
        fill = lerp(tile, colors.primary, FILL_TINT),
        solid = colors.primary,
        onSolid = colors.onPrimary,
    )
}

internal fun Modifier.at(box: DpRect) = absoluteOffset(box.left, box.top).size(box.width, box.height)

internal enum class FillFrom { BOTTOM, LEFT, RIGHT }

internal fun Modifier.filled(level: Float, color: Color, from: FillFrom = FillFrom.BOTTOM) = drawBehind {
    val part = level.coerceIn(0f, 1f)
    when (from) {
        FillFrom.BOTTOM -> drawRect(color, Offset(0f, size.height * (1f - part)), Size(size.width, size.height * part))
        FillFrom.LEFT -> drawRect(color, Offset.Zero, Size(size.width * part, size.height))
        FillFrom.RIGHT -> drawRect(color, Offset(size.width * (1f - part), 0f), Size(size.width * part, size.height))
    }
}

@Composable
internal fun Tile(
    box: DpRect,
    color: Color,
    modifier: Modifier = Modifier,
    corner: Dp = TileCorner,
    onClick: (() -> Unit)? = null,
    label: String? = null,
    content: @Composable BoxScope.() -> Unit = {},
) {
    val named = if (label == null) Modifier else Modifier.semantics(mergeDescendants = true) { contentDescription = label }
    val shaped = Modifier.at(box).clip(RoundedCornerShape(corner)).background(color).then(modifier).then(named)
    if (onClick == null) {
        Box(shaped, contentAlignment = Alignment.Center, content = content)
    } else {
        Pressable(onClick, shaped) { Box(Modifier.align(Alignment.Center), contentAlignment = Alignment.Center, content = content) }
    }
}

@Composable
internal fun Face(icon: String, label: String?, tint: Color, size: Dp = 26.dp) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Symbol(icon, size = size, tint = tint)
        if (label != null) Text(label, style = MaterialTheme.typography.labelLarge, color = tint, maxLines = 1)
    }
}

@Composable
internal fun Numeral(text: String, size: Int, color: Color, unit: String = "", width: Float = 100f) {
    val fixed = size / LocalDensity.current.fontScale
    val shown = buildAnnotatedString {
        append(text)
        withStyle(SpanStyle(fontSize = (fixed / 2).sp)) { append(unit) }
    }
    val style = TextStyle(fontFamily = flexFamily(width, 700, 100f), fontSize = fixed.sp, lineHeight = fixed.sp, fontFeatureSettings = "tnum")
    Text(shown, color = color, maxLines = 1, softWrap = false, style = style)
}
