package app.fresence.card.tile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.fresence.card.geometry.GridSize
import app.fresence.card.resources.Res
import app.fresence.card.resources.tile_missing
import app.fresence.card.resources.weather_sunrise
import app.fresence.card.resources.weather_sunset
import app.fresence.card.sky.Daylight
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.daylight
import app.fresence.protocol.SlotFallback
import app.fresence.protocol.TileCondition
import app.fresence.uikit.LocalZone
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.now
import app.fresence.uikit.time.timeOfDay
import fresence.content.v1.Form
import fresence.content.v1.TileShape
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.math.PI
import kotlin.math.cos
import kotlin.time.Instant

private const val MINUTES_IN_DAY = 24 * 60f
private const val WAVE_STEPS = 96
private const val SUN_SCALE = 1.7f
private const val ROW_WAVE_MARGIN = 0.1f
private val RestWave = SunWave(0.25f, 0.75f)
private val WaveStroke = 4.dp
private val SunHalo = 2.5.dp
private val CellDot = 3.5.dp
private val RowDot = 4.dp
private val SquareDot = 6.dp
private val CellTime = 16.sp
private val RowTime = 22.sp
private val SquareTime = 34.sp
private val RowText = 72.dp
private val LongText = 128.dp
private val CellEdge = 8.dp
private val TextGap = 8.dp

internal class SunWave(rise: Float, set: Float) {
    private val length = (set - rise).mod(1f)
    private val noon = rise + length / 2

    val horizon: Float = cos(PI * length).toFloat()

    fun height(at: Float): Float = cos(2 * PI * (at - noon)).toFloat()
}

internal data class SunSky(val rise: Float, val set: Float, val now: Float, val daylight: Daylight, val sunrise: Instant, val sunset: Instant) {
    val wave = SunWave(rise, set)
}

private fun dayFraction(at: Instant, zone: TimeZone): Float = at.toLocalDateTime(zone).let { it.hour * 60 + it.minute } / MINUTES_IN_DAY

internal fun sunSky(weather: WeatherNow?, now: Instant, zone: TimeZone): SunSky? {
    val sunrise = weather?.sunrise ?: return null
    val sunset = weather.sunset ?: return null
    val daylight = daylight(weather, now) ?: return null
    return SunSky(dayFraction(sunrise, zone), dayFraction(sunset, zone), dayFraction(now, zone), daylight, sunrise, sunset)
}

private class SunColors(val track: Color, val ground: Color, val sun: Color, val halo: Color)

@Composable
internal fun BoxWithConstraintsScope.SunTile(widget: Widget, weather: WeatherNow?, fill: Color) {
    val zone = LocalZone.current
    val sky = derivedAtMinute(weather to zone) { sunSky(weather, it, zone) }
    val conditions = if (sky == null) emptySet() else setOf(TileCondition.READING)
    val layout = remember(widget, conditions) {
        WeatherRule.layoutFor(Target(Form.FORM_SUN, null, GridSize(widget.cols, widget.rows), widget.shownShape), conditions)
    }
    val flat = flatInk()
    val colors = SunColors(flat.light, flat.soft, flat.solid, fill)
    RuleLayout(layout, conditions, Pair(widget, sky), Modifier.fillMaxSize()) {
        val edge = inset()
        val shaped = widget.shownShape != TileShape.TILE_SHAPE_ROUNDED
        val side = if (shaped) 0.dp else edge
        Box(if (shaped) Modifier.padding(edge) else Modifier) {
            when {
                widget.cols == 1 -> CellSun(sky, colors, if (shaped) 0.dp else CellEdge)
                widget.rows == 1 -> RowSun(sky, colors, side, long = widget.cols >= 4)
                else -> SquareSun(sky, colors, side, if (shaped) 0.dp else edge, marks = !shaped)
            }
        }
    }
}

@Composable
private fun CellSun(sky: SunSky?, colors: SunColors, edge: Dp) {
    Column(Modifier.fillMaxSize().padding(vertical = edge), horizontalAlignment = Alignment.CenterHorizontally) {
        Wave(sky, colors, CellDot, Modifier.fillMaxWidth().weight(1f))
        Time(sky, CellTime, Modifier.fillMaxWidth(), TextAlign.Center, fixed = true)
    }
}

@Composable
private fun RowSun(sky: SunSky?, colors: SunColors, side: Dp, long: Boolean) {
    Row(Modifier.fillMaxSize().padding(start = side), Arrangement.spacedBy(TextGap), Alignment.CenterVertically) {
        Column(Modifier.width(if (long) LongText else RowText)) {
            Time(sky, RowTime)
            if (sky != null && long) {
                Label(nextSunText(sky.daylight, now()), "until", short = event(sky))
            } else if (sky != null) {
                Label(event(sky), "event")
            }
        }
        Wave(sky, colors, RowDot, Modifier.weight(1f).fillMaxHeight(), ROW_WAVE_MARGIN)
    }
}

@Composable
private fun SquareSun(sky: SunSky?, colors: SunColors, side: Dp, vertical: Dp, marks: Boolean) {
    val zone = LocalZone.current
    Column(Modifier.fillMaxSize().padding(vertical = vertical)) {
        Column(Modifier.padding(horizontal = side)) {
            if (sky != null) Label(event(sky), "event")
            Time(sky, SquareTime, fixed = true)
        }
        Wave(sky, colors, SquareDot, Modifier.fillMaxWidth().weight(1f))
        if (sky != null && marks) {
            Row(Modifier.padding(horizontal = side)) {
                Label(timeOfDay(sky.sunrise, zone), "rise")
                Spacer(Modifier.weight(1f))
                Label(timeOfDay(sky.sunset, zone), "set")
            }
        }
    }
}

@Composable
private fun event(sky: SunSky): String = stringResource(if (sky.daylight.isDay) Res.string.weather_sunset else Res.string.weather_sunrise)

@Composable
private fun Time(sky: SunSky?, max: TextUnit, modifier: Modifier = Modifier, textAlign: TextAlign? = null, fixed: Boolean = false) {
    val text = sky?.let { timeOfDay(it.daylight.next, LocalZone.current) } ?: stringResource(Res.string.tile_missing)
    val size = if (fixed) (max.value / LocalDensity.current.fontScale.coerceAtLeast(1f)).sp else max
    val style = valueStyle(MaterialTheme.typography.displaySmall).copy(fontSize = size, lineHeight = size)
    RuleText(if (sky == null) "missing" else "time", text, modifier, style, textAlign = textAlign ?: TextAlign.Start)
}

@Composable
private fun Label(text: String, slot: String, short: String? = null) =
    RuleText(slot, text, style = MaterialTheme.typography.labelMedium, color = muted(), fallbacks = short?.let { mapOf(SlotFallback.SHORT to it) }.orEmpty())

@Composable
private fun Wave(sky: SunSky?, colors: SunColors, sun: Dp, modifier: Modifier = Modifier, margin: Float = 0f) {
    Spacer(
        modifier.slot("wave").drawWithCache {
            val wave = sky?.wave ?: RestWave
            val radius = sun.toPx() * SUN_SCALE
            val amplitude = (size.height * (1 - 2 * margin) - 2 * radius) / 2
            val middle = size.height / 2
            fun y(at: Float) = middle - wave.height(at) * amplitude
            val horizon = middle - wave.horizon * amplitude
            val path = Path().apply {
                moveTo(0f, y(0f))
                (1..WAVE_STEPS).forEach { step -> (step / WAVE_STEPS.toFloat()).let { lineTo(size.width * it, y(it)) } }
            }
            val stroke = Stroke(WaveStroke.toPx(), cap = StrokeCap.Round)
            val at = sky?.let { Offset(size.width * it.now, y(it.now)) }
            onDrawBehind {
                clipRect(top = horizon) { drawPath(path, colors.track, style = stroke) }
                clipRect(bottom = horizon) { drawPath(path, colors.ground, style = stroke) }
                if (at != null) {
                    drawCircle(colors.halo, radius + SunHalo.toPx(), at)
                    drawCircle(colors.sun, radius, at)
                }
            }
        },
    )
}
