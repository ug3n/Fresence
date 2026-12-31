package app.fresence.ui.factory

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.toPath
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.graphics.shapes.Morph
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.ask_hint
import app.fresence.ui.resources.factory_send
import app.fresence.uikit.Symbol
import app.fresence.uikit.Tooltip
import app.fresence.uikit.pressable
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Instant

internal val AskRestHeight = 64.dp
private val OpenHeight = 108.dp
private val FigureSize = 22.dp
private const val QUARTER = 90f

internal fun Modifier.askPlate(color: Color, open: () -> Float) = drawBehind {
    drawRoundRect(color, cornerRadius = CornerRadius(lerp(32.dp, 28.dp, open()).toPx()))
}

@Composable
internal fun AskBody(open: Float, start: Dp, end: Dp, words: @Composable RowScope.() -> Unit, foot: @Composable BoxScope.(width: Dp) -> Unit) {
    val near = open.coerceIn(0f, 1f)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = lerp(AskRestHeight, OpenHeight, open))
                .padding(start = start, end = lerp(66.dp, end, near), bottom = lerp(0.dp, OpenHeight - AskRestHeight, near)),
            Arrangement.spacedBy(12.dp),
            Alignment.CenterVertically,
            words,
        )
        foot(maxWidth)
    }
}

internal fun BoxScope.askChipPlace(end: Dp) = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = end, bottom = 10.dp)

internal fun BoxScope.askSendPlace() = Modifier.align(Alignment.BottomEnd).padding(10.dp)

/** The plus that opens the field and the arrow that sends are one button, `open` is how far it has turned. */
@Composable
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
internal fun AskSend(open: Float, ready: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val morph = remember { Morph(MaterialShapes.Cookie9Sided, MaterialShapes.Circle) }
    val sends = open > 0.5f
    val named = stringResource(if (sends) Res.string.factory_send else Res.string.ask_hint)
    Box(modifier) {
        Tooltip(named) {
            Box(
                Modifier.size(44.dp).drawBehind {
                    drawPath(morph.toPath(open).apply { transform(Matrix().apply { scale(size.width, size.height) }) }, colors.primary)
                }.clip(CircleShape).pressable(enabled = ready || !sends, onClick = onClick).semantics { contentDescription = named },
                Alignment.Center,
            ) {
                Symbol("add", Modifier.graphicsLayer { alpha = 1f - open }.rotate(QUARTER * open), tint = colors.onPrimary)
                Symbol("arrow_upward", Modifier.graphicsLayer { alpha = open }.rotate(QUARTER * (open - 1f)), tint = colors.onPrimary)
            }
        }
    }
}

@Composable
internal fun AskRunRow(
    since: Instant?,
    words: String,
    line: String,
    modifier: Modifier = Modifier,
    figureModifier: Modifier = Modifier,
    rest: Dp = AskRestHeight,
    buttons: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val working = if (since == null) Modifier else Modifier.clip(RoundedCornerShape(rest / 2)).workingBlocks(since)
    Row(
        modifier.heightIn(min = rest).then(working).padding(start = 22.dp, end = 12.dp),
        Arrangement.spacedBy(16.dp),
        Alignment.CenterVertically,
    ) {
        Box(figureModifier.size(FigureSize), Alignment.Center) {
            if (since != null) {
                WorkShape(true, FigureSize)
            } else {
                @OptIn(ExperimentalMaterial3ExpressiveApi::class)
                Box(Modifier.size(20.dp).background(colors.primary, MaterialShapes.Cookie4Sided.toShape()))
            }
        }
        Column(Modifier.weight(1f)) {
            Text(words, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(line, style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant, maxLines = 2)
        }
        buttons()
    }
}

@Composable
internal fun AskFilledButton(icon: String, name: String, onClick: () -> Unit) = Tooltip(name) {
    FilledIconButton(onClick, Modifier.size(40.dp)) { Symbol(icon, contentDescription = name) }
}

@Composable
internal fun AskTonalButton(icon: String, name: String, onClick: () -> Unit) = Tooltip(name) {
    FilledTonalIconButton(onClick, Modifier.size(40.dp)) { Symbol(icon, contentDescription = name) }
}
