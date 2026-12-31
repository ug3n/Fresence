package app.fresence.ui.media.capture

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.height
import androidx.compose.ui.unit.lerp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.width
import app.fresence.card.media.FadesEachDraw
import app.fresence.uikit.Symbol
import app.fresence.uikit.pressable
import app.fresence.uikit.theme.cardSurface
import app.fresence.uikit.theme.flexFamily

internal val CardCorner = 32.dp
internal val TileCorner = 20.dp
internal val SmallCorner = 16.dp
internal val FaceIcon = 26.dp
internal val ShutterCorner = 28.dp
internal val RoomButton = 56.dp
private val LabelInset = 8.dp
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

internal fun DpRect.inside(outer: DpRect) = DpRect(left - outer.left, top - outer.top, right - outer.left, bottom - outer.top)

internal fun Modifier.at(box: () -> DpRect) = layout { measurable, _ ->
    val place = box()
    val size = Constraints.fixed(place.width.roundToPx().coerceAtLeast(0), place.height.roundToPx().coerceAtLeast(0))
    val placed = measurable.measure(size)
    layout(placed.width, placed.height) { placed.place(place.left.roundToPx(), place.top.roundToPx()) }
}

internal fun Modifier.fade(shown: () -> Float) = graphicsLayer { alpha = shown().coerceIn(0f, 1f) }

internal fun lerp(from: DpRect, to: DpRect, part: Float) = DpRect(
    lerp(from.left, to.left, part),
    lerp(from.top, to.top, part),
    lerp(from.right, to.right, part),
    lerp(from.bottom, to.bottom, part),
)

internal fun around(box: DpRect, size: Dp): DpRect {
    val x = (box.left + box.right) / 2
    val y = (box.top + box.bottom) / 2
    return DpRect(x - size / 2, y - size / 2, x + size / 2, y + size / 2)
}

internal fun Modifier.filled(color: Color, level: () -> Float) = drawBehind {
    val part = level().coerceIn(0f, 1f)
    drawRect(color, Offset(0f, size.height * (1f - part)), Size(size.width, size.height * part))
}

private val NotAhead: () -> Boolean = { false }

internal val LocalBuiltAhead = staticCompositionLocalOf { NotAhead }

@Composable
internal fun Shown(alpha: () -> Float, modifier: Modifier = Modifier, content: @Composable BoxScope.() -> Unit) {
    val tile = LocalBuiltAhead.current !== NotAhead
    Built(alpha) { unseen ->
        val faded = if (tile) Modifier.tileFade(alpha) else Modifier.fade(alpha)
        Box(unseen.then(modifier).then(faded), contentAlignment = Alignment.Center, content = content)
    }
}

private fun Modifier.tileFade(shown: () -> Float) = graphicsLayer {
    alpha = shown().coerceIn(0f, 1f)
    compositingStrategy = FadesEachDraw
}

// Built ahead and still unseen, a box is measured and not placed: nothing draws it, taps it or reads it out.
@Composable
private fun Built(shown: () -> Float, box: @Composable (Modifier) -> Unit) {
    val read by rememberUpdatedState(shown)
    val ahead = LocalBuiltAhead.current
    val seen = remember { derivedStateOf { read() > 0f } }
    val built by remember(ahead) { derivedStateOf { seen.value || ahead() } }
    if (!built) return
    val placedOnceSeen = Modifier.layout { measurable, constraints ->
        val measured = measurable.measure(constraints)
        layout(measured.width, measured.height) { if (seen.value) measured.place(0, 0) }
    }
    CompositionLocalProvider(LocalBuiltAhead provides NotAhead) { box(placedOnceSeen) }
}

@Composable
internal fun Tile(
    box: DpRect,
    color: () -> Color,
    modifier: Modifier = Modifier,
    corner: Dp = TileCorner,
    shown: () -> Float = { 1f },
    onClick: (() -> Unit)? = null,
    label: String? = null,
    content: @Composable BoxScope.() -> Unit = {},
) = Tile({ box }, color, modifier, corner, shown, onClick, label, content)

@Composable
internal fun Tile(
    place: () -> DpRect,
    color: () -> Color,
    modifier: Modifier = Modifier,
    corner: Dp = TileCorner,
    shown: () -> Float = { 1f },
    onClick: (() -> Unit)? = null,
    label: String? = null,
    content: @Composable BoxScope.() -> Unit = {},
) {
    Built(shown) { unseen ->
        val named = if (label == null) Modifier else Modifier.semantics(mergeDescendants = true) { contentDescription = label }
        val pressed = if (onClick == null) Modifier else Modifier.pressable(onClick = onClick)
        val placed = unseen.at(place).tileFade(shown).clip(RoundedCornerShape(corner))
        Box(placed.drawBehind { drawRect(color()) }.then(modifier).then(named).then(pressed), contentAlignment = Alignment.Center, content = content)
    }
}

@Composable
internal fun Face(icon: String, label: String?, tint: Color, size: Dp = FaceIcon) = Face(label, tint) { Symbol(icon, size = size, tint = tint) }

@Composable
internal fun Face(label: String?, tint: Color, glyph: @Composable () -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        glyph()
        if (label != null) {
            Text(
                label,
                Modifier.padding(horizontal = LabelInset),
                style = MaterialTheme.typography.labelLarge,
                color = tint,
                textAlign = TextAlign.Center,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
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
