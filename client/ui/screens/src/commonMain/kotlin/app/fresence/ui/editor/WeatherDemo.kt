package app.fresence.ui.editor

import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GRID_COLUMNS
import app.fresence.card.geometry.cellSize
import app.fresence.card.geometry.span
import app.fresence.card.resources.tile_unrecognized
import app.fresence.card.resources.weather_clear
import app.fresence.card.resources.weather_clouds
import app.fresence.card.resources.weather_drizzle
import app.fresence.card.resources.weather_fog
import app.fresence.card.resources.weather_freezing_rain
import app.fresence.card.resources.weather_hail
import app.fresence.card.resources.weather_mostly_clear
import app.fresence.card.resources.weather_partly
import app.fresence.card.resources.weather_rain
import app.fresence.card.resources.weather_showers
import app.fresence.card.resources.weather_sleet
import app.fresence.card.resources.weather_snow
import app.fresence.card.resources.weather_snow_grains
import app.fresence.card.resources.weather_snow_showers
import app.fresence.card.resources.weather_thunder
import app.fresence.card.tile.WEATHER_ELEMENT
import app.fresence.card.tile.WidgetTile
import app.fresence.model.toWire
import app.fresence.ui.resources.Res
import app.fresence.ui.resources.demo_autumn
import app.fresence.ui.resources.demo_cloud
import app.fresence.ui.resources.demo_cloud_low
import app.fresence.ui.resources.demo_dawn
import app.fresence.ui.resources.demo_dusk
import app.fresence.ui.resources.demo_feels
import app.fresence.ui.resources.demo_gust
import app.fresence.ui.resources.demo_night
import app.fresence.ui.resources.demo_precip
import app.fresence.ui.resources.demo_snow
import app.fresence.ui.resources.demo_twilight
import app.fresence.ui.resources.demo_visibility
import app.fresence.ui.resources.demo_wind
import app.fresence.ui.resources.editor_demo_weather
import app.fresence.uikit.FresenceSheet
import app.fresence.uikit.IconButton
import app.fresence.uikit.LocalMinute
import app.fresence.uikit.LocalNow
import app.fresence.uikit.Symbol
import app.fresence.uikit.keepSheetOpenOnOverscroll
import app.fresence.uikit.rememberMinute
import fresence.content.v1.Element
import fresence.content.v1.Place
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherDay
import fresence.content.v1.WeatherHour
import kotlinx.coroutines.delay
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.Month
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toInstant
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.math.roundToInt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import app.fresence.card.resources.Res as CardRes
import fresence.content.v1.Widget as WireWidget

private enum class Daytime(val sinceSunrise: Duration, val label: StringResource?) {
    DAY(5.hours, null),
    DAWN(10.minutes, Res.string.demo_dawn),
    DUSK(DAY_LENGTH - 10.minutes, Res.string.demo_dusk),
    TWILIGHT(DAY_LENGTH + 5.minutes, Res.string.demo_twilight),
    NIGHT(DAY_LENGTH + 3.hours, Res.string.demo_night),
}

private val DAY_LENGTH = 12.hours
private val AUTUMN_DAY_LENGTH = 11.hours
private const val AUTUMN_WIND_KMH = 30.0
private const val AUTUMN_DAY_OF_OCTOBER = 15
private const val DEMO_WIND_KMH = 10.0
private const val STRONG_WIND_KMH = 45.0
private const val SNOW_WIND_KMH = 40.0
private const val PARTLY_WIND_KMH = 50.0
private const val RAIN_GUST_KMH = 80.0
private const val SNOW_GUST_KMH = 70.0
private const val DEMO_TEMP_C = 12.0
private val DEMO_STEP = 3.seconds

/** The 1-based row the demo sheet opens on and whether auto-stepping is off; only the desktop dev launcher sets it. */
data class WeatherDemoStart(val row: Int? = null, val hold: Boolean = false)

internal expect fun weatherDemoStart(): WeatherDemoStart

internal const val WEATHER_DEMO_STEPS_TAG = "weather_demo_steps"
internal const val WEATHER_DEMO_TILE_TAG = "weather_demo_tile"

private const val SNOW_FALLBACK_MM = 1.0
private const val RAIN_FALLBACK_MM = 2.0
private const val DEMO_WIND_DIR_DEG = 270

private val SnowConditions = setOf(
    WeatherCondition.WEATHER_CONDITION_SNOW,
    WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS,
    WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS,
)
private val RainConditions = setOf(
    WeatherCondition.WEATHER_CONDITION_RAIN,
    WeatherCondition.WEATHER_CONDITION_SHOWERS,
    WeatherCondition.WEATHER_CONDITION_THUNDER,
    WeatherCondition.WEATHER_CONDITION_HAIL,
)

private class DemoWeather(
    val condition: WeatherCondition,
    val daytime: Daytime = Daytime.DAY,
    val precipMm: Double? = null,
    val snowCm: Double? = null,
    val visibilityHm: Int = 0,
    val cloudPct: Int = 0,
    val cloudLowPct: Int = 0,
    val windKmh: Double = DEMO_WIND_KMH,
    val gustKmh: Double = 0.0,
    val tempC: Double = DEMO_TEMP_C,
    val feelsC: Int = 0,
    val autumn: Boolean = false,
) {
    private val dayLength = if (autumn) AUTUMN_DAY_LENGTH else DAY_LENGTH

    fun clock(now: Instant): Instant {
        if (!autumn) return now
        val time = now.toLocalDateTime(TimeZone.UTC)
        return LocalDateTime(time.year, Month.OCTOBER, AUTUMN_DAY_OF_OCTOBER, time.hour, time.minute).toInstant(TimeZone.UTC)
    }

    fun weather(now: Instant): Weather {
        val sunrise = now - daytime.sinceSunrise
        val precip = precipMm ?: when (condition) {
            in SnowConditions -> SNOW_FALLBACK_MM
            in RainConditions -> RAIN_FALLBACK_MM
            else -> 0.0
        }
        val current = WeatherHour(
            at = now.toWire(),
            temp_c = tempC.toFloat(),
            condition = condition,
            precip_mm = precip.toFloat(),
            snow_cm = (snowCm ?: 0.0).toFloat(),
            visibility_hm = visibilityHm,
            cloud_pct = cloudPct,
            cloud_low_pct = cloudLowPct,
            feels_c = feelsC,
            wind_kmh = windKmh.roundToInt(),
            gust_kmh = gustKmh.roundToInt(),
            wind_dir_deg = DEMO_WIND_DIR_DEG,
        )
        val day = WeatherDay(sunrise = sunrise.toWire(), sunset = (sunrise + dayLength).toWire())
        return Weather(place = "London", hours = listOf(current), days = listOf(day))
    }
}

private val KnownConditions = WeatherCondition.entries.filter { it != WeatherCondition.WEATHER_CONDITION_UNSPECIFIED }

private val DemoCases: List<DemoWeather> = KnownConditions.map { DemoWeather(it) } + listOf(
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, Daytime.DAWN),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, Daytime.DUSK),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, Daytime.TWILIGHT),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_PARTLY, Daytime.TWILIGHT, cloudPct = 50, cloudLowPct = 30),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, Daytime.NIGHT),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_PARTLY, Daytime.NIGHT),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_RAIN, Daytime.NIGHT),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_SNOW, Daytime.NIGHT, tempC = -8.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_DRIZZLE, precipMm = 0.1),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_DRIZZLE, precipMm = 1.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_RAIN, precipMm = 0.5),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_RAIN, precipMm = 10.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_SHOWERS, precipMm = 1.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_SHOWERS, precipMm = 10.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_SHOWERS, Daytime.DUSK, precipMm = 1.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN, precipMm = 0.3, tempC = -2.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN, precipMm = 4.0, tempC = -2.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_SLEET, precipMm = 1.0, snowCm = 0.2, tempC = 0.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_SLEET, precipMm = 1.0, snowCm = 0.5, tempC = 0.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_SLEET, precipMm = 4.0, snowCm = 1.4, tempC = 0.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_SNOW, snowCm = 0.5, tempC = -3.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_SNOW, snowCm = 1.5, tempC = -3.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_SNOW, snowCm = 6.0, tempC = -3.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS, snowCm = 1.0, tempC = -1.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, visibilityHm = 6),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, visibilityHm = 20),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, Daytime.NIGHT, visibilityHm = 6),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_FOG, visibilityHm = 3),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR, cloudPct = 20),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_PARTLY, cloudPct = 60, cloudLowPct = 30),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLOUDS, cloudPct = 80, cloudLowPct = 80),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLOUDS, cloudPct = 100, cloudLowPct = 80),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_PARTLY, Daytime.NIGHT, cloudPct = 60, cloudLowPct = 30),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, windKmh = STRONG_WIND_KMH),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_SNOW, windKmh = STRONG_WIND_KMH, tempC = -15.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_RAIN, windKmh = STRONG_WIND_KMH, gustKmh = RAIN_GUST_KMH),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_SNOW, windKmh = SNOW_WIND_KMH, gustKmh = SNOW_GUST_KMH, tempC = -15.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_PARTLY, windKmh = PARTLY_WIND_KMH, gustKmh = RAIN_GUST_KMH, cloudPct = 60, cloudLowPct = 30),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, windKmh = AUTUMN_WIND_KMH, autumn = true),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_PARTLY, windKmh = AUTUMN_WIND_KMH, gustKmh = RAIN_GUST_KMH, cloudPct = 60, cloudLowPct = 30, autumn = true),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, tempC = -20.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, tempC = 35.0),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, tempC = 28.0, feelsC = 36),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, Daytime.NIGHT, tempC = 29.0, feelsC = 34),
    DemoWeather(WeatherCondition.WEATHER_CONDITION_CLEAR, tempC = -4.0, feelsC = -17),
)

private val WeatherCondition.label: StringResource
    get() = when (this) {
        WeatherCondition.WEATHER_CONDITION_CLEAR -> CardRes.string.weather_clear
        WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR -> CardRes.string.weather_mostly_clear
        WeatherCondition.WEATHER_CONDITION_PARTLY -> CardRes.string.weather_partly
        WeatherCondition.WEATHER_CONDITION_CLOUDS -> CardRes.string.weather_clouds
        WeatherCondition.WEATHER_CONDITION_FOG -> CardRes.string.weather_fog
        WeatherCondition.WEATHER_CONDITION_DRIZZLE -> CardRes.string.weather_drizzle
        WeatherCondition.WEATHER_CONDITION_RAIN -> CardRes.string.weather_rain
        WeatherCondition.WEATHER_CONDITION_SHOWERS -> CardRes.string.weather_showers
        WeatherCondition.WEATHER_CONDITION_SNOW -> CardRes.string.weather_snow
        WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS -> CardRes.string.weather_snow_grains
        WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS -> CardRes.string.weather_snow_showers
        WeatherCondition.WEATHER_CONDITION_THUNDER -> CardRes.string.weather_thunder
        WeatherCondition.WEATHER_CONDITION_HAIL -> CardRes.string.weather_hail
        WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN -> CardRes.string.weather_freezing_rain
        WeatherCondition.WEATHER_CONDITION_SLEET -> CardRes.string.weather_sleet
        else -> CardRes.string.tile_unrecognized
    }

@Composable
private fun DemoWeather.caption(): String = listOfNotNull(
    stringResource(condition.label),
    daytime.label?.let { stringResource(it) },
    stringResource(Res.string.demo_autumn).takeIf { autumn },
    precipMm?.let { stringResource(Res.string.demo_precip, it.toString().removeSuffix(".0")) },
    snowCm?.let { stringResource(Res.string.demo_snow, it.toString().removeSuffix(".0")) },
    visibilityHm.takeIf { it > 0 }?.let { stringResource(Res.string.demo_visibility, (it / 10.0).toString()) },
    cloudPct.takeIf { it > 0 }?.let { stringResource(Res.string.demo_cloud, "$it%") },
    cloudLowPct.takeIf { it > 0 }?.let { stringResource(Res.string.demo_cloud_low, "$it%") },
    windKmh.takeIf { it != DEMO_WIND_KMH }?.let { stringResource(Res.string.demo_wind, it.toInt()) },
    gustKmh.takeIf { it > 0 }?.let { stringResource(Res.string.demo_gust, it.toInt()) },
    tempC.takeIf { it != DEMO_TEMP_C }?.let { "${it.toInt()}°" },
    feelsC.takeIf { it != 0 }?.let { stringResource(Res.string.demo_feels, it) },
).joinToString(", ")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
@Suppress("ktlint:compose:modifier-missing-check")
fun WeatherDemoSheet(widget: WireWidget, onDismiss: () -> Unit, start: WeatherDemoStart = remember { weatherDemoStart() }) {
    var index by remember { mutableIntStateOf(start.row?.minus(1)?.mod(DemoCases.size) ?: 0) }
    fun step(by: Int) {
        index = (index + by).mod(DemoCases.size)
    }
    LaunchedEffect(index) {
        if (start.hold) return@LaunchedEffect
        delay(DEMO_STEP)
        step(1)
    }
    val case = DemoCases[index]
    FresenceSheet(onDismiss, padding = PaddingValues(bottom = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Text(stringResource(Res.string.editor_demo_weather), style = MaterialTheme.typography.headlineSmall)
        BoxWithConstraints(
            Modifier.weight(1f, fill = false).keepSheetOpenOnOverscroll().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp),
            contentAlignment = Alignment.Center,
        ) {
            val cell = cellSize(maxWidth)
            val ticker = LocalNow.current
            val clock = remember(case, ticker) { derivedStateOf { case.clock(ticker.value) } }
            val now = clock.value
            val place = widget.place ?: Place()
            val view = previewTile(widget, sampleElements(now).withElement(Element(id = WEATHER_ELEMENT, weather = case.weather(now)), now), now)
            CompositionLocalProvider(LocalNow provides clock, LocalMinute provides rememberMinute(clock)) {
                WidgetTile(
                    view,
                    null,
                    null,
                    dimmed = false,
                    Modifier.testTag(WEATHER_DEMO_TILE_TAG).size(span(place.cols.coerceIn(1, GRID_COLUMNS), cell), span(place.rows, cell)),
                )
            }
        }
        Row(Modifier.testTag(WEATHER_DEMO_STEPS_TAG).fillMaxWidth().padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = { step(-1) }, shapes = IconButtonDefaults.shapes()) { Symbol("chevron_left") }
            Text(
                "${index + 1}/${DemoCases.size}  ${case.caption()}",
                style = MaterialTheme.typography.labelLarge,
                textAlign = TextAlign.Center,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = { step(1) }, shapes = IconButtonDefaults.shapes()) { Symbol("chevron_right") }
        }
    }
}
