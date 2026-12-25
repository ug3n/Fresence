package app.fresence.desktop.snapshot

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.unit.dp
import app.fresence.card.geometry.GridKind
import app.fresence.card.grid.CardGrid
import app.fresence.card.tile.LiveValues
import app.fresence.card.tile.RefreshedBy
import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import app.fresence.model.WidgetView
import app.fresence.model.resolveCard
import app.fresence.model.toWire
import app.fresence.ui.onboarding.sample.Sample
import app.fresence.uikit.LocalNow
import app.fresence.uikit.LocalZone
import app.fresence.uikit.assertTextsLaidOut
import app.fresence.uikit.theme.fallbackColorScheme
import fresence.content.v1.AirQuality
import fresence.content.v1.AirTile
import fresence.content.v1.Card
import fresence.content.v1.ClockTile
import fresence.content.v1.Date
import fresence.content.v1.Device
import fresence.content.v1.DeviceKind
import fresence.content.v1.Element
import fresence.content.v1.ElementRef
import fresence.content.v1.Flight
import fresence.content.v1.FlightTile
import fresence.content.v1.Form
import fresence.content.v1.Layout
import fresence.content.v1.OnMissing
import fresence.content.v1.Place
import fresence.content.v1.TileShape
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherDay
import fresence.content.v1.WeatherHour
import fresence.content.v1.WeatherTile
import fresence.content.v1.Widget
import kotlinx.datetime.TimeZone
import kotlinx.datetime.number
import kotlinx.datetime.toLocalDateTime
import org.junit.Rule
import kotlin.test.Test
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import fresence.content.v1.TimeZone as TimeZoneElement

@OptIn(ExperimentalTestApi::class)
class LiveTileSnapshotTest {
    @get:Rule
    val rule = SnapshotRule()

    private class Air(val aqi: Int, val city: String, val age: Duration, val by: String? = null)

    private class Sky(
        val condition: WeatherCondition,
        val tempC: Float,
        val place: String = "London",
        val visibilityHm: Int = 0,
        val cloudPct: Int = 0,
        val cloudLowPct: Int = 0,
        val feelsC: Int = 0,
        val windKmh: Int = 0,
        val gustKmh: Int = 0,
        val sunsetIn: Duration? = null,
        val dayLength: Duration = 12.hours,
    ) {
        val precipMm: Float = when (condition) {
            WeatherCondition.WEATHER_CONDITION_DRIZZLE -> 0.3f
            WeatherCondition.WEATHER_CONDITION_RAIN, WeatherCondition.WEATHER_CONDITION_SHOWERS -> 4f
            WeatherCondition.WEATHER_CONDITION_THUNDER, WeatherCondition.WEATHER_CONDITION_HAIL -> 10f
            WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN -> 1f
            WeatherCondition.WEATHER_CONDITION_SLEET -> 1.5f
            else -> 0f
        }
        val snowCm: Float = when (condition) {
            WeatherCondition.WEATHER_CONDITION_SNOW -> 1.5f
            WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS -> 1f
            WeatherCondition.WEATHER_CONDITION_SLEET -> 0.52f
            else -> 0f
        }
    }

    private class Leg(val phase: FlightPhase, val eta: Duration?, val seen: Duration?, val progress: Float, val flight: Flight?)

    @Test
    @Snapshot("air-quality-tile#air-tile/unhealthy-air")
    fun airCategoriesDark() = airSheet(dark = true, Categories)

    @Test
    @Snapshot("air-quality-tile#air-tile/unhealthy-air")
    fun airCategoriesLight() = airSheet(dark = false, Categories)

    @Test
    @Snapshot("air-quality-tile#air-tile")
    fun airStale() = airSheet(
        dark = true,
        listOf(Air(42, "Berlin", 7.hours), Air(42, "Berlin", 7.hours, by = "Alice"), Air(42, "Berlin", 40.minutes, by = "Alice")),
    )

    @Test
    @Snapshot("air-quality-tile#air-tile")
    fun airEmptyLight() = airSheet(dark = false, listOf(null))

    @Test
    @Snapshot("air-quality-tile#air-tile")
    fun airEmptyDark() = airSheet(dark = true, listOf(null))

    @Test
    @Snapshot("flight-tile#flight-phases/cruise")
    fun flightPhasesDark() = flightSheet(dark = true)

    @Test
    @Snapshot("flight-tile#flight-phases/cruise")
    fun flightPhasesLight() = flightSheet(dark = false)

    @Test
    @Snapshot("flight-tile#flight-phases/cruise")
    fun flightPhasesNamedDark() = flightSheet(dark = true, named = true)

    @Test
    @Snapshot("public-sources#weather-as-a-forecast")
    fun weatherMildLight() = weatherSheet(dark = false, MildSkies)

    @Test
    @Snapshot("public-sources#weather-as-a-forecast")
    fun weatherMildDark() = weatherSheet(dark = true, MildSkies)

    @Test
    @Snapshot("public-sources#weather-as-a-forecast")
    fun weatherExtremesLight() = weatherSheet(dark = false, ExtremeSkies)

    @Test
    @Snapshot("public-sources#weather-as-a-forecast")
    fun weatherExtremesDark() = weatherSheet(dark = true, ExtremeSkies)

    @Test
    @Snapshot("public-sources#location-follows-the-present-device")
    fun clockLight() = clockSheet(dark = false)

    @Test
    @Snapshot("public-sources#location-follows-the-present-device")
    fun clockDark() = clockSheet(dark = true)

    private fun clockSheet(dark: Boolean) = rule.scene(360, 640 * Zones.size + 24, 2f) {
        sheet(dark, Zones.flatMap { zone -> ClockPlaces.map { clockGrid(zone, it) } })
        assertTextsLaidOut()
        with(rule) { snapshot() }
    }

    private fun clockGrid(offsetS: Int?, places: List<Pair<Place, Form>>): Pair<List<WidgetView>, LiveValues> {
        val element = offsetS?.let {
            Element(id = TIME_ZONE, time_zone = TimeZoneElement(utc_offset_s = it), observed_at = rule.now.toWire(), valid_for = 1.hours.toWire())
        }
        val tile = ClockTile(ref = ElementRef(element = TIME_ZONE))
        val widgets = places.map { (place, form) -> Widget(clock = tile, forms = listOf(form), on_missing = OnMissing.ON_MISSING_DIM, place = place) }
        return resolve(widgets, listOfNotNull(element)) to LiveValues()
    }

    @Test
    @Snapshot("public-sources#weather-as-a-forecast")
    fun sunLight() = sunSheet(dark = false)

    @Test
    @Snapshot("public-sources#weather-as-a-forecast")
    fun sunDark() = sunSheet(dark = true)

    private fun airSheet(dark: Boolean, cases: List<Air?>) = rule.scene(360, 172 * cases.size + 24, 2f) {
        val grids = cases.map { airGrid(it, AirPlaces) }
        sheet(dark, grids)
        assertTextsLaidOut()
        with(rule) { snapshot() }
    }

    private fun flightSheet(dark: Boolean, named: Boolean = false) = rule.scene(360, 266 * Legs.size + 24, 2f) {
        val grids = Legs.map { flightGrid(it, FlightPlaces, named) }
        sheet(dark, grids)
        assertTextsLaidOut()
        with(rule) { snapshot() }
    }

    private fun androidx.compose.ui.test.ComposeUiTest.sheet(dark: Boolean, grids: List<Pair<List<WidgetView>, LiveValues>>) {
        val scheme = fallbackColorScheme(dark)
        setContent {
            rule.Frame(scheme) {
                Column(Modifier.fillMaxSize().background(scheme.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    grids.forEach { (views, live) -> CardGrid(views, GridKind.DETAIL, null, null, liveValues = live) }
                }
            }
        }
        waitForIdle()
    }

    private fun airGrid(air: Air?, places: List<Place>): Pair<List<WidgetView>, LiveValues> {
        val element = air?.let {
            Element(
                id = AIR,
                air = AirQuality(us_aqi = it.aqi, main_pollutant = "p2", city = it.city),
                observed_at = (rule.now - it.age).toWire(),
                valid_for = 6.hours.toWire(),
            )
        }
        val widgets = places.map { Widget(air = AirTile(ref = ElementRef(element = AIR)), on_missing = OnMissing.ON_MISSING_DIM, place = it) }
        val live = LiveValues(refreshed = air?.by?.let { mapOf(AIR to RefreshedBy(it, rule.now - air.age)) }.orEmpty())
        return resolve(widgets, listOfNotNull(element)) to live
    }

    @Test
    @Snapshot("public-sources#weather-as-a-forecast")
    fun weatherSkyDryLight() = skySheet(dark = false, DrySkies, night = false)

    @Test
    @Snapshot("public-sources#weather-as-a-forecast")
    fun weatherSkyDryDark() = skySheet(dark = true, DrySkies, night = false)

    @Test
    @Snapshot("public-sources#weather-as-a-forecast")
    fun weatherSkyWetLight() = skySheet(dark = false, WetSkies, night = false)

    @Test
    @Snapshot("public-sources#weather-as-a-forecast")
    fun weatherSkyWetDark() = skySheet(dark = true, WetSkies, night = false)

    @Test
    @Snapshot("public-sources#weather-as-a-forecast")
    fun weatherSkyNightLight() = skySheet(dark = false, NightSkies, night = true)

    @Test
    @Snapshot("public-sources#weather-as-a-forecast")
    fun weatherSkyNightDark() = skySheet(dark = true, NightSkies, night = true)

    private fun skySheet(dark: Boolean, cases: List<Sky>, night: Boolean) = rule.scene(360, SKY_SHEET_ROW_DP * cases.size + 24, 2f) {
        sheet(dark, cases.map { weatherGrid(it, SkyPlaces, Form.FORM_SKY, night) })
        assertTextsLaidOut()
        with(rule) { snapshot() }
    }

    private fun weatherSheet(dark: Boolean, cases: List<Sky?>) = rule.scene(360, 348 * cases.size + 24, 2f) {
        val grids = cases.map { weatherGrid(it, WeatherPlaces) }
        sheet(dark, grids)
        assertTextsLaidOut()
        with(rule) { snapshot() }
    }

    private fun weatherGrid(sky: Sky?, places: List<Place>, form: Form = Form.FORM_TEMP, night: Boolean = false): Pair<List<WidgetView>, LiveValues> {
        val hours = sky?.let {
            listOf(0, -1, -1, -2, -2, -3).mapIndexed { index, drift ->
                val later = if (index < 3 || sky.condition !in Wet) sky.condition else WeatherCondition.WEATHER_CONDITION_CLOUDS
                val precip = if (later == sky.condition) sky.precipMm else 0f
                val snow = if (later == sky.condition) sky.snowCm else 0f
                WeatherHour(
                    at = (rule.now + index.hours).toWire(), temp_c = sky.tempC + drift, condition = later,
                    precip_mm = precip, snow_cm = snow, visibility_hm = sky.visibilityHm,
                    cloud_pct = sky.cloudPct, cloud_low_pct = sky.cloudLowPct,
                    feels_c = if (sky.feelsC == 0) 0 else sky.feelsC + drift,
                    wind_kmh = sky.windKmh, wind_dir_deg = if (sky.windKmh > 0) WIND_FROM_WEST_DEG else 0, gust_kmh = sky.gustKmh,
                )
            }
        }
        val sunrise = when {
            night -> rule.now + 7.hours
            sky?.sunsetIn != null -> rule.now + sky.sunsetIn - sky.dayLength
            else -> rule.now - 6.hours
        }
        val day = WeatherDay(sunrise = sunrise.toWire(), sunset = (sunrise + (sky?.dayLength ?: 12.hours)).toWire())
        val element = sky?.let {
            val weather = Weather(place = it.place, hours = hours.orEmpty(), days = listOf(day))
            Element(id = WEATHER, weather = weather, observed_at = rule.now.toWire(), valid_for = 48.hours.toWire())
        }
        val tile = WeatherTile(ref = ElementRef(element = WEATHER))
        val widgets = places.map { Widget(weather = tile, forms = listOf(form), on_missing = OnMissing.ON_MISSING_DIM, place = it) }
        return resolve(widgets, listOfNotNull(element)) to LiveValues()
    }

    private fun sunSheet(dark: Boolean) = rule.scene(360, 530 * SunTimes.size + 24, 2f) {
        val scheme = fallbackColorScheme(dark)
        val day = WeatherDay(sunrise = (SunDate + 6.hours + 42.minutes).toWire(), sunset = (SunDate + 17.hours + 15.minutes).toWire())
        val hour = WeatherHour(at = SunDate.toWire(), temp_c = 12f, condition = WeatherCondition.WEATHER_CONDITION_CLEAR)
        val weather = Weather(place = "London", hours = listOf(hour), days = listOf(day))
        val element = Element(id = WEATHER, weather = weather, observed_at = rule.now.toWire(), valid_for = 48.hours.toWire())
        val grids = SunTimes.flatMap { at -> SunPlaces.map { at to resolve(sunWidgets(it), listOfNotNull(element.takeIf { at != null })) } }
        setContent {
            rule.Frame(scheme) {
                Column(Modifier.fillMaxSize().background(scheme.surface).padding(12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    grids.forEach { (at, views) ->
                        CompositionLocalProvider(LocalNow provides remember { mutableStateOf(at ?: rule.now) }, LocalZone provides TimeZone.UTC) {
                            CardGrid(views, GridKind.DETAIL, null, null)
                        }
                    }
                }
            }
        }
        waitForIdle()
        assertTextsLaidOut()
        with(rule) { snapshot() }
    }

    private fun sunWidgets(places: List<Pair<Place, TileShape>>): List<Widget> {
        val tile = WeatherTile(ref = ElementRef(element = WEATHER))
        return places.map { (place, shape) ->
            Widget(weather = tile, forms = listOf(Form.FORM_SUN), shape = shape, on_missing = OnMissing.ON_MISSING_DIM, place = place)
        }
    }

    private fun flightGrid(leg: Leg, places: List<Place>, named: Boolean): Pair<List<WidgetView>, LiveValues> {
        val today = rule.now.toLocalDateTime(TimeZone.UTC).date
        val tile = FlightTile(
            ref = ElementRef(element = FLIGHT),
            flight_number = "SU1234",
            callsign = "AFL1234",
            date = Date(year = today.year, month = today.month.number, day = today.day),
            origin = if (named) "Saint Petersburg" else "SVO",
            destination = if (named) "Moscow Sheremetyevo" else "LED",
        )
        val seenAt = rule.now - (leg.seen ?: Duration.ZERO)
        val element = leg.flight?.let { Element(id = FLIGHT, flight = it, observed_at = seenAt.toWire(), valid_for = 30.minutes.toWire()) }
        val widgets = places.map { Widget(flight = tile, place = it) }
        val view = FlightView(leg.phase, leg.eta, leg.seen?.let { rule.now - it }, leg.progress)
        return resolve(widgets, listOfNotNull(element)) to LiveValues(flights = mapOf(FLIGHT to view))
    }

    private fun resolve(widgets: List<Widget>, elements: List<Element>): List<WidgetView> {
        val card = Card(devices = listOf(Device(device_id = Sample.desktop.bytes, kind = DeviceKind.DEVICE_KIND_PHONE)), layout = Layout(detail = widgets))
        val byId = elements.associateBy { app.fresence.model.ElementId(it.id) }
        return resolveCard(card, setOf(Sample.desktop), mapOf(Sample.desktop to byId), rule.now).detail
    }

    private companion object {
        const val AIR = "air"
        const val FLIGHT = "flight"
        const val WEATHER = "weather"
        const val TIME_ZONE = "time_zone"
        val ClockPlaces = listOf(
            listOf(
                Place(col = 0, row = 0, cols = 2, rows = 2) to Form.FORM_CLOCK,
                Place(col = 2, row = 0, cols = 1, rows = 1) to Form.FORM_CLOCK,
                Place(col = 3, row = 0, cols = 1, rows = 1) to Form.FORM_FACE,
                Place(col = 2, row = 1, cols = 2, rows = 1) to Form.FORM_CLOCK,
                Place(col = 0, row = 2, cols = 2, rows = 2) to Form.FORM_FACE,
            ),
            listOf(Place(col = 0, row = 0, cols = 4, rows = 2) to Form.FORM_CLOCK, Place(col = 0, row = 2, cols = 4, rows = 1) to Form.FORM_CLOCK),
        )
        val Zones = listOf(6 * 3600, 0, -(10 * 3600 + 30 * 60), null)
        val WeatherPlaces = listOf(
            Place(col = 0, row = 0, cols = 2, rows = 2),
            Place(col = 2, row = 0, cols = 1, rows = 1),
            Place(col = 2, row = 1, cols = 2, rows = 1),
            Place(col = 0, row = 2, cols = 4, rows = 2),
        )
        val SunDate = Instant.parse("2026-09-30T00:00:00Z")
        val SunTimes = listOf(SunDate + 14.hours + 30.minutes, SunDate + 21.hours + 10.minutes, null)
        val SunPlaces = listOf(
            listOf(
                Place(col = 0, row = 0, cols = 2, rows = 2) to TileShape.TILE_SHAPE_ROUNDED,
                Place(col = 2, row = 0, cols = 1, rows = 1) to TileShape.TILE_SHAPE_ROUNDED,
                Place(col = 3, row = 0, cols = 1, rows = 1) to TileShape.TILE_SHAPE_COOKIE,
                Place(col = 2, row = 1, cols = 2, rows = 1) to TileShape.TILE_SHAPE_ROUNDED,
                Place(col = 0, row = 2, cols = 3, rows = 1) to TileShape.TILE_SHAPE_ROUNDED,
                Place(col = 0, row = 3, cols = 4, rows = 1) to TileShape.TILE_SHAPE_ROUNDED,
            ),
            listOf(
                Place(col = 0, row = 0, cols = 2, rows = 2) to TileShape.TILE_SHAPE_CLOVER,
                Place(col = 2, row = 0, cols = 2, rows = 2) to TileShape.TILE_SHAPE_COOKIE,
            ),
        )
        val Wet = setOf(WeatherCondition.WEATHER_CONDITION_RAIN, WeatherCondition.WEATHER_CONDITION_THUNDER, WeatherCondition.WEATHER_CONDITION_SNOW)
        val MildSkies = listOf(
            Sky(WeatherCondition.WEATHER_CONDITION_CLEAR, 22f),
            Sky(WeatherCondition.WEATHER_CONDITION_PARTLY, 12f),
            Sky(WeatherCondition.WEATHER_CONDITION_FOG, 6f),
            Sky(WeatherCondition.WEATHER_CONDITION_RAIN, 9f),
        )
        val SkyPlaces = listOf(
            Place(col = 0, row = 0, cols = 2, rows = 2),
            Place(col = 2, row = 0, cols = 2, rows = 1),
            Place(col = 2, row = 1, cols = 2, rows = 1),
            Place(col = 0, row = 2, cols = 4, rows = 1),
        )
        const val SKY_SHEET_ROW_DP = 264
        const val WIND_FROM_WEST_DEG = 270
        val DrySkies = listOf(
            Sky(WeatherCondition.WEATHER_CONDITION_CLEAR, 22f),
            Sky(WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR, 19f, visibilityHm = 60, cloudPct = 20),
            Sky(WeatherCondition.WEATHER_CONDITION_PARTLY, 12f, cloudPct = 60, cloudLowPct = 30),
            Sky(WeatherCondition.WEATHER_CONDITION_CLOUDS, 14f, visibilityHm = 25, cloudPct = 100, cloudLowPct = 80),
            Sky(WeatherCondition.WEATHER_CONDITION_FOG, 6f, visibilityHm = 3),
            Sky(WeatherCondition.WEATHER_CONDITION_CLEAR, 28f, feelsC = 36),
            Sky(WeatherCondition.WEATHER_CONDITION_CLEAR, -4f, feelsC = -17),
            Sky(WeatherCondition.WEATHER_CONDITION_PARTLY, 12f, cloudPct = 60, cloudLowPct = 30, windKmh = 50, gustKmh = 80),
            Sky(WeatherCondition.WEATHER_CONDITION_CLEAR, 16f, sunsetIn = Duration.ZERO),
            Sky(WeatherCondition.WEATHER_CONDITION_PARTLY, 14f, cloudPct = 50, cloudLowPct = 30, sunsetIn = (-5).minutes),
            Sky(WeatherCondition.WEATHER_CONDITION_CLEAR, 11f, windKmh = 30, dayLength = 11.hours),
        )
        val WetSkies = listOf(
            Sky(WeatherCondition.WEATHER_CONDITION_DRIZZLE, 11f),
            Sky(WeatherCondition.WEATHER_CONDITION_RAIN, 9f),
            Sky(WeatherCondition.WEATHER_CONDITION_SHOWERS, 13f),
            Sky(WeatherCondition.WEATHER_CONDITION_THUNDER, 18f),
            Sky(WeatherCondition.WEATHER_CONDITION_HAIL, 8f),
            Sky(WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN, -2f),
            Sky(WeatherCondition.WEATHER_CONDITION_SLEET, 0f),
            Sky(WeatherCondition.WEATHER_CONDITION_SNOW, -3f),
            Sky(WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS, -1f),
            Sky(WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS, -4f),
            Sky(WeatherCondition.WEATHER_CONDITION_RAIN, 9f, windKmh = 45, gustKmh = 80),
            Sky(WeatherCondition.WEATHER_CONDITION_SNOW, -3f, windKmh = 40, gustKmh = 70),
        )
        val NightSkies = listOf(
            Sky(WeatherCondition.WEATHER_CONDITION_CLEAR, 9f),
            Sky(WeatherCondition.WEATHER_CONDITION_PARTLY, 10f, visibilityHm = 20, cloudPct = 60, cloudLowPct = 30),
            Sky(WeatherCondition.WEATHER_CONDITION_FOG, 5f, visibilityHm = 3),
            Sky(WeatherCondition.WEATHER_CONDITION_CLEAR, 29f, feelsC = 34),
            Sky(WeatherCondition.WEATHER_CONDITION_RAIN, 8f),
            Sky(WeatherCondition.WEATHER_CONDITION_THUNDER, 16f),
            Sky(WeatherCondition.WEATHER_CONDITION_SNOW, -3f),
        )
        val ExtremeSkies = listOf(
            Sky(WeatherCondition.WEATHER_CONDITION_SNOW, -3f),
            Sky(WeatherCondition.WEATHER_CONDITION_THUNDER, 18f),
            Sky(WeatherCondition.WEATHER_CONDITION_CLEAR, 34f),
            Sky(WeatherCondition.WEATHER_CONDITION_CLEAR, -15f),
            null,
        )
        val AirPlaces = listOf(
            Place(col = 0, row = 0, cols = 2, rows = 2),
            Place(col = 2, row = 0, cols = 1, rows = 1),
            Place(col = 2, row = 1, cols = 2, rows = 1),
        )
        val FlightPlaces = listOf(
            Place(col = 0, row = 0, cols = 2, rows = 2),
            Place(col = 2, row = 0, cols = 2, rows = 1),
            Place(col = 0, row = 2, cols = 4, rows = 1),
        )
        val Categories = listOf(
            Air(42, "Berlin", 8.minutes),
            Air(75, "London", 15.minutes),
            Air(125, "Paris", 10.minutes),
            Air(160, "Moscow", 12.minutes),
            Air(260, "Delhi", 5.minutes),
            Air(350, "Lahore", 6.minutes),
        )
        private val Cruise = Flight(callsign = "AFL1234", lat_deg = 57.9f, lon_deg = 33.6f, altitude_m = 10_970f, ground_speed_kmh = 790f, track_deg = 320f)
        val Legs = listOf(
            Leg(FlightPhase.Scheduled, null, null, 0f, null),
            Leg(FlightPhase.InAir, 90.minutes, 10.minutes, 0.45f, Cruise),
            Leg(FlightPhase.Landing, 6.minutes, 1.minutes, 0.94f, Cruise.copy(altitude_m = 1_800f, ground_speed_kmh = 320f)),
            Leg(FlightPhase.Landed, null, 12.minutes, 1f, Cruise.copy(altitude_m = 0f, ground_speed_kmh = 20f, on_ground = true)),
            Leg(FlightPhase.LostSignal, 2.hours, 40.minutes, 0.5f, Cruise),
        )
    }
}
