package app.fresence.card.tile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.fresence.card.resources.Res
import app.fresence.card.resources.computer_no_data
import app.fresence.card.resources.computer_on
import app.fresence.card.resources.type_computer
import app.fresence.protocol.SlotFallback
import app.fresence.uikit.theme.flexFamily
import app.fresence.uikit.theme.flexFamilyFor
import fresence.content.v1.Form
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.stringResource
import androidx.compose.ui.graphics.lerp as lerpColor

private val UptimeInset = PaddingValues(start = 12.dp, top = 7.dp, end = 12.dp)
private val UptimeMaxSize = 38.sp
private val UptimeRestSize = 18.sp
private val UptimeLabelSize = 12.sp
private const val UPTIME_WIDTH = 80f
private const val UPTIME_WEIGHT = 800
private const val UPTIME_ROUND = 100f
private const val UNIT_WIDTH = 90f
private const val UNIT_WEIGHT = 700
private const val UNIT_FRACTION = 18f / 38f
private const val SOFT_INK = 0.75f
private const val NBSP = '\u00A0'

internal val Widget.drawsUptimeSign: Boolean
    get() = source == UPTIME_SOURCE && cols == 2 && rows == 1 && shownForm == Form.FORM_TEXT && shownShape == TileShape.TILE_SHAPE_ROUNDED

@Composable
private fun numerals(): TextStyle = TextStyle(
    fontFamily = flexFamily(UPTIME_WIDTH, UPTIME_WEIGHT, UPTIME_ROUND),
    fontWeight = FontWeight(UPTIME_WEIGHT),
    fontSize = UptimeMaxSize,
    lineHeight = 1.em,
    letterSpacing = (-0.02).em,
)

private fun withUnits(text: String, size: TextUnit, unit: SpanStyle): AnnotatedString = buildAnnotatedString {
    text.split(NBSP, ' ').forEachIndexed { i, word ->
        if (i > 0) append(if (i % 2 == 0) ' ' else NBSP)
        if (i % 2 == 0) append(word) else withStyle(unit.copy(fontSize = size * UNIT_FRACTION)) { append(word) }
    }
}

@Composable
internal fun UptimeSign(widget: Widget, reading: MeasureReading?, modifier: Modifier = Modifier) {
    val since = reading?.time
    val plate = LocalTileFill.current
    val ink = LocalContentColor.current
    val soft = if (plate == Color.Unspecified) MaterialTheme.colorScheme.onSurfaceVariant else lerpColor(plate, ink, SOFT_INK)
    val short = stringResource(Res.string.type_computer)
    val label = widget.label.ifEmpty { if (since == null) short else stringResource(Res.string.computer_on) }
    val labelStyle = MaterialTheme.typography.labelMedium.copy(fontSize = UptimeLabelSize)
    ValueRuleLayout(Form.FORM_TEXT, widget, reading, modifier.padding(UptimeInset)) {
        Column(Modifier.fillMaxSize(), Arrangement.Center, Alignment.Start) {
            if (shows("label")) RuleText("label", label, style = labelStyle, color = soft, fallbacks = mapOf(SlotFallback.SHORT to short), shrinkFirst = true)
            if (since == null) {
                val rest = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = UptimeRestSize)
                RuleText("value", stringResource(Res.string.computer_no_data), style = rest, color = soft)
            } else {
                val elapsed = uptimeText(since)
                val family = flexFamilyFor(elapsed, UNIT_WIDTH, UNIT_WEIGHT, UPTIME_ROUND)
                val unit = SpanStyle(color = soft, fontFamily = family, fontWeight = FontWeight(UNIT_WEIGHT))
                RuleText("value", elapsed, style = numerals(), decorate = { text, size -> withUnits(text, size, unit) })
            }
        }
    }
}
