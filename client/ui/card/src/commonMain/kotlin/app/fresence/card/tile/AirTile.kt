package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.card.resources.Res
import app.fresence.card.resources.air_aqi
import app.fresence.card.resources.air_good
import app.fresence.card.resources.air_hazardous
import app.fresence.card.resources.air_moderate
import app.fresence.card.resources.air_sensitive
import app.fresence.card.resources.air_sensitive_short
import app.fresence.card.resources.air_unhealthy
import app.fresence.card.resources.air_very_unhealthy
import app.fresence.card.resources.air_very_unhealthy_short
import app.fresence.card.resources.type_air
import app.fresence.card.sky.at
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.protocol.TileCondition
import app.fresence.protocol.TileRules
import app.fresence.protocol.WidgetType
import fresence.content.v1.AirQuality
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

// US EPA AQI breakpoints and category colours.
enum class AirCategory(val upTo: Int, val color: Color, val words: List<StringResource>) {
    GOOD(50, Color(0xFF43A047), listOf(Res.string.air_good)),
    MODERATE(100, Color(0xFFF2C200), listOf(Res.string.air_moderate)),
    SENSITIVE(150, Color(0xFFFB8C00), listOf(Res.string.air_sensitive, Res.string.air_sensitive_short)),
    UNHEALTHY(200, Color(0xFFE53935), listOf(Res.string.air_unhealthy)),
    VERY_UNHEALTHY(300, Color(0xFF8E24AA), listOf(Res.string.air_very_unhealthy, Res.string.air_very_unhealthy_short)),
    HAZARDOUS(Int.MAX_VALUE, Color(0xFF7B1F2B), listOf(Res.string.air_hazardous)),
    ;

    companion object {
        fun of(aqi: Int): AirCategory = entries.first { aqi <= it.upTo }
    }
}

private class AirReading(val air: AirQuality) {
    val category = AirCategory.of(air.us_aqi)
}

@Composable
private fun AirCategory.texts(): List<String> = words.map { stringResource(it) }

@Composable
internal fun BoxWithConstraintsScope.AirTile(view: WidgetView, fill: Color) {
    val id = view.widget.air?.ref?.element.orEmpty()
    val resolved = (view.state as? WidgetState.Shown)?.elements?.get(id)
    val air = resolved?.element?.air
    val conditions = if (air == null) emptySet() else setOf(TileCondition.READING)
    val layout = remember(view.widget, conditions) { AirRule.layoutFor(view.widget.ruleTarget(), conditions) }
    val reading = air?.let(::AirReading)
    val name = view.widget.label.ifEmpty { stringResource(Res.string.type_air) }
    RuleLayout(layout, conditions, Pair(view.widget, air), Modifier.fillMaxSize()) {
        when {
            view.widget.cols < 2 -> AirCell(reading, name, fill)
            view.widget.rows < 2 -> AirWide(reading, name, fill)
            else -> AirSquare(reading, name, fill)
        }
    }
}

private val AirRule = TileRules.first { it.type == WidgetType.AIR }

@Composable
private fun BoxWithConstraintsScope.AirCell(reading: AirReading?, name: String, fill: Color) {
    val side = inset() * 0.8f
    Box(Modifier.padding(start = side, top = inset(), end = side).align(Alignment.TopCenter)) { AirValue(reading, name, 15.sp) }
    CatFace(reading?.category, fill, maxWidth * CELL_CAT, Modifier.align(Alignment.BottomCenter).slot("face"))
}

@Composable
private fun BoxWithConstraintsScope.AirWide(reading: AirReading?, name: String, fill: Color) {
    CatFace(reading?.category, fill, maxHeight * WIDE_CAT, Modifier.align(Alignment.BottomStart).padding(start = 6.dp).slot("face"))
    Column(
        Modifier.padding(inset()).fillMaxSize().padding(start = (maxHeight * WIDE_CAT - 4.dp).coerceAtLeast(0.dp)),
        Arrangement.SpaceBetween,
        Alignment.CenterHorizontally,
    ) {
        AirValue(reading, name, 20.sp)
        if (reading != null && shows("word")) {
            FitText(
                reading.category.texts(),
                Modifier.weight(1f, fill = false).slot("word"),
                style = MaterialTheme.typography.labelMedium,
                color = muted(),
                textAlign = TextAlign.Center,
                minSize = WideWordMinSize,
                dropWhenNoneFits = true,
            )
        }
        ScaleBar(reading?.category, thickness = 4.dp, Modifier.slot("scale"))
    }
}

@Composable
private fun BoxWithConstraintsScope.AirSquare(reading: AirReading?, name: String, fill: Color) {
    val pad = inset()
    val catWidth = maxWidth * SQUARE_CAT
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxWidth().padding(start = pad, top = pad, end = pad), Arrangement.spacedBy(4.dp), Alignment.CenterHorizontally) {
            AirValue(reading, name, 22.sp)
            if (reading != null) {
                FitText(
                    listOf(reading.air.city),
                    Modifier.fillMaxWidth().slot("place"),
                    style = MaterialTheme.typography.titleSmall,
                    color = muted(),
                    textAlign = TextAlign.Center,
                )
            }
            ScaleBar(reading?.category, thickness = 5.dp, Modifier.slot("scale"))
        }
        BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.BottomCenter) {
            val width = minOf(catWidth, (maxHeight + SquareCatOverlap) / FACE_CROP)
            CatFace(reading?.category, fill, width, Modifier.wrapContentHeight(Alignment.Bottom, unbounded = true).slot("face"))
        }
    }
}

@Composable
private fun AirValue(reading: AirReading?, name: String, size: TextUnit) = if (reading == null) {
    RuleText("missing", name, style = MaterialTheme.typography.titleSmall, color = muted())
} else {
    AqiValue(reading.air.us_aqi, size)
}

@Composable
private fun AqiValue(aqi: Int, size: TextUnit) {
    Row(horizontalArrangement = Arrangement.spacedBy(3.dp)) {
        RuleText("aqi", aqi.toString(), Modifier.weight(1f, fill = false).alignByBaseline(), style = valueStyle().copy(fontSize = size))
        if (shows("unit")) {
            RuleText("unit", stringResource(Res.string.air_aqi), Modifier.alignByBaseline(), style = MaterialTheme.typography.labelSmall, color = muted())
        }
    }
}

@Composable
@NonRestartableComposable
private fun ScaleBar(category: AirCategory?, thickness: Dp, modifier: Modifier = Modifier) =
    Dissolve(category, AirLook, modifier.fillMaxWidth().height(thickness)) { shown ->
        val rest = LocalContentColor.current.copy(alpha = SCALE_REST_ALPHA)
        Canvas(Modifier.fillMaxSize()) {
            val gap = 2.dp.toPx()
            val count = AirCategory.entries.size
            val width = (size.width - gap * (count - 1)) / count
            AirCategory.entries.forEachIndexed { index, step ->
                val on = step == shown
                val height = if (on) size.height else size.height * SCALE_REST_HEIGHT
                val at = Offset(index * (width + gap), (size.height - height) / 2)
                drawRoundRect(if (on) step.color else rest, at, Size(width, height), CornerRadius(height / 2))
            }
        }
    }

private val AirLook: (AirCategory?) -> Any = { it ?: Unit }

private enum class Mask { NONE, SURGICAL, RESPIRATOR, GAS }

private class AirMood(val look: CompanionMood, val mask: Mask = Mask.NONE)

private val Asleep = AirMood(CompanionMood(eyes = CompanionEyes.CLOSED))

private val AirCategory?.mood: AirMood
    get() = when (this) {
        null -> Asleep
        AirCategory.GOOD -> AirMood(CompanionMood(CompanionEyes.HAPPY, CompanionMouth.SMILE, blush = true))
        AirCategory.MODERATE -> AirMood(CompanionMood(CompanionEyes.OPEN, CompanionMouth.FLAT))
        AirCategory.SENSITIVE -> AirMood(CompanionMood(CompanionEyes.OPEN, CompanionMouth.WAVY, sweat = SweatCheek, brows = true))
        AirCategory.UNHEALTHY -> AirMood(CompanionMood(CompanionEyes.OPEN, CompanionMouth.NONE, brows = true), Mask.SURGICAL)
        AirCategory.VERY_UNHEALTHY -> AirMood(CompanionMood(CompanionEyes.SQUEEZED, CompanionMouth.NONE, sweat = SweatCheek), Mask.RESPIRATOR)
        AirCategory.HAZARDOUS -> AirMood(CompanionMood(CompanionEyes.OPEN, CompanionMouth.NONE, whiskers = false), Mask.GAS)
    }

@Composable
@NonRestartableComposable
private fun CatFace(category: AirCategory?, fill: Color, width: Dp, modifier: Modifier = Modifier) =
    Dissolve(category, AirLook, modifier.size(width, width * FACE_CROP)) { shown ->
        val mood = shown.mood
        MoodCat(mood.look, fill, width, FACE_CROP) { u ->
            when (mood.mask) {
                Mask.NONE -> Unit
                Mask.SURGICAL -> drawSurgical(u)
                Mask.RESPIRATOR -> drawRespirator(u)
                Mask.GAS -> drawGasMask(u)
            }
        }
    }

private val Cloth = Color(0xFFDDEAF3)
private val ClothFold = Color(0xFFA9C1D3)
private val ShellSeam = Color(0xFFC8C6BA)
private val Band = Color(0xFF5E86A8)
private val Sides = listOf(-1f, 1f)

private fun DrawScope.drawSurgical(u: Float) {
    val p = UnitGrid(u)
    for (s in Sides) {
        drawLine(Cloth, p(50f + s * 18f, 52.5f), p(50f + s * 33f, 44f), 1.5f * u, StrokeCap.Round)
        drawLine(Cloth, p(50f + s * 18f, 64f), p(50f + s * 34f, 51f), 1.5f * u, StrokeCap.Round)
    }
    drawRoundRect(Cloth, p(31f, 50f), Size(38f * u, 16.5f * u), CornerRadius(5f * u))
    for (y in listOf(54.5f, 58.5f, 62.5f)) drawLine(ClothFold, p(34f, y), p(66f, y), 1.3f * u, StrokeCap.Round)
}

private fun DrawScope.drawRespirator(u: Float) {
    val p = UnitGrid(u)
    for (s in Sides) {
        drawLine(Band, p(50f + s * 16f, 54f), p(50f + s * 35f, 43f), 1.8f * u, StrokeCap.Round)
        drawLine(Band, p(50f + s * 15f, 64f), p(50f + s * 35f, 55f), 1.8f * u, StrokeCap.Round)
    }
    val cup = Path().apply {
        moveTo(31f * u, 57f * u)
        cubicTo(33f * u, 50f * u, 42f * u, 48.5f * u, 50f * u, 48.5f * u)
        cubicTo(58f * u, 48.5f * u, 67f * u, 50f * u, 69f * u, 57f * u)
        cubicTo(69f * u, 64f * u, 60f * u, 68.5f * u, 50f * u, 68.5f * u)
        cubicTo(40f * u, 68.5f * u, 31f * u, 64f * u, 31f * u, 57f * u)
        close()
    }
    drawPath(cup, PropPompom)
    drawLine(ShellSeam, p(50f, 50f), p(50f, 68f), 1.2f * u)
    drawLine(PropMetal, p(45f, 51f), p(55f, 51f), 2f * u, StrokeCap.Round)
    drawCircle(Band, 4.6f * u, p(59.5f, 61f))
    drawCircle(PropPompom, 2.4f * u, p(59.5f, 61f), style = Stroke(1.1f * u))
}

private fun DrawScope.drawGasMask(u: Float) {
    val p = UnitGrid(u)
    for (s in Sides) drawLine(PropRubber, p(50f + s * 26f, 42f), p(50f + s * 34f, 40f), 3f * u, StrokeCap.Round)
    drawRoundRect(PropRubber, p(23f, 34f), Size(54f * u, 33f * u), CornerRadius(15f * u))
    for (s in Sides) {
        val c = p(50f + s * 13f, 46f)
        drawCircle(PropMetal, 9.5f * u, c)
        drawCircle(PropGlint, 7.6f * u, c)
        drawRoundRect(PropRubber, c - p(2.8f, 4.6f), Size(5.6f * u, 9.2f * u), CornerRadius(2.8f * u))
        drawArc(Color.White, 200f, 50f, false, c - p(5.6f, 5.6f), Size(11.2f * u, 11.2f * u), style = Stroke(1.4f * u, cap = StrokeCap.Round))
    }
    val can = p(50f, 61.5f)
    drawCircle(PropMetal, 7f * u, can)
    drawCircle(PropRubber, 4.6f * u, can)
    for (dy in listOf(-2f, 0f, 2f)) drawLine(PropMetal, can + p(-3.2f, dy), can + p(3.2f, dy), 1f * u)
}

internal const val FACE_CROP = 0.68f
private const val CELL_CAT = 0.86f
private const val WIDE_CAT = 1.02f
private const val SQUARE_CAT = 0.73f
private const val SCALE_REST_ALPHA = 0.18f
private const val SCALE_REST_HEIGHT = 0.4f
private val WideWordMinSize = 10.sp
internal val SquareCatOverlap = 8.dp
