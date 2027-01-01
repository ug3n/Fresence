package app.fresence.ui.rooms.link

import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.ui.layer.lastWhile
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.tile_link_cancel
import app.fresence.ui.resources.tile_link_from
import app.fresence.ui.resources.tile_link_open
import app.fresence.ui.rooms.LocalFriendLinks
import app.fresence.uikit.BackHandler
import app.fresence.uikit.pressable
import app.fresence.uikit.rememberSettle
import app.fresence.uikit.safeDrawingWithoutKeyboard
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private const val SCRIM_ALPHA = 0.45f
private const val QUIET_ALPHA = 0.12f
private val TileCorner = 16.dp
private val PanelCorner = 32.dp
private val PanelInset = 16.dp
private val PanelPadding = 22.dp
private val PanelMinHeight = 260.dp
private val PanelMaxWidth = 420.dp
private val ButtonHeight = 52.dp

/** The question about a link of a friend's tile: the tile grows over the dimmed screen. */
@Composable
internal fun TileLinkLayer() {
    val ask = LocalFriendLinks.current ?: return
    val asked = ask.question
    val shown = rememberSettle(0f, Motion.panel(Motion.RestFraction))
    val question = lastWhile(asked, keep = asked != null)
    LaunchedEffect(asked != null) { shown.settleTo(if (asked != null) 1f else 0f) }
    val leaving by remember { derivedStateOf { shown.running || shown.value > 0f } }
    if (question == null || asked == null && !leaving) return
    BackHandler(asked != null) { ask.cancel() }
    val scrim = MaterialTheme.colorScheme.scrim
    val dismiss = remember { MutableInteractionSource() }
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier.matchParentSize()
                .drawBehind { drawRect(scrim, alpha = SCRIM_ALPHA * shown.value.coerceIn(0f, 1f)) }
                .then(if (asked != null) Modifier.pressable(interactionSource = dismiss, indication = null) { ask.cancel() } else Modifier),
        )
        GrownPlate(question, onCancel = ask::cancel, onOpen = ask::open, progress = { shown.value })
    }
}

@Composable
private fun GrownPlate(question: LinkQuestion, onCancel: () -> Unit, onOpen: () -> Unit, progress: () -> Float) {
    val colors = MaterialTheme.colorScheme
    val plate = question.spot.plate.compositeOver(colors.surface)
    val content = colors.on(plate)
    var origin by remember { mutableStateOf(Offset.Zero) }
    var panel by remember { mutableStateOf(Rect.Zero) }
    Layout(
        content = { Question(question, plate, content, onCancel, onOpen, progress) },
        modifier = Modifier.fillMaxSize()
            .windowInsetsPadding(WindowInsets.safeDrawingWithoutKeyboard)
            .onPlaced { origin = it.positionInRoot() }
            .drawBehind {
                val at = progress()
                val tile = question.spot.bounds.translate(-origin)
                val now = lerp(if (tile.isEmpty) panel else tile, panel, at)
                val corner = TileCorner.toPx() + (PanelCorner - TileCorner).toPx() * at.coerceIn(0f, 1f)
                drawRoundRect(plate, now.topLeft, now.size, CornerRadius(corner), alpha = if (tile.isEmpty) at.coerceIn(0f, 1f) else 1f)
            },
    ) { measurables, constraints ->
        val inset = PanelInset.roundToPx()
        val width = max(0, min(constraints.maxWidth - 2 * inset, PanelMaxWidth.roundToPx()))
        val height = max(0, constraints.maxHeight - 2 * inset)
        val placeable = measurables.single().measure(constraints.copy(width, width, min(PanelMinHeight.roundToPx(), height), height))
        layout(constraints.maxWidth, constraints.maxHeight) {
            val tile = question.spot.bounds.translate(-(coordinates?.positionInRoot() ?: Offset.Zero))
            val x = (tile.center.x.roundToInt() - width / 2).coerceIn(inset, max(inset, constraints.maxWidth - width - inset))
            val y = tile.top.roundToInt().coerceIn(inset, max(inset, constraints.maxHeight - placeable.height - inset))
            panel = Rect(x.toFloat(), y.toFloat(), (x + width).toFloat(), (y + placeable.height).toFloat())
            placeable.place(x, y)
        }
    }
}

@Composable
private fun Question(question: LinkQuestion, plate: Color, content: Color, onCancel: () -> Unit, onOpen: () -> Unit, progress: () -> Float) {
    val from = stringResource(Res.string.tile_link_from, question.name)
    Surface(
        modifier = Modifier.graphicsLayer { alpha = (2f * progress() - 1f).coerceIn(0f, 1f) }.semantics {
            paneTitle = from
            isTraversalGroup = true
        },
        color = Color.Transparent,
        contentColor = content,
    ) {
        Column(Modifier.padding(PanelPadding), Arrangement.SpaceBetween) {
            val domainEndFirst = rememberScrollState(Int.MAX_VALUE)
            Column(Modifier.weight(1f, fill = false).verticalScroll(domainEndFirst), Arrangement.spacedBy(6.dp)) {
                Text(question.host, style = MaterialTheme.typography.displaySmall.copy(fontSize = 40.sp, lineHeight = 46.sp, fontWeight = FontWeight.Bold))
                Text(from, style = MaterialTheme.typography.titleMedium)
            }
            Row(Modifier.fillMaxWidth().padding(top = PanelPadding), Arrangement.spacedBy(8.dp)) {
                Answer(stringResource(Res.string.tile_link_cancel), content.copy(alpha = QUIET_ALPHA), content, onCancel, Modifier.weight(1f))
                Answer(stringResource(Res.string.tile_link_open), content, plate, onOpen, Modifier.weight(1f))
            }
        }
    }
}

@Composable
private fun Answer(label: String, container: Color, content: Color, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(onClick, modifier.heightIn(min = ButtonHeight), colors = ButtonDefaults.buttonColors(container, content)) {
        Text(label, style = MaterialTheme.typography.titleMedium)
    }
}

/** The plate colour is the program's: a role brings its own content colour, another takes what reads better on it. */
private fun ColorScheme.on(plate: Color): Color {
    val paired = contentColorFor(plate)
    if (paired != Color.Unspecified) return paired
    return if (contrast(onSurface, plate) >= contrast(surface, plate)) onSurface else surface
}

private fun contrast(a: Color, b: Color): Float = (max(a.luminance(), b.luminance()) + 0.05f) / (min(a.luminance(), b.luminance()) + 0.05f)
