package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathOperation
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.fresence.card.resources.Res
import app.fresence.card.resources.moon_days_to_full
import app.fresence.card.resources.moon_days_to_new
import app.fresence.card.resources.moon_first_quarter
import app.fresence.card.resources.moon_full
import app.fresence.card.resources.moon_last_quarter
import app.fresence.card.resources.moon_new
import app.fresence.card.resources.moon_waning_crescent
import app.fresence.card.resources.moon_waning_gibbous
import app.fresence.card.resources.moon_waxing_crescent
import app.fresence.card.resources.moon_waxing_gibbous
import app.fresence.card.sky.MoonNext
import app.fresence.card.sky.MoonPhase
import app.fresence.card.sky.MoonPhaseName
import app.fresence.card.sky.moonAge
import app.fresence.card.sky.moonNext
import app.fresence.card.sky.moonPhaseAt
import app.fresence.card.sky.moonPhaseName
import app.fresence.uikit.theme.MoonPalette
import fresence.content.v1.Widget
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.time.Instant
import androidx.compose.ui.graphics.lerp as lerpColor

private const val TERMINATOR_STEPS = 64
private const val NIGHT_SIDE = 0.1f
private const val EARTHSHINE = 0.16f
private const val LIMB_SIDE = 0.16f
private const val LIMB_LIFT = 0.2f
private const val LIMB_RADIUS = 0.88f
private val MoonInset = 6.dp
private val WideTextEnd = 8.dp
private val WideTextGap = 2.dp
private val RowTextGap = 10.dp
private val TallTextInset = 3.dp
private val SquareTextInset = 6.dp
private val TextBottom = 10.dp
private val RowNameSize = 19.sp
private val SquareNameSize = 16.sp
private val WideNameSize = 15.sp
private val TallNameSize = 13.sp
private val NextSize = 12.sp

private fun disc(center: Offset, r: Float) = Path().apply { addOval(Rect(center, r)) }

private fun litSide(center: Offset, r: Float, illumination: Float, side: Float) = Path().apply {
    fun edge(step: Int, reach: Float): Offset {
        val a = -PI / 2 + PI * step / TERMINATOR_STEPS
        return center + Offset(side * reach * cos(a).toFloat(), r * sin(a).toFloat())
    }
    moveTo(center.x, center.y - r)
    for (step in 1..TERMINATOR_STEPS) edge(step, r).let { lineTo(it.x, it.y) }
    for (step in TERMINATOR_STEPS downTo 0) edge(step, r * (1 - 2 * illumination)).let { lineTo(it.x, it.y) }
    close()
}

private fun DrawScope.drawMoon(illumination: Float, waxing: Boolean, night: Color) {
    val r = size.minDimension / 2
    val side = if (waxing) 1f else -1f
    val whole = disc(center, r)
    val lit = litSide(center, r, illumination, side)
    val limb = disc(center + Offset(-side * r * LIMB_SIDE, -r * LIMB_LIFT), r * LIMB_RADIUS)
    drawPath(whole, lerpColor(night, MoonPalette.Dusk, EARTHSHINE))
    drawPath(Path.combine(PathOperation.Difference, whole, limb), night)
    drawPath(lit, MoonPalette.Dusk)
    drawPath(Path.combine(PathOperation.Intersect, lit, limb), MoonPalette.Light)
}

@Composable
private fun MoonDisc(phase: MoonPhase, night: Color, modifier: Modifier = Modifier) {
    val lit = animatedFill(phase.illumination)
    Canvas(modifier) { drawMoon(lit.value, phase.waxing, night) }
}

@Composable
private fun MoonPhaseName.text(): String = stringResource(
    when (this) {
        MoonPhaseName.NEW -> Res.string.moon_new
        MoonPhaseName.WAXING_CRESCENT -> Res.string.moon_waxing_crescent
        MoonPhaseName.FIRST_QUARTER -> Res.string.moon_first_quarter
        MoonPhaseName.WAXING_GIBBOUS -> Res.string.moon_waxing_gibbous
        MoonPhaseName.FULL -> Res.string.moon_full
        MoonPhaseName.WANING_GIBBOUS -> Res.string.moon_waning_gibbous
        MoonPhaseName.LAST_QUARTER -> Res.string.moon_last_quarter
        MoonPhaseName.WANING_CRESCENT -> Res.string.moon_waning_crescent
    },
)

@Composable
internal fun BoxWithConstraintsScope.MoonTile(widget: Widget, now: Instant, plate: Color) {
    val age = moonAge(now)
    val phase = moonPhaseAt(age)
    val name = moonPhaseName(age).text()
    val content = LocalContentColor.current
    val night = if (content.isDark) content else lerpColor(plate, Color.White, NIGHT_SIDE)
    if (widget.shownShape.polygon != null) return MoonDisc(phase, night, Modifier.fillMaxSize().padding(inset()))
    when (moonLayout(widget.cols, widget.rows)) {
        MoonLayout.CELL -> MoonDisc(phase, night, Modifier.fillMaxSize().padding(MoonInset))
        MoonLayout.WIDE -> MoonBeside(phase, night, WideTextGap) {
            FitText(name, style = nameStyle(WideNameSize), maxLines = 2)
        }
        MoonLayout.ROW -> MoonBeside(phase, night, RowTextGap) {
            FitText(name, style = nameStyle(RowNameSize))
            NextPhase(moonNext(age))
        }
        MoonLayout.TALL -> Column(Modifier.fillMaxSize().padding(bottom = TextBottom), Arrangement.SpaceBetween, Alignment.CenterHorizontally) {
            MoonDisc(phase, night, Modifier.fillMaxWidth().aspectRatio(1f).padding(MoonInset))
            FitText(name, Modifier.padding(horizontal = TallTextInset), style = nameStyle(TallNameSize), maxLines = 2, textAlign = TextAlign.Center)
        }
        MoonLayout.SQUARE -> Column(Modifier.fillMaxSize().padding(bottom = TextBottom), horizontalAlignment = Alignment.CenterHorizontally) {
            MoonDisc(phase, night, Modifier.weight(1f).fillMaxWidth().padding(MoonInset))
            Column(Modifier.padding(horizontal = SquareTextInset), horizontalAlignment = Alignment.CenterHorizontally) {
                FitText(name, style = nameStyle(SquareNameSize), textAlign = TextAlign.Center)
                NextPhase(moonNext(age))
            }
        }
    }
}

@Composable
private fun nameStyle(size: TextUnit): TextStyle =
    MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold, fontSize = size, lineHeight = 1.15.em)

@Composable
private fun MoonBeside(phase: MoonPhase, night: Color, gap: Dp, text: @Composable ColumnScope.() -> Unit) =
    Row(Modifier.fillMaxSize().padding(end = WideTextEnd), Arrangement.spacedBy(gap), Alignment.CenterVertically) {
        MoonDisc(phase, night, Modifier.fillMaxHeight().aspectRatio(1f).padding(MoonInset))
        Column(Modifier.weight(1f), content = text)
    }

@Composable
private fun NextPhase(next: MoonNext) {
    val plural = if (next.toFull) Res.plurals.moon_days_to_full else Res.plurals.moon_days_to_new
    FitText(pluralStringResource(plural, next.days, next.days), style = MaterialTheme.typography.labelMedium.copy(fontSize = NextSize), color = muted())
}

enum class MoonLayout { CELL, WIDE, ROW, TALL, SQUARE }

fun moonLayout(cols: Int, rows: Int): MoonLayout = when {
    cols == 1 && rows == 1 -> MoonLayout.CELL
    cols == 1 -> MoonLayout.TALL
    rows > 1 -> MoonLayout.SQUARE
    cols == 2 -> MoonLayout.WIDE
    else -> MoonLayout.ROW
}
