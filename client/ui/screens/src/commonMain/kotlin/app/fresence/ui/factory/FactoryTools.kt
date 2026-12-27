package app.fresence.ui.factory

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.VisibilityThreshold
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.factory_place
import app.fresence.ui.resources.factory_stop
import app.fresence.ui.resources.factory_take_back
import app.fresence.ui.resources.factory_tool_details
import app.fresence.ui.resources.factory_tool_size
import app.fresence.ui.resources.factory_tool_states
import app.fresence.ui.resources.factory_tool_tone
import app.fresence.uikit.Symbol
import app.fresence.uikit.fill
import app.fresence.uikit.scroll.horizontalScrollWithWheel
import app.fresence.uikit.theme.Motion
import org.jetbrains.compose.resources.stringResource

private const val ASLEEP = 0.38f
private val CHIP_GAP = 8.dp
private val CHIP_SIDES = 32.dp
private val CHIP_ICON = 18.dp

private val FactoryTool.icon: String
    get() = when (this) {
        FactoryTool.DETAILS -> "tune"
        FactoryTool.TONE -> "palette"
        FactoryTool.SIZE -> "aspect_ratio"
        FactoryTool.STATES -> "visibility"
    }

@Composable
private fun FactoryTool.label(): String = stringResource(
    when (this) {
        FactoryTool.DETAILS -> Res.string.factory_tool_details
        FactoryTool.TONE -> Res.string.factory_tool_tone
        FactoryTool.SIZE -> Res.string.factory_tool_size
        FactoryTool.STATES -> Res.string.factory_tool_states
    },
)

@Composable
internal fun Modifier.dimmed(asleep: Boolean): Modifier {
    val awake = animateFloatAsState(if (asleep) ASLEEP else 1f, Motion.disclose(), label = "awake")
    return graphicsLayer { alpha = awake.value }
}

/** The tools across the whole width: each as wide as its label plus an equal share of the rest, with icons where all of them fit, scrolled where the labels do not. */
@Composable
internal fun ToolRow(page: FactoryPage.Stage, events: FactoryEvents, modifier: Modifier = Modifier) {
    val style = MaterialTheme.typography.labelLarge
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier.fillMaxWidth().dimmed(page.working)) {
        val labels = page.tools.map { it.label() }
        val widths = with(LocalDensity.current) { labels.map { measurer.measure(it, style).size.width.toDp() + CHIP_SIDES } }
        val rest = maxWidth - CHIP_GAP * (labels.size - 1) - widths.fold(0.dp, Dp::plus)
        val share = rest / labels.size
        val scrolls = if (share < 0.dp) Modifier.horizontalScrollWithWheel(rememberScrollState()) else Modifier
        Row(scrolls, Arrangement.spacedBy(CHIP_GAP)) {
            page.tools.forEachIndexed { index, tool ->
                val icon = tool.icon.takeIf { share >= CHIP_ICON + CHIP_GAP }
                Tool(labels[index], icon, tool == page.tool, !page.working, { events.onTool(tool) }, Modifier.width(widths[index] + share.coerceAtLeast(0.dp)))
            }
        }
    }
}

@Composable
private fun Tool(label: String, icon: String?, on: Boolean, enabled: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val colors = MaterialTheme.colorScheme
    val fill by animateColorAsState(if (on) colors.secondaryContainer else colors.surfaceContainerHigh, label = "toolFill")
    val ink = if (on) colors.onSecondaryContainer else colors.onSurface
    Row(
        modifier.height(48.dp).clip(CircleShape).fill({ fill }).toggleable(on, enabled, Role.Button) { onClick() }.padding(horizontal = 12.dp),
        Arrangement.Center,
        Alignment.CenterVertically,
    ) {
        icon?.let { Symbol(it, Modifier.padding(end = 8.dp), size = CHIP_ICON, tint = ink) }
        Text(label, color = ink, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
internal fun SquareButton(button: FactoryButton, events: FactoryEvents, place: String = stringResource(Res.string.factory_place)) {
    val colors = MaterialTheme.colorScheme
    val stops = button != FactoryButton.PLACE
    val corner by animateDpAsState(if (stops) 32.dp else 20.dp, Motion.panel(Dp.VisibilityThreshold), label = "squareCorner")
    val fill by animateColorAsState(if (stops) colors.secondaryContainer else colors.primary, label = "squareFill")
    Surface(
        onClick = if (stops) events.onStop else events.onPlace,
        modifier = Modifier.size(64.dp)
            .graphicsLayer {
                shape = RoundedCornerShape(corner)
                clip = true
            }
            .fill({ fill }),
        color = Color.Transparent,
        contentColor = if (stops) colors.onSecondaryContainer else colors.onPrimary,
    ) {
        AnimatedContent(button, transitionSpec = { fadeIn() togetherWith fadeOut() }, contentAlignment = Alignment.Center, label = "square") {
            Box(Modifier.size(64.dp), Alignment.Center) {
                Symbol(
                    when (it) {
                        FactoryButton.PLACE -> "check"
                        FactoryButton.STOP -> "stop"
                        FactoryButton.TAKE_BACK -> "close"
                    },
                    size = 28.dp,
                    contentDescription = when (it) {
                        FactoryButton.PLACE -> place
                        FactoryButton.STOP -> stringResource(Res.string.factory_stop)
                        FactoryButton.TAKE_BACK -> stringResource(Res.string.factory_take_back)
                    },
                )
            }
        }
    }
}
