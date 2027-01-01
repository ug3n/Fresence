package app.fresence.ui.layer

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.scene.TileSpot
import app.fresence.uikit.BackHandler
import app.fresence.uikit.pressable
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.theme.Motion
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val SCRIM_ALPHA = 0.45f
private val TileCorner = 16.dp
private val PanelCorner = 32.dp
private val PanelInset = 16.dp
private val PanelMaxWidth = 420.dp

internal class GrownColors(val plate: Color, val content: Color)

@Composable
internal fun <T : Any> GrownTile(
    subject: T?,
    spot: (T) -> TileSpot,
    title: @Composable (T) -> String,
    onDismiss: () -> Unit,
    insets: WindowInsets,
    minHeight: Dp,
    maxHeight: Dp = Dp.Infinity,
    content: @Composable (T, GrownColors) -> Unit,
) {
    val shown = rememberSettle(0f, Motion.panel(Motion.RestFraction))
    val held = lastWhile(subject, keep = subject != null)
    LaunchedEffect(subject != null) { shown.settleTo(if (subject != null) 1f else 0f) }
    val leaving by remember { derivedStateOf { shown.running || shown.value > 0f } }
    if (held == null || subject == null && !leaving) return
    BackHandler(subject != null, onDismiss)
    val scrim = MaterialTheme.colorScheme.scrim
    val dismiss = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.matchParentSize()
                .drawBehind { drawRect(scrim, alpha = SCRIM_ALPHA * shown.value.coerceIn(0f, 1f)) }
                .then(if (subject != null) Modifier.pressable(interactionSource = dismiss, indication = null) { onDismiss() } else Modifier),
        )
        val at = spot(held)
        val colors = MaterialTheme.colorScheme
        val plate = at.plate.compositeOver(colors.surface)
        val filled = GrownColors(plate, colors.on(plate))
        val name = title(held)
        Plate(at, plate, insets, minHeight, maxHeight, progress = { shown.value }) {
            Surface(
                modifier = Modifier.graphicsLayer { alpha = (2f * shown.value - 1f).coerceIn(0f, 1f) }.semantics {
                    paneTitle = name
                    isTraversalGroup = true
                },
                color = Color.Transparent,
                contentColor = filled.content,
            ) { content(held, filled) }
        }
    }
}

@Composable
private fun Plate(spot: TileSpot, plate: Color, insets: WindowInsets, minHeight: Dp, maxHeight: Dp, progress: () -> Float, content: @Composable () -> Unit) {
    var origin by remember { mutableStateOf(Offset.Zero) }
    var panel by remember { mutableStateOf(Rect.Zero) }
    Layout(
        content = content,
        modifier = Modifier.fillMaxSize()
            .windowInsetsPadding(insets)
            .onPlaced { origin = it.positionInRoot() }
            .drawBehind {
                val at = progress()
                val tile = spot.bounds.translate(-origin)
                val now = lerp(if (tile.isEmpty) panel else tile, panel, at)
                val corner = TileCorner.toPx() + (PanelCorner - TileCorner).toPx() * at.coerceIn(0f, 1f)
                drawRoundRect(plate, now.topLeft, now.size, CornerRadius(corner), alpha = if (tile.isEmpty) at.coerceIn(0f, 1f) else 1f)
            },
    ) { measurables, constraints ->
        val inset = PanelInset.roundToPx()
        val width = max(0, min(constraints.maxWidth - 2 * inset, PanelMaxWidth.roundToPx()))
        val room = max(0, constraints.maxHeight - 2 * inset)
        val tallest = if (maxHeight == Dp.Infinity) room else min(maxHeight.roundToPx(), room)
        val placeable = measurables.single().measure(constraints.copy(width, width, min(minHeight.roundToPx(), tallest), tallest))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val tile = spot.bounds.translate(-(coordinates?.positionInRoot() ?: Offset.Zero))
            val left = if (tile.isEmpty) (constraints.maxWidth - width) / 2 else tile.center.x.roundToInt() - width / 2
            val top = if (tile.isEmpty) (constraints.maxHeight - placeable.height) / 2 else tile.top.roundToInt()
            val x = left.coerceIn(inset, max(inset, constraints.maxWidth - width - inset))
            val y = top.coerceIn(inset, max(inset, constraints.maxHeight - placeable.height - inset))
            panel = Rect(x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + placeable.height).toFloat())
            placeable.place(x, y)
        }
    }
}

/** The plate colour is the program's: a role brings its own content colour, another takes what reads better on it. */
private fun ColorScheme.on(plate: Color): Color {
    val paired = contentColorFor(plate)
    if (paired != Color.Unspecified) return paired
    return if (contrast(onSurface, plate) >= contrast(surface, plate)) onSurface else surface
}

private fun contrast(a: Color, b: Color): Float = (max(a.luminance(), b.luminance()) + 0.05f) / (min(a.luminance(), b.luminance()) + 0.05f)
