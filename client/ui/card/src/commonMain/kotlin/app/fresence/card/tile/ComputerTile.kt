package app.fresence.card.tile

import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.fresence.card.motion.TileProp
import app.fresence.card.motion.prop
import app.fresence.card.motion.shownColor
import app.fresence.card.motion.shownFloat
import app.fresence.card.resources.Res
import app.fresence.card.resources.computer_cpu
import app.fresence.card.resources.computer_disk
import app.fresence.card.resources.computer_memory
import app.fresence.card.resources.computer_off
import app.fresence.card.resources.tile_missing
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.model.computerElements
import app.fresence.uikit.FrameCount
import app.fresence.uikit.MarkFrames
import app.fresence.uikit.handCursor
import app.fresence.uikit.theme.Motion
import app.fresence.uikit.time.agoText
import okio.ByteString
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.graphics.lerp as lerpColor
import fresence.content.v1.Color as ColorRole

private val ShortNames = mapOf(
    "cpu" to Res.string.computer_cpu,
    "memory" to Res.string.computer_memory,
    "disk" to Res.string.computer_disk,
)

private const val HIGH_LOAD = 0.9f
private const val FILL_TINT = 0.25f
private const val HALF_LUMINANCE = 0.5f
private val NamedStroke = 2.dp
private val HeroSize = 28.dp
private val OffSize = 20.dp
private val SecondSize = 16.dp
private val InnerX = 12.dp
private val InnerY = 6.dp
private val SecondGap = 12.dp

class ComputerGroups(val devices: List<ByteString>, val named: ByteString?, val onTap: (WidgetView) -> Unit) {
    val several: Boolean get() = devices.size > 1
}

@Composable
internal fun ComputerTile(view: WidgetView, dimmed: Boolean, modifier: Modifier = Modifier, computers: ComputerGroups? = null) {
    val widget = view.widget
    val computer = widget.computer ?: return
    val parts = computer.elements.filter { it in computerElements }
    val hero = parts.firstOrNull() ?: return
    MarkFrames(FrameCount.TILES)
    val groups = computers?.takeIf { it.several }
    val named = groups?.named == computer.device
    val shown = view.state as? WidgetState.Shown
    val off = shown?.offline == true
    val levels = parts.associateWith { id -> shown?.elements?.get(id)?.element?.reading()?.fill?.coerceIn(0f, 1f) }
    val level = levels[hero].takeUnless { off } ?: 0f
    val high = level >= HIGH_LOAD
    val scheme = MaterialTheme.colorScheme
    val (plate, plateInk) = tileColors(widget.color)
    val fillColor by shownColor(scheme.fillTone(high, widget.color != ColorRole.COLOR_UNSPECIFIED, plate, plateInk), Motion.vinylSwap())
    val ink = if (high) scheme.onErrorContainer else plateInk
    val fill by animatedFill(level)
    val alpha by shownFloat(if (dimmed) scheme.dimmedAlpha else 1f, MaterialTheme.motionScheme.defaultEffectsSpec())
    val line = scheme.primary
    val press = remember { MutableInteractionSource() }
    val tap = if (groups != null) {
        Modifier.handCursor().clickable(press, indication = null) { groups.onTap(view) }
    } else {
        Modifier
    }
    Box(
        modifier.graphicsLayer { fadeAsOne(alpha) }.then(tap).clip(RoundedTile).drawBehind {
            drawRect(plate)
            val top = size.height * (1f - fill)
            drawRect(fillColor, Offset(0f, top), Size(size.width, size.height - top))
            if (named) {
                val stroke = NamedStroke.toPx()
                drawRoundRect(
                    line,
                    Offset(stroke / 2, stroke / 2),
                    Size(size.width - stroke, size.height - stroke),
                    CornerRadius(RoundedTileRadius.toPx()),
                    style = Stroke(stroke),
                )
            }
        },
    ) {
        CompositionLocalProvider(LocalContentColor provides ink, LocalTileFill provides plate) {
            Row(Modifier.fillMaxSize().padding(horizontal = InnerX, vertical = InnerY), Arrangement.SpaceBetween) {
                when {
                    off -> Column {
                        Numeral(stringResource(Res.string.computer_off), OffSize, Modifier.slot("off_value"))
                        shown.lastSeen?.let { Caption(agoText(it), Modifier.slot("off_seen")) }
                    }
                    levels.values.all { it == null } -> EmptyName(sourceName(hero))
                    else -> {
                        Hero(hero, levels[hero], ShortNames.getValue(hero))
                        Row(Modifier.align(Alignment.Bottom), Arrangement.spacedBy(SecondGap)) {
                            parts.drop(1).forEach { id -> Second(id, levels[id], ShortNames.getValue(id)) }
                        }
                    }
                }
            }
        }
    }
}

private fun ColorScheme.fillTone(high: Boolean, ownColor: Boolean, plate: Color, plateInk: Color): Color {
    val containerUnderInk = primaryContainer.takeIf { (it.luminance() > HALF_LUMINANCE) == (plate.luminance() > HALF_LUMINANCE) }
    return when {
        high -> errorContainer
        ownColor -> lerpColor(plate, plateInk, FILL_TINT)
        else -> containerUnderInk ?: lerpColor(plate, primary, FILL_TINT)
    }
}

@Composable
private fun percent(fill: Float?): String = fill?.let { wholePercent(it).toString() } ?: stringResource(Res.string.tile_missing)

@Composable
private fun Hero(id: String, fill: Float?, name: StringResource) {
    Column {
        Numeral(percent(fill), HeroSize, Modifier.slot("${id}_value").prop(TileProp.BIG_VALUE), unit = fill?.let { PERCENT_SIGN })
        Caption(stringResource(name), Modifier.slot("${id}_label"))
    }
}

@Composable
private fun Second(id: String, fill: Float?, name: StringResource) {
    Column(horizontalAlignment = Alignment.End) {
        Numeral(percent(fill), SecondSize, Modifier.slot("${id}_value"), unit = fill?.let { PERCENT_SIGN })
        Caption(stringResource(name), Modifier.slot("${id}_label"))
    }
}

@Composable
private fun Caption(text: String, modifier: Modifier = Modifier) = Text(text, modifier, muted(), style = MaterialTheme.typography.labelSmall, maxLines = 1)

@Composable
private fun Numeral(text: String, height: Dp, modifier: Modifier = Modifier, unit: String? = null) {
    val size = with(LocalDensity.current) { height.toSp() }
    val shown = buildAnnotatedString {
        append(text)
        if (unit != null) withStyle(SpanStyle(fontSize = size / 2)) { append(unit) }
    }
    Text(shown, modifier, style = valueStyle(TextStyle(fontSize = size, lineHeight = size)), maxLines = 1)
}
