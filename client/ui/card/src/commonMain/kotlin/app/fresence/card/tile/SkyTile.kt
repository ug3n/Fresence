package app.fresence.card.tile

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraintsScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.unit.toSize
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.GridSize
import app.fresence.card.geometry.SpanLayout
import app.fresence.card.geometry.spanLayout
import app.fresence.card.motion.LocalEntering
import app.fresence.card.motion.LocalTileValue
import app.fresence.card.motion.ON_SCREEN_FRACTION
import app.fresence.card.motion.ShownTimeEffect
import app.fresence.card.motion.rememberScreenPresence
import app.fresence.card.resources.Res
import app.fresence.card.resources.weather_from
import app.fresence.card.resources.weather_until
import app.fresence.card.sky.HourColumn
import app.fresence.card.sky.LocalCloudSprites
import app.fresence.card.sky.SkyColors
import app.fresence.card.sky.SkyContent
import app.fresence.card.sky.SkyLayers
import app.fresence.card.sky.SkyPainter
import app.fresence.card.sky.SkyReveal
import app.fresence.card.sky.SkyScene
import app.fresence.card.sky.SkyTravel
import app.fresence.card.sky.SunnyConditions
import app.fresence.card.sky.WEATHER_TEXT_FRACTION
import app.fresence.card.sky.WeatherNow
import app.fresence.card.sky.at
import app.fresence.card.sky.cloudStepPct
import app.fresence.card.sky.drawUnreadTone
import app.fresence.card.sky.hourColumns
import app.fresence.card.sky.rememberSkyClock
import app.fresence.card.sky.rememberSkyColors
import app.fresence.card.sky.skyArea
import app.fresence.model.DeviceId
import app.fresence.protocol.SlotFallback
import app.fresence.protocol.TileCondition
import app.fresence.uikit.LocalZone
import app.fresence.uikit.derivedAtMinute
import app.fresence.uikit.minute
import app.fresence.uikit.time.timeOfDay
import app.fresence.uikit.time.zoneAt
import fresence.content.v1.Form
import fresence.content.v1.TileShape
import fresence.content.v1.WeatherCondition
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

data class SkyChange(val condition: WeatherCondition, val at: Instant, val ends: Boolean)

private val ForecastHorizon = 12.hours
private const val SKY_HOLD_MS = 10_000L

@Suppress("ktlint:standard:max-line-length")
private val Precipitation = setOf(
    WeatherCondition.WEATHER_CONDITION_DRIZZLE, WeatherCondition.WEATHER_CONDITION_RAIN, WeatherCondition.WEATHER_CONDITION_SHOWERS, WeatherCondition.WEATHER_CONDITION_SNOW, WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS,
    WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS, WeatherCondition.WEATHER_CONDITION_THUNDER, WeatherCondition.WEATHER_CONDITION_HAIL,
    WeatherCondition.WEATHER_CONDITION_SLEET, WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN,
)

internal fun skyChange(weather: WeatherNow, now: Instant): SkyChange? {
    val falling = weather.condition in Precipitation

    @Suppress("ktlint:standard:max-line-length")
    val next = weather.hours.firstOrNull {
        it.at > now && it.at <= now + ForecastHorizon && it.condition != WeatherCondition.WEATHER_CONDITION_UNSPECIFIED &&
            (it.condition in Precipitation) != falling
    } ?: return null
    return if (falling) SkyChange(weather.condition, next.at, ends = true) else SkyChange(next.condition, next.at, ends = false)
}

private const val SIDE_CHANGE_SHARE = 0.55f
private const val LONG_TEXT_SHARE = 0.72f
private const val SIDE_PLACE_SHARE = 0.62f
private val ColumnGap = 12.dp
private val TallValueMaxSize = 64.sp
private val LongValueMaxSize = 48.sp

@Composable
internal fun BoxWithConstraintsScope.SkyTile(widget: Widget, weather: WeatherNow?, utcOffsetS: Int?, seed: Int) {
    Layers(weather, { it?.skyKey }, Modifier.matchParentSize()) { shown ->
        if (shown == null) UnreadSky(widget, seed, presence) else SkyFace(widget, shown, utcOffsetS, seed, presence)
    }
}

private val WeatherNow.skyKey get() = Triple(place, condition, hours.isNotEmpty())

@Composable
@Suppress("ktlint:standard:max-line-length")
internal fun WeatherSky(
    weather: WeatherNow?,
    wide: Boolean,
    modifier: Modifier = Modifier,
    textShare: Float = WEATHER_TEXT_FRACTION,
    groundHeight: Dp = 0.dp,
    seed: Int = 0,
    reveal: SkyReveal = remember { SkyReveal() },
) {
    val sprites = LocalCloudSprites.current
    val minute = minute()
    val painterOf = { of: WeatherNow?, now: Instant -> SkyPainter(SkyScene(of, now), wide, textShare, sprites.leaves, seed) }
    val admitted = rememberAdmitted(weather, { it }, SKY_HOLD_MS) {
        reveal.size.minDimension <= 0f || painterOf(it, minute.value).cloudsBaked(sprites, reveal.size)
    }
    val painter = remember(admitted, wide, textShare, minute, sprites, seed) { derivedStateOf { painterOf(admitted, minute.value) } }
    val scene = derivedAtMinute(admitted) { at -> SkyLayers(SkyScene(admitted, at)) }
    val colors = rememberSkyColors(scene.warmth)
    val presence = rememberScreenPresence(ON_SCREEN_FRACTION)
    val clock = rememberSkyClock { presence.visible }
    val travel = remember { SkyTravel() }
    val sky = skyArea(groundHeight)
    val arrived = LocalTileValue.current
    val entering = LocalEntering.current
    val ready by remember(admitted, painter, sprites, scene.showsClouds) {
        derivedStateOf { !scene.showsClouds || reveal.size.minDimension > 0f && painter.value.cloudsBaked(sprites, reveal.size) }
    }
    ShownTimeEffect(ready) {
        if (ready) reveal.fadeIn()
    }
    val unread = remember { mutableStateOf<Pair<SkyPainter, SkyColors>?>(null) }
    SideEffect { if (unread.value == null) unread.value = painter.value to colors }
    Box(modifier.fillMaxSize().clipToBounds().then(presence.tracker).graphicsLayer { alpha = arrived() }) {
        Canvas(Modifier.fillMaxSize().graphicsLayer { alpha = 1f - reveal.value }) {
            val (tone, toneColors) = unread.value ?: return@Canvas
            if (reveal.value < 1f) drawUnreadTone(tone, toneColors)
        }
        Box(Modifier.fillMaxSize().graphicsLayer { alpha = reveal.value }) {
            Box(sky.onSizeChanged { reveal.measured(it.toSize(), entering) { ready } })
            Dissolve(admitted, { SkyScene(it, minute.value).look() }, Modifier.fillMaxSize()) { shown ->
                val face = remember(shown, wide, textShare, minute, sprites, seed) { derivedStateOf { painterOf(shown, minute.value) } }
                SkyContent(shown, { face.value }, groundHeight, { clock.value }) { travel.at(clock.value, painter.value.scene) }
            }
        }
    }
}

private fun SkyScene.look(): List<Any?> = listOf(
    condition, isDay, cloudStepPct(cloudPct), cloudLowPct, showsSun, showsClouds, intensity, haze, snowShare, windKmph, windTilt,
    gusts?.ratio, showsRainbow, hazeLevel, frostLevel, showsDust, showsLeaves, warmth, twilight, dayProgress, nightProgress,
)

@Composable
private fun BoxWithConstraintsScope.UnreadSky(widget: Widget, seed: Int, presence: () -> Float) {
    val layout = remember(widget) {
        WeatherRule.layoutFor(Target(Form.FORM_SKY, null, GridSize(widget.cols, widget.rows), widget.shownShape), emptySet())
    }
    val name = unreadWeatherLabel(widget)
    val align = when {
        widget.shownShape != TileShape.TILE_SHAPE_ROUNDED -> Alignment.Center
        widget.cols == 1 -> Alignment.BottomCenter
        widget.rows == 1 -> Alignment.CenterStart
        else -> Alignment.BottomStart
    }
    val arrived = LocalTileValue.current
    WeatherSky(null, wide = widget.cols > 1, seed = seed)
    RuleLayout(layout, emptySet(), Pair(widget, name), Modifier.fillMaxSize().graphicsLayer { alpha = arrived() * presence() }) {
        Box(Modifier.fillMaxSize().padding(inset()), align) { UnreadName(name, alignment = align) }
    }
}

@Composable
private fun BoxWithConstraintsScope.SkyFace(widget: Widget, weather: WeatherNow, utcOffsetS: Int?, seed: Int, presence: () -> Float) {
    val temp = heldValue(weather.tempText)
    val place = weather.place
    val zone = remember(utcOffsetS) { utcOffsetS?.let(::zoneAt) } ?: LocalZone.current
    val change = derivedAtMinute(weather) { now -> skyChange(weather, now) }
    val cols = widget.cols
    val described = weather.condition.word()?.let { word -> Modifier.semantics { contentDescription = word } } ?: Modifier
    val hours = derivedAtMinute(weather) { now ->
        weather.takeUnless { it.hours.isEmpty() }?.let { hourColumns(it, now).drop(1).takeUnless(List<HourColumn>::isEmpty) }
    }
    val conditions = remember(hours != null) {
        setOfNotNull(TileCondition.READING, TileCondition.AHEAD.takeIf { hours != null })
    }
    val layout = remember(widget, conditions) {
        WeatherRule.layoutFor(Target(Form.FORM_SKY, null, GridSize(cols, widget.rows), widget.shownShape), conditions)
    }
    val reveal = remember { SkyReveal() }
    val arrived = LocalTileValue.current
    val texts: @Composable (@Composable BoxWithConstraintsScope.() -> Unit) -> Unit = { content ->
        val fade = Modifier.fillMaxSize().graphicsLayer { alpha = reveal.value * arrived() * presence() }
        RuleLayout(layout, conditions, Triple(widget, weather, hours), fade, content)
    }
    SkyBody(widget, weather, hours, change, zone, temp, place, seed, reveal, described, texts)
}

@Composable
@Suppress("ktlint:compose:content-slot-reused", "ktlint:standard:max-line-length")
private fun BoxWithConstraintsScope.SkyBody(
    widget: Widget,
    weather: WeatherNow,
    hours: List<HourColumn>?,
    change: SkyChange?,
    zone: TimeZone,
    temp: String,
    place: String,
    seed: Int,
    reveal: SkyReveal,
    modifier: Modifier = Modifier,
    texts: @Composable (@Composable BoxWithConstraintsScope.() -> Unit) -> Unit,
) {
    val pad = Modifier.padding(inset())
    val cols = widget.cols
    when (spanLayout(cols, widget.rows)) {
        SpanLayout.CELL -> {
            WeatherSky(weather, wide = false, modifier, seed = seed, reveal = reveal)
            texts { TempText(place, temp, "temp", pad, labelColor = LocalContentColor.current) }
        }
        SpanLayout.WIDE -> {
            WeatherSky(weather, wide = true, modifier, textShare = SIDE_PLACE_SHARE, seed = seed, reveal = reveal)
            texts { SideSky(place, temp, pad) }
        }
        SpanLayout.SQUARE -> when {
            cols >= GRID_COLUMNS -> ForecastSky(place, temp, weather, hours, change, zone, inset(), seed, reveal, modifier, texts)
            widget.shownShape != TileShape.TILE_SHAPE_ROUNDED -> {
                WeatherSky(weather, wide = false, modifier, seed = seed, reveal = reveal)
                texts { TempText(place, temp, "temp", pad, labelColor = LocalContentColor.current) }
            }
            else -> {
                WeatherSky(weather, wide = true, modifier, textShare = SIDE_CHANGE_SHARE, seed = seed, reveal = reveal)
                texts { TallSky(place, temp, besideSun = weather.condition in SunnyConditions, pad) }
            }
        }
        SpanLayout.LONG -> {
            WeatherSky(weather, wide = true, modifier, textShare = LONG_TEXT_SHARE, seed = seed, reveal = reveal)
            texts { LongSky(place, temp, weather.condition, change, zone, pad) }
        }
    }
}

@Composable
private fun PlaceText(place: String, modifier: Modifier = Modifier) {
    if (place.isEmpty() || !shows("place")) return
    Box(modifier) { RuleText("place", place, style = MaterialTheme.typography.labelMedium, color = LocalContentColor.current) }
}

@Composable
private fun SkyTemp(temp: String, max: TextUnit, modifier: Modifier = Modifier, weight: FontWeight = FontWeight.Medium) =
    Box(modifier) { RuleText("temp", temp, style = valueStyle().copy(fontSize = max, fontWeight = weight)) }

@Composable
private fun shortChange(change: SkyChange, zone: TimeZone): String =
    stringResource(if (change.ends) Res.string.weather_until else Res.string.weather_from, timeOfDay(change.at, zone))

@Composable
private fun longChange(change: SkyChange, zone: TimeZone): String = listOfNotNull(change.condition.word(), shortChange(change, zone)).joinToString(" ")

@Composable
private fun SideSky(place: String, temp: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize(), Arrangement.spacedBy(2.dp, Alignment.CenterVertically)) {
        PlaceText(place, Modifier.fillMaxWidth(SIDE_PLACE_SHARE))
        SkyTemp(temp, ValueMaxSize)
    }
}

@Composable
private fun TallSky(place: String, temp: String, besideSun: Boolean, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxSize(), Arrangement.spacedBy(2.dp)) {
        val value = if (besideSun) Modifier.fillMaxWidth(SIDE_CHANGE_SHARE) else Modifier.fillMaxWidth()
        SkyTemp(temp, if (besideSun) ValueMaxSize else TallValueMaxSize, value.weight(1f))
        PlaceText(place, Modifier.fillMaxWidth())
    }
}

@Composable
@Suppress("ktlint:standard:max-line-length")
private fun LongSky(place: String, temp: String, condition: WeatherCondition, change: SkyChange?, zone: TimeZone, modifier: Modifier = Modifier) {
    val word = condition.word()
    val changeText = change?.let { if (it.ends) shortChange(it, zone) else longChange(it, zone) }
    Column(modifier.fillMaxHeight()) {
        PlaceText(place, Modifier.fillMaxWidth(LONG_TEXT_SHARE))
        Row(Modifier.weight(1f).fillMaxWidth(), Arrangement.spacedBy(ColumnGap)) {
            SkyTemp(temp, LongValueMaxSize, weight = FontWeight.Light)
            if (word != null && shows("word")) {
                Column(Modifier.weight(1f).fillMaxHeight(), Arrangement.Bottom, Alignment.End) {
                    val unbroken = word.replace(' ', '\u00a0')
                    RuleText(
                        "word",
                        changeText?.let { "$unbroken\n${it.replace(' ', '\u00a0')}" } ?: unbroken,
                        style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                        color = muted(),
                        textAlign = TextAlign.End,
                        fallbacks = mapOf(SlotFallback.SHORT to unbroken),
                    )
                }
            }
        }
    }
}

@Composable
@Suppress("ktlint:compose:modifier-naming", "ktlint:standard:max-line-length")
private fun ForecastSky(
    place: String,
    temp: String,
    weather: WeatherNow,
    hours: List<HourColumn>?,
    change: SkyChange?,
    zone: TimeZone,
    inset: Dp,
    seed: Int,
    reveal: SkyReveal,
    described: Modifier = Modifier,
    texts: @Composable (@Composable BoxWithConstraintsScope.() -> Unit) -> Unit,
) {
    var strip by remember { mutableStateOf(0.dp) }
    val density = LocalDensity.current
    WeatherSky(weather, wide = true, described, textShare = LONG_TEXT_SHARE, groundHeight = if (hours != null) strip else 0.dp, seed = seed, reveal = reveal)
    texts {
        Column(Modifier.fillMaxSize()) {
            LongSky(
                place,
                temp,
                weather.condition,
                change,
                zone,
                Modifier.weight(1f).padding(
                    start = inset,
                    top = inset,
                    end = inset,
                    bottom = if (hours ==
                        null
                    ) {
                        inset
                    } else {
                        0.dp
                    },
                ),
            )
            if (hours != null) {
                Row(Modifier.fillMaxWidth().onSizeChanged { strip = with(density) { it.height.toDp() } }.padding(horizontal = inset, vertical = StripGap)) {
                    hours.forEach { HourCell(it, zone, Modifier.weight(1f)) }
                }
            }
        }
    }
}

private val StripGap = 6.dp

internal fun skySeed(widget: Widget, device: DeviceId?): Int = listOf(widget.place?.col, widget.place?.row, device).hashCode()
