package app.fresence.card.tile

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import app.fresence.card.motion.LocalTileValue
import app.fresence.card.resources.Res
import app.fresence.card.resources.clock_you
import app.fresence.card.sky.at
import app.fresence.uikit.Symbol
import app.fresence.uikit.time.DayPart
import app.fresence.uikit.time.after
import app.fresence.uikit.time.dayPartsAhead
import app.fresence.uikit.time.hhmm
import app.fresence.uikit.time.shortSpanText
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.stringResource

private const val STRONG_PART_ALPHA = 0.7f
private const val SOFT_PART_ALPHA = 0.16f
private const val SOFT_PART_OUTLINE_ALPHA = 0.5f
private const val LIGHT_INK_LUMINANCE = 0.5f
private const val CURRENT_PART_MIN_SHARE = 0.22f
private val DayBarHeight = 26.dp
private val DayBarCorner = 8.dp
private val DayBarGap = 2.dp
private val DayBarOutline = 1.dp
private val DayBarPartPad = 4.dp
private val DayBarGlyphGap = 4.dp
private val DayMarkGap = 4.dp
private val DayMarkSpace = 6.dp

internal class DayInk(val fill: Color, val accent: Color, val onAccent: Color)

@Composable
internal fun dayMarkStyle() = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")

private fun partWeights(parts: List<DayPart>, lifted: Boolean): List<Float> {
    val minutes = parts.map { (it.to - it.from).inWholeMinutes.toFloat() }
    if (!lifted) return minutes
    val rest = minutes.drop(1).sum()
    val floor = rest * CURRENT_PART_MIN_SHARE / (1 - CURRENT_PART_MIN_SHARE)
    return listOf(maxOf(minutes.first(), floor)) + minutes.drop(1)
}

@Composable
internal fun DayBar(moment: Moment, day: DayInk, height: Dp = DayBarHeight, marked: Boolean = true, glyphs: Boolean = true, markGap: Dp = DayMarkGap) {
    if (!shows("bar")) return
    val parts = dayPartsAhead(moment.time)
    val weights = partWeights(parts, lifted = glyphs)
    Column(Modifier.fillMaxWidth().sweptIn(LocalTileValue.current), Arrangement.spacedBy(markGap)) {
        Row(Modifier.fillMaxWidth().height(height).slot("bar"), Arrangement.spacedBy(DayBarGap)) {
            parts.forEachIndexed { index, part ->
                val left = if (index == 0) shortSpanText(part.to - part.from) else null
                DayBarPart(part, left, day, glyphs, Modifier.weight(weights[index]).fillMaxHeight())
            }
        }
        if (marked && shows("bar_mark")) DayMarks(parts, weights, moment.viewerTime)
    }
}

@Composable
private fun DayMarks(parts: List<DayPart>, weights: List<Float>, viewer: LocalTime) {
    val style = dayMarkStyle()
    val you = stringResource(Res.string.clock_you)
    val starts = parts.drop(1).map { viewer.after(it.from).hhmm() }
    val options = starts.mapIndexed { i, at -> if (i == 0) listOf("$you $at", at) else listOf(at) }
    val widths = options.map { texts -> texts.map { measured(it, style).width } }
    val markHeight = measured(starts.firstOrNull().orEmpty(), style).height
    BoxWithConstraints(Modifier.fillMaxWidth().height(markHeight)) {
        val room = maxWidth - DayBarGap * (parts.size - 1)
        val total = weights.sum()
        var taken = 0.dp
        options.forEachIndexed { i, texts ->
            val start = room * (weights.take(i + 1).sum() / total) + DayBarGap * (i + 1)
            val pick = texts.indices.firstOrNull { min(start, maxWidth - widths[i][it]) >= taken }
            if (pick != null) {
                val x = min(start, maxWidth - widths[i][pick])
                Text(texts[pick], Modifier.offset(x = x).slot("bar_mark"), style = style, color = muted(), maxLines = 1, softWrap = false)
                taken = x + widths[i][pick] + DayMarkSpace
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-without-default-check")
private fun DayBarPart(part: DayPart, left: String?, day: DayInk, glyphs: Boolean, modifier: Modifier) {
    val ink = LocalContentColor.current
    val strong = part.night != (ink.luminance() > LIGHT_INK_LUMINANCE)
    val current = left != null
    val background = if (current) day.accent else ink.copy(alpha = if (strong) STRONG_PART_ALPHA else SOFT_PART_ALPHA)
    val tint = if (current) {
        day.onAccent
    } else if (strong) {
        day.fill
    } else {
        ink
    }
    val style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum")
    val text = left?.let { measured(it, style) }
    val shape = RoundedCornerShape(DayBarCorner)
    val edge = if (current || strong) Modifier else Modifier.border(DayBarOutline, ink.copy(alpha = SOFT_PART_OUTLINE_ALPHA), shape)
    BoxWithConstraints(modifier.clip(shape).background(background).then(edge)) {
        val room = maxWidth - DayBarPartPad * 2
        val glyphFits = glyphs && room >= ClockGlyphSize && maxHeight >= ClockGlyphSize
        val textFits = glyphFits && shows("bar_part") && text != null && room >= ClockGlyphSize + DayBarGlyphGap + text.width && maxHeight >= text.height
        Row(Modifier.fillMaxSize(), Arrangement.spacedBy(DayBarGlyphGap, Alignment.CenterHorizontally), Alignment.CenterVertically) {
            if (glyphFits) Symbol(if (part.night) GLYPH_NIGHT else GLYPH_DAY, size = ClockGlyphSize, tint = tint)
            if (textFits) Text(left.orEmpty(), Modifier.slot("bar_part"), color = tint, style = style, maxLines = 1)
        }
    }
}
