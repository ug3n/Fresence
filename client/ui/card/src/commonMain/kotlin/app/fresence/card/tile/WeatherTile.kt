package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.fresence.card.geometry.GridSize
import app.fresence.card.resources.Res
import app.fresence.card.resources.type_weather
import app.fresence.card.resources.weather_clear
import app.fresence.card.resources.weather_clouds
import app.fresence.card.resources.weather_drizzle
import app.fresence.card.resources.weather_fog
import app.fresence.card.resources.weather_freezing_rain
import app.fresence.card.resources.weather_getting
import app.fresence.card.resources.weather_hail
import app.fresence.card.resources.weather_mostly_clear
import app.fresence.card.resources.weather_now
import app.fresence.card.resources.weather_partly
import app.fresence.card.resources.weather_rain
import app.fresence.card.resources.weather_showers
import app.fresence.card.resources.weather_sleet
import app.fresence.card.resources.weather_snow
import app.fresence.card.resources.weather_snow_grains
import app.fresence.card.resources.weather_snow_showers
import app.fresence.card.resources.weather_sunrise
import app.fresence.card.resources.weather_sunrise_in
import app.fresence.card.resources.weather_sunset
import app.fresence.card.resources.weather_sunset_in
import app.fresence.card.resources.weather_thunder
import app.fresence.card.sky.Daylight
import app.fresence.card.sky.HourColumn
import app.fresence.card.sky.TempLayout
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.at
import app.fresence.card.sky.daylight
import app.fresence.card.sky.hourColumns
import app.fresence.card.sky.symbol
import app.fresence.card.sky.tempLayout
import app.fresence.model.WidgetState
import app.fresence.model.WidgetView
import app.fresence.protocol.SlotFallback
import app.fresence.protocol.TileCondition
import app.fresence.protocol.TileRules
import app.fresence.protocol.WidgetType
import app.fresence.uikit.LocalZone
import app.fresence.uikit.Symbol
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.now
import app.fresence.uikit.time.hourLabel
import app.fresence.uikit.time.hourMinute
import app.fresence.uikit.time.timeOfDay
import app.fresence.uikit.time.zoneAt
import fresence.content.v1.Form
import fresence.content.v1.TileShape
import fresence.content.v1.WeatherCondition
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.Instant

internal val WeatherNow.tempText: String get() = "${tempC.roundToInt()}°"

@Composable
@Suppress("ktlint:standard:max-line-length")
fun BoxWithConstraintsScope.WeatherTile(view: WidgetView, fill: Color) {
    val widget = view.widget
    val elements = (view.state as? WidgetState.Shown)?.elements
    val body = elements?.get(WEATHER_ELEMENT)?.element?.weather
    val weather = derivedAtMinute(body) { body?.at(it) }
    val utcOffsetS = elements?.get(TIME_ZONE_ELEMENT)?.element?.time_zone?.utc_offset_s
    when (widget.shownForm) {
        Form.FORM_MOON -> MoonTile(widget, now(), fill)
        Form.FORM_SUN -> SunTile(widget, weather, fill)
        Form.FORM_SKY -> SkyTile(widget, weather, utcOffsetS, skySeed(widget, elements?.get(WEATHER_ELEMENT)?.device))
        else -> TempForm(widget, weather, utcOffsetS, fill)
    }
}

internal val WeatherRule = TileRules.first { it.type == WidgetType.WEATHER }

private class TempReading(val weather: WeatherNow?) {
    val mood = weatherMood(weather)
}

@Composable
private fun TempForm(widget: Widget, weather: WeatherNow?, utcOffsetS: Int?, fill: Color) {
    Exchange(weather, { it?.faceKey }, Modifier.fillMaxSize()) { TempFace(widget, it, utcOffsetS, fill) }
}

private val WeatherNow.faceKey get() = Triple(place, weatherMood(this), hours.isNotEmpty())

@Composable
private fun TempFace(widget: Widget, weather: WeatherNow?, utcOffsetS: Int?, fill: Color) {
    val temp = heldValue(weather?.tempText) ?: unreadWeatherLabel(widget)
    val zone = remember(utcOffsetS) { utcOffsetS?.let(::zoneAt) } ?: LocalZone.current
    val ahead = weather?.hours?.isNotEmpty() == true
    val conditions = remember(weather == null, ahead) {
        if (weather == null) emptySet() else setOfNotNull(TileCondition.READING, TileCondition.AHEAD.takeIf { ahead })
    }
    val layout = remember(widget, conditions) {
        WeatherRule.layoutFor(Target(Form.FORM_TEMP, null, GridSize(widget.cols, widget.rows), widget.shownShape), conditions)
    }
    val reading = remember(weather) { TempReading(weather) }
    val formLayout = tempLayout(widget.cols, widget.rows)
    RuleLayout(layout, conditions, Pair(widget, weather), Modifier.fillMaxSize()) {
        when (formLayout) {
            TempLayout.CELL, TempLayout.WIDE, TempLayout.SQUARE -> {
                if (weather == null) {
                    EmptyTemp(reading, temp, fill, formLayout)
                } else {
                    WindowTemp(reading, temp, fill, formLayout)
                }
            }
            TempLayout.DAYLIGHT -> when (weather) {
                null -> NoDaylight(reading, temp, fill)
                else -> if (ahead) HourStrip(reading, weather, zone, fill) else WindowTemp(reading, temp, fill, TempLayout.WIDE)
            }
            TempLayout.HOURLY -> HourlyTemp(reading, temp, fill)
        }
    }
}

private fun weatherMood(weather: WeatherNow?): CompanionMood {
    if (weather == null) return CompanionMood(eyes = CompanionEyes.CLOSED)
    val condition = weather.condition
    if (condition == WeatherCondition.WEATHER_CONDITION_THUNDER) {
        return CompanionMood(eyes = CompanionEyes.SQUEEZED, mouth = CompanionMouth.WAVY, umbrella = true, bolt = true)
    }
    val cold = weather.tempC < COLD_BELOW_C
    val hot = weather.tempC >= HOT_FROM_C
    val shades = condition in Sunny && weather.tempC >= SHADES_FROM_C
    val snowy = condition in Snows
    return CompanionMood(
        mouth = when {
            cold -> CompanionMouth.WAVY
            shades && !hot || condition == WeatherCondition.WEATHER_CONDITION_PARTLY -> CompanionMouth.SMILE
            else -> CompanionMouth.FLAT
        },
        blush = cold,
        lids = condition == WeatherCondition.WEATHER_CONDITION_FOG,
        shades = shades,
        sweat = SweatTemple.takeIf { hot },
        hat = snowy,
        scarf = snowy || cold,
        shiver = cold,
        mist = condition == WeatherCondition.WEATHER_CONDITION_FOG,
        umbrella = condition in Rains,
    )
}

private val Rains = setOf(
    WeatherCondition.WEATHER_CONDITION_RAIN,
    WeatherCondition.WEATHER_CONDITION_DRIZZLE,
    WeatherCondition.WEATHER_CONDITION_SHOWERS,
    WeatherCondition.WEATHER_CONDITION_HAIL,
    WeatherCondition.WEATHER_CONDITION_SLEET,
    WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN,
)
private val Snows = setOf(
    WeatherCondition.WEATHER_CONDITION_SNOW,
    WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS,
    WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS,
)
private val Sunny = setOf(WeatherCondition.WEATHER_CONDITION_CLEAR, WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR)
private const val COLD_BELOW_C = 0.0
private const val HOT_FROM_C = 30.0
private const val SHADES_FROM_C = 20.0
private const val WIDE_CAT = 0.92f
private const val WINDOW_CROP = 0.86f
private val WideCatInset = 6.dp
private val WindowSun = Color(0xFFF2B53A)
private val WindowSnow = Color(0xFFA9C1D3)

val LocalWeatherAwaited = staticCompositionLocalOf<State<Boolean>?> { null }

@Composable
internal fun unreadWeatherLabel(widget: Widget): String {
    val name = stringResource(if (LocalWeatherAwaited.current?.value == true) Res.string.weather_getting else Res.string.type_weather)
    return widget.label.ifEmpty { name }
}

@Composable
internal fun UnreadName(text: String, modifier: Modifier = Modifier, alignment: Alignment = Alignment.TopStart) {
    Exchange(text, { it }, modifier, alignment) { shown ->
        RuleText(
            "missing",
            shown,
            style = MaterialTheme.typography.titleSmall,
            color = muted(),
            fallbacks = mapOf(SlotFallback.SHORT to stringResource(Res.string.type_weather)),
        )
    }
}

@Composable
private fun WeatherCat(reading: TempReading, fill: Color, width: Dp, modifier: Modifier = Modifier) =
    MoodCat(reading.mood, fill, width, FACE_CROP, modifier.slot("face"))

@Composable
private fun BoxWithConstraintsScope.EmptyTemp(reading: TempReading, name: String, fill: Color, layout: TempLayout) {
    when (layout) {
        TempLayout.CELL -> {
            UnreadName(name, Modifier.padding(start = inset() * 0.8f, top = inset()).align(Alignment.TopStart))
            WeatherCat(reading, fill, maxWidth * 0.66f, Modifier.align(Alignment.BottomCenter))
        }
        TempLayout.WIDE -> {
            val cat = maxHeight * WIDE_CAT
            WeatherCat(reading, fill, cat, Modifier.align(Alignment.BottomStart).padding(start = WideCatInset))
            Column(Modifier.padding(inset()).fillMaxSize().padding(start = (cat - 8.dp).coerceAtLeast(0.dp)), Arrangement.SpaceBetween, Alignment.End) {
                UnreadName(name, alignment = Alignment.TopEnd)
            }
        }
        else -> {
            val pad = inset()
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(start = pad, top = pad, end = pad), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f))
                    UnreadName(name, alignment = Alignment.TopEnd)
                }
                BoxWithConstraints(Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.BottomCenter) {
                    val width = minOf(maxWidth * 0.62f, (maxHeight + SquareCatOverlap) / FACE_CROP)
                    WeatherCat(reading, fill, width, Modifier.wrapContentHeight(Alignment.Bottom, unbounded = true))
                }
            }
        }
    }
}

private fun windowTextWidthShare(long: Boolean, wide: Boolean, centered: Boolean) = when {
    long -> 0.4f
    wide -> 0.5f
    centered -> 1f
    else -> 0.62f
}

private fun windowTextHeightShare(wide: Boolean, shaped: Boolean, cell: Boolean) = when {
    wide -> 1f
    shaped -> 0.6f
    cell -> 0.4f
    else -> 0.45f
}

private fun windowCatShare(long: Boolean, wide: Boolean, bolt: Boolean) = when {
    long -> 0.7f
    wide -> 0.82f
    bolt -> 0.5f
    else -> 0.6f
}

@Composable
private fun BoxWithConstraintsScope.WindowTemp(reading: TempReading, temp: String, fill: Color, layout: TempLayout) {
    val weather = reading.weather ?: return
    val long = layout == TempLayout.HOURLY
    val wide = layout == TempLayout.WIDE || long
    val cell = layout == TempLayout.CELL
    val shaped = LocalTileShape.current != TileShape.TILE_SHAPE_ROUNDED
    val pad = inset()
    val textWidth = maxWidth * windowTextWidthShare(long, wide, cell || shaped)
    val textHeight = maxHeight * windowTextHeightShare(wide, shaped, cell)
    val clear = if (wide) Rect(1f - textWidth / maxWidth, 0f, 1f, 1f) else Rect(0f, 0f, textWidth / maxWidth, textHeight / maxHeight)
    WindowWeather(weather, daylight(weather, now())?.isDay ?: true, clear, wide, Modifier.fillMaxSize().slot("weather"))
    val propHeight = if (reading.mood.umbrella) {
        1.5f
    } else if (reading.mood.hat) {
        1.15f
    } else {
        1f
    }
    val catShare = windowCatShare(long, wide, reading.mood.bolt)
    val catHeight = if (cell || shaped && !wide) minOf(maxHeight * 0.6f, (maxHeight - textHeight) / propHeight) else maxHeight * catShare
    val catWidth = minOf(catHeight / WINDOW_CROP, maxWidth - (if (wide) textWidth else 0.dp))
    val catAt = if (wide) {
        Alignment.BottomStart
    } else if (cell || shaped) {
        Alignment.BottomCenter
    } else {
        Alignment.BottomEnd
    }
    val catStart = if (long) {
        28.dp
    } else if (wide) {
        8.dp
    } else {
        0.dp
    }
    MoodCat(reading.mood, fill, catWidth, WINDOW_CROP, Modifier.align(catAt).padding(start = catStart, end = if (cell || shaped) 0.dp else 4.dp).slot("face"))
    val numberShare = if (long) {
        0.42f
    } else if (wide) {
        0.49f
    } else if (cell) {
        0.32f
    } else {
        0.27f
    }
    val numberSize = (maxHeight.value * numberShare).coerceAtMost(if (cell) 40f else 80f).sp
    Column(
        Modifier.align(if (wide) Alignment.TopEnd else Alignment.TopStart).width(textWidth).height(textHeight)
            .padding(start = if (wide) 0.dp else pad, top = if (shaped) pad else 8.dp, end = pad, bottom = if (wide) pad else 0.dp),
        if (wide) Arrangement.SpaceBetween else Arrangement.spacedBy(2.dp),
        if (wide) Alignment.End else Alignment.Start,
    ) {
        RuleText(
            "temp",
            temp,
            Modifier.weight(1f, fill = false),
            style = valueStyle().copy(fontSize = numberSize, fontWeight = FontWeight.Medium, letterSpacing = (-0.03).sp, lineHeight = 1.05.em),
            textAlign = if (wide) TextAlign.End else TextAlign.Start,
        )
        if (long) {
            Column(horizontalAlignment = Alignment.End) {
                weather.condition.word()?.takeIf { shows("word") }?.let {
                    RuleText("word", it, style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.Medium), textAlign = TextAlign.End)
                }
                if (shows("place")) RuleText("place", weather.place, style = MaterialTheme.typography.labelMedium, color = muted(), textAlign = TextAlign.End)
            }
        } else if (!cell && shows("place")) {
            RuleText(
                "place",
                weather.place,
                style = MaterialTheme.typography.labelMedium,
                color = muted(),
                textAlign = if (wide) TextAlign.End else TextAlign.Start,
            )
        }
    }
}

@Composable
private fun WindowWeather(weather: WeatherNow, isDay: Boolean, clear: Rect, wide: Boolean, modifier: Modifier = Modifier) {
    val ink = LocalContentColor.current
    Canvas(modifier) {
        if (weather.condition in Sunny) {
            if (isDay) {
                val cell = clear.right == 1f && !wide
                val center = when {
                    wide -> Offset(size.width * 0.08f, size.height * 0.1f)
                    else -> Offset(size.width * 0.95f, size.height * 0.08f)
                }
                drawCircle(WindowSun.copy(alpha = 0.9f), minOf(size.width, size.height) * (if (cell) 0.28f else 0.42f), center)
            }
            return@Canvas
        }
        val hole = Rect(clear.left * size.width, clear.top * size.height, clear.right * size.width, clear.bottom * size.height)
        val random = Random(11)
        val margin = 8.dp.toPx()
        when (weather.condition) {
            in Rains, WeatherCondition.WEATHER_CONDITION_THUNDER -> repeat(40) {
                val start = Offset(random.nextFloat() * size.width, random.nextFloat() * size.height)
                val length = (6f + random.nextFloat() * 6f) * density
                val end = start + Offset(-length * 0.3f, length)
                if (!hole.inflate(margin / 2).contains(start) && !hole.inflate(margin / 2).contains(end)) {
                    drawLine(ink.copy(alpha = 0.22f), start, end, 1.6f * density, StrokeCap.Round)
                }
            }
            in Snows -> repeat(36) {
                val center = Offset(random.nextFloat() * size.width, random.nextFloat() * size.height)
                val alpha = 0.6f + random.nextFloat() * 0.4f
                val radius = (1.4f + random.nextFloat() * 1.8f) * density
                if (!hole.inflate(radius + margin / 2).contains(center)) drawCircle(WindowSnow.copy(alpha = alpha), radius, center)
            }
            WeatherCondition.WEATHER_CONDITION_PARTLY, WeatherCondition.WEATHER_CONDITION_CLOUDS -> {
                val radius = minOf(size.width, size.height) * 0.09f
                val halfWidth = radius * 1.9f
                val left = if (hole.right < size.width - halfWidth * 2 - margin * 2) hole.right + margin else margin
                val top = if (left == margin && !wide) hole.bottom + margin + radius else margin + radius * 1.5f
                val center = Offset(minOf(left + halfWidth, size.width - margin - halfWidth), top)
                val cloud = Path().apply {
                    addOval(Rect(center, radius))
                    addRoundRect(RoundRect(Rect(center.x - halfWidth, center.y, center.x + halfWidth, center.y + radius), CornerRadius(radius / 2)))
                    addOval(Rect(center + Offset(radius * 1.1f, radius * 0.25f), radius * 0.75f))
                    addOval(Rect(center - Offset(radius * 1.1f, -radius * 0.35f), radius * 0.65f))
                }
                drawPath(cloud, ink.copy(alpha = 0.16f))
            }
            WeatherCondition.WEATHER_CONDITION_FOG -> repeat(3) { band ->
                val y = size.height * (0.3f + band * 0.23f)
                val crossesText = y in hole.top - margin..hole.bottom + margin
                val start = if (crossesText && !wide) hole.right + margin else margin + band * margin
                val end = (if (crossesText && wide) hole.left - margin else size.width - margin) - (2 - band) * margin * 1.5f
                if (end - start > margin * 3) drawLine(ink.copy(alpha = 0.12f), Offset(start, y), Offset(end, y), 5.dp.toPx(), StrokeCap.Round)
            }
            else -> Unit
        }
    }
}

@Composable
private fun BoxWithConstraintsScope.HourlyTemp(reading: TempReading, temp: String, fill: Color) {
    if (reading.weather != null) return WindowTemp(reading, temp, fill, TempLayout.HOURLY)
    BoxWithConstraints(Modifier.width(maxWidth / 2).fillMaxHeight()) { EmptyTemp(reading, temp, fill, TempLayout.SQUARE) }
}

@Composable
private fun BoxWithConstraintsScope.NoDaylight(reading: TempReading, name: String, fill: Color) {
    WeatherCat(reading, fill, maxHeight * WIDE_CAT, Modifier.align(Alignment.BottomEnd).padding(end = WideCatInset))
    Box(Modifier.padding(inset()).fillMaxSize(), Alignment.CenterStart) { UnreadName(name) }
}

@Composable
internal fun WeatherCondition.word(): String? = when (this) {
    WeatherCondition.WEATHER_CONDITION_CLEAR -> stringResource(Res.string.weather_clear)
    WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR -> stringResource(Res.string.weather_mostly_clear)
    WeatherCondition.WEATHER_CONDITION_PARTLY -> stringResource(Res.string.weather_partly)
    WeatherCondition.WEATHER_CONDITION_CLOUDS -> stringResource(Res.string.weather_clouds)
    WeatherCondition.WEATHER_CONDITION_FOG -> stringResource(Res.string.weather_fog)
    WeatherCondition.WEATHER_CONDITION_DRIZZLE -> stringResource(Res.string.weather_drizzle)
    WeatherCondition.WEATHER_CONDITION_RAIN -> stringResource(Res.string.weather_rain)
    WeatherCondition.WEATHER_CONDITION_SLEET -> stringResource(Res.string.weather_sleet)
    WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN -> stringResource(Res.string.weather_freezing_rain)
    WeatherCondition.WEATHER_CONDITION_SHOWERS -> stringResource(Res.string.weather_showers)
    WeatherCondition.WEATHER_CONDITION_SNOW -> stringResource(Res.string.weather_snow)
    WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS -> stringResource(Res.string.weather_snow_grains)
    WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS -> stringResource(Res.string.weather_snow_showers)
    WeatherCondition.WEATHER_CONDITION_THUNDER -> stringResource(Res.string.weather_thunder)
    WeatherCondition.WEATHER_CONDITION_HAIL -> stringResource(Res.string.weather_hail)
    else -> null
}

@Composable
internal fun nextSunText(daylight: Daylight, now: Instant): String {
    val left = hourMinute(daylight.next - now)
    return stringResource(if (daylight.isDay) Res.string.weather_sunset_in else Res.string.weather_sunrise_in, left)
}

@Composable
private fun BoxWithConstraintsScope.HourStrip(reading: TempReading, weather: WeatherNow, zone: TimeZone, fill: Color) {
    val hours = hourColumns(weather, now()).filterIsInstance<HourColumn.Forecast>().take(STRIP_HOURS)
    val catHeight = maxHeight * STRIP_CAT
    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.Bottom) {
        MoodCat(reading.mood, fill, catHeight / WINDOW_CROP, WINDOW_CROP, Modifier.padding(start = StripCatInset).slot("face"))
        Row(Modifier.fillMaxHeight().weight(1f).padding(horizontal = StripCellGap, vertical = StripEdgeGap), verticalAlignment = Alignment.CenterVertically) {
            hours.forEach { StripHour(it, zone, Modifier.weight(1f)) }
            repeat(STRIP_HOURS - hours.size) { Box(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun StripHour(hour: HourColumn.Forecast, zone: TimeZone, modifier: Modifier = Modifier) {
    val ink = LocalContentColor.current
    val time = hourLabel(hour.at, zone)
    Column(modifier, Arrangement.spacedBy(StripLineGap, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        RuleText(
            "hour",
            if (hour.isNow) stringResource(Res.string.weather_now) else time,
            style = MaterialTheme.typography.labelSmall,
            color = ink.copy(alpha = STRIP_HOUR_ALPHA),
            textAlign = TextAlign.Center,
            fallbacks = mapOf(SlotFallback.SHORT to time),
        )
        Symbol(hour.condition.symbol(hour.isDay), size = StripGlyph, tint = if (hour.condition in Sunny && hour.isDay) WindowSun else ink)
        RuleText(
            if (hour.isNow) "temp" else "forecast",
            "${hour.tempC.roundToInt()}°",
            style = valueStyle(MaterialTheme.typography.titleSmall).copy(fontWeight = if (hour.isNow) FontWeight.SemiBold else FontWeight.Medium),
            textAlign = TextAlign.Center,
        )
    }
}

private const val STRIP_HOURS = 5
private const val STRIP_CAT = 0.78f
private const val STRIP_HOUR_ALPHA = 0.6f
private val StripCatInset = 10.dp
private val StripCellGap = 6.dp
private val StripEdgeGap = 3.dp
private val StripLineGap = 2.dp
private val StripGlyph = 18.dp

@Composable
internal fun HourCell(column: HourColumn, zone: TimeZone, modifier: Modifier = Modifier) {
    val top: String
    val short: String
    val symbol: String
    val bottom: String
    when (column) {
        is HourColumn.Forecast -> {
            short = hourLabel(column.at, zone)
            top = if (column.isNow) stringResource(Res.string.weather_now) else short
            symbol = column.condition.symbol(column.isDay)
            bottom = "${column.tempC.roundToInt()}°"
        }
        is HourColumn.Sun -> {
            short = timeOfDay(column.at, zone)
            top = short
            symbol = SUN_EVENT_SYMBOL
            bottom = stringResource(if (column.rising) Res.string.weather_sunrise else Res.string.weather_sunset)
        }
    }
    Column(modifier, Arrangement.spacedBy(HourGap), Alignment.CenterHorizontally) {
        RuleText(
            "hour",
            top,
            style = MaterialTheme.typography.labelSmall,
            color = muted(),
            textAlign = TextAlign.Center,
            fallbacks = mapOf(SlotFallback.SHORT to short),
        )
        Symbol(symbol, size = HourGlyph)
        RuleText("forecast", bottom, style = MaterialTheme.typography.labelMedium, textAlign = TextAlign.Center)
    }
}

private const val SUN_EVENT_SYMBOL = "wb_twilight"
private val HourGlyph = 20.dp
private val HourGap = 3.dp

@Composable
internal fun TempText(place: String, temp: String, tempSlot: String, modifier: Modifier = Modifier, labelColor: Color = muted()) {
    Column(modifier.fillMaxSize(), Arrangement.spacedBy(2.dp, Alignment.CenterVertically), Alignment.CenterHorizontally) {
        if (place.isNotEmpty() && shows("place")) {
            RuleText("place", place, style = MaterialTheme.typography.labelMedium, color = labelColor, textAlign = TextAlign.Center)
        }
        RuleText(tempSlot, temp, style = valueStyle().copy(fontSize = ValueMaxSize), textAlign = TextAlign.Center)
    }
}
