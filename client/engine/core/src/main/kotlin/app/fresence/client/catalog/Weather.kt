package app.fresence.client.catalog

import app.fresence.client.crypto.wireOf
import app.fresence.client.rpc.await
import app.fresence.client.rpc.fromHttp
import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.Logger
import app.fresence.model.ClientError
import app.fresence.model.PLACE_QUERY_MIN
import app.fresence.protocol.ProtocolJson
import fresence.content.v1.Element
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherDay
import fresence.content.v1.WeatherHour
import fresence.content.v1.WeatherPlace
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant

private const val HTTP_OK = 200
private const val HOURS_KEPT = 48
private const val FORECAST_DAYS = 3
private const val SECONDS_PER_DAY = 86_400L
private const val DRIZZLE_MIN_CLOUD_COVER = 60.0
private const val CLEAR_MAX_CLOUD_COVER = 12.5
private const val MOSTLY_CLEAR_MAX_CLOUD_COVER = 37.5
private const val PARTLY_MAX_CLOUD_COVER = 75.0
private const val HOURLY_VARIABLES = "temperature_2m,weather_code,precipitation,snowfall,cloud_cover,cloud_cover_low,visibility," +
    "wind_speed_10m,wind_direction_10m,wind_gusts_10m,apparent_temperature"
private const val FIRST_PRECIPITATION_CODE = 51
private const val MAX_DIRECTION_DEG = 360
private const val CLEAR_VISIBILITY_M = 10_000
private const val METERS_PER_HM = 100
private const val CLOUD_STEP_PCT = 5
private const val WATER_MM_PER_SNOW_CM = 10.0 / 7.0
private const val SLEET_MIN_SNOW_SHARE = 0.2
private const val SLEET_MAX_SNOW_SHARE = 0.8
private const val SHARE_TOLERANCE = 1e-9

class WeatherUrls(val geocode: String, val ip: List<String>, val forecast: String)

val OpenMeteo = WeatherUrls(
    geocode = "https://geocoding-api.open-meteo.com/v1/search",
    ip = listOf("https://ipwho.is/", "https://ipapi.co/json/"),
    forecast = "https://api.open-meteo.com/v1/forecast",
)

class GeoPoint(val latitude: Double, val longitude: Double)

private const val E4 = 10_000
private const val SEARCH_RESULTS = 20

// The weather element for a picked place, or for the place of this device's IP when none is picked (then the
// element carries no place name: the city of an IP is not for the room to see).
class WeatherFetcher(
    private val http: OkHttpClient,
    private val version: String,
    private val log: Logger,
    private val clock: CoreClock,
    private val urls: WeatherUrls = OpenMeteo,
) {
    suspend fun fetch(place: WeatherPlace?): Element = Element(id = "weather", weather = forecast(locate(place), place?.name.orEmpty()))

    suspend fun locate(place: WeatherPlace?): GeoPoint =
        if (place != null) GeoPoint(place.lat_e4.toDouble() / E4, place.lon_e4.toDouble() / E4) else locateByIp()

    suspend fun search(query: String, language: String): List<WeatherPlace> {
        val name = query.trim()
        if (name.length < PLACE_QUERY_MIN) return emptyList()
        val found = get(
            GeocodeResponse.serializer(),
            urls.geocode,
            "name" to name,
            "count" to SEARCH_RESULTS.toString(),
            "language" to language,
            "format" to "json",
        )
        return found.results.map {
            WeatherPlace(
                name = it.name,
                area = listOfNotNull(it.admin1?.takeIf { area -> area != it.name }, it.country).joinToString(", "),
                lat_e4 = (it.latitude * E4).roundToInt(),
                lon_e4 = (it.longitude * E4).roundToInt(),
            )
        }
    }

    private suspend fun locateByIp(): GeoPoint {
        var failure: ClientError = ClientError.Failed("weather_ip_location")
        for (url in urls.ip) {
            val ip = try {
                get(IpResponse.serializer(), url)
            } catch (e: ClientError) {
                failure = e
                continue
            }
            if (ip.error || !ip.success) {
                failure = ClientError.Failed("weather_ip_location")
                continue
            }
            return GeoPoint(ip.latitude, ip.longitude)
        }
        throw failure
    }

    private suspend fun forecast(at: GeoPoint, name: String): Weather {
        val body = get(
            ForecastResponse.serializer(),
            urls.forecast,
            "latitude" to "%.4f".format(Locale.ROOT, at.latitude),
            "longitude" to "%.4f".format(Locale.ROOT, at.longitude),
            "hourly" to HOURLY_VARIABLES,
            "daily" to "sunrise,sunset",
            "forecast_days" to FORECAST_DAYS.toString(),
            "timezone" to "auto",
            "timeformat" to "unixtime",
        )
        val hours = body.hourly.hoursFrom(clock.now())
        if (hours.isEmpty()) {
            log.error("catalog_weather_answer_unreadable", "reason" to "no_hours")
            throw ClientError.Failed("weather_answer")
        }
        return Weather(place = name, hours = hours, days = body.daily.coveredBy(hours))
    }

    private suspend fun <T> get(deserializer: DeserializationStrategy<T>, url: String, vararg query: Pair<String, String>): T {
        val target = url.toHttpUrl().newBuilder().apply { query.forEach { (key, value) -> addQueryParameter(key, value) } }.build()
        val request = Request.Builder().url(target).header("User-Agent", "fresence/$version").build()
        val text = try {
            http.newCall(request).await().use { response -> if (response.code == HTTP_OK) response.body.string() else throw fromHttp(response) }
        } catch (e: IOException) {
            throw ClientError.Offline
        }
        return try {
            json.decodeFromString(deserializer, text)
        } catch (e: SerializationException) {
            unreadable(e)
        } catch (e: IllegalArgumentException) {
            unreadable(e)
        }
    }

    private fun unreadable(e: Exception): Nothing {
        log.error("catalog_weather_answer_unreadable", cause = e)
        throw ClientError.Failed("weather_answer")
    }
}

private fun ForecastHourly.hoursFrom(now: Instant): List<WeatherHour> = time.indices.asSequence()
    .take(time.lastIndex)
    .filter { Instant.fromEpochSeconds(time[it]) + 1.hours > now }
    .mapNotNull(::hourAt)
    .take(HOURS_KEPT)
    .toList()

// Sums, gusts and the precipitation part of the weather code cover the hour before their label, so the hour that
// starts at row i reads them from the next row; the last row has no next row and is not an hour.
private fun ForecastHourly.hourAt(i: Int): WeatherHour? {
    val degrees = temp.getOrNull(i) ?: return null
    val sky = code.getOrNull(i) ?: return null
    val ahead = i + 1
    val wmo = code.getOrNull(ahead)?.takeIf { it >= FIRST_PRECIPITATION_CODE } ?: sky
    val rain = precip.getOrNull(ahead)
    val snow = snowfall.getOrNull(ahead)
    val condition = conditionOf(wmo, rain, cloudCover.getOrNull(i), snow) ?: return null
    return WeatherHour(
        at = wireOf(Instant.fromEpochSeconds(time[i])),
        temp_c = degrees.toFloat(),
        condition = condition,
        precip_mm = (rain ?: 0.0).toFloat(),
        wind_kmh = (windSpeed.getOrNull(i) ?: 0.0).roundToInt().coerceAtLeast(0),
        wind_dir_deg = (windDir.getOrNull(i) ?: 0.0).roundToInt().coerceIn(0, MAX_DIRECTION_DEG),
        snow_cm = (snow ?: 0.0).toFloat(),
        visibility_hm = visibility.getOrNull(i)?.let(::visibilityHm) ?: 0,
        gust_kmh = (gusts.getOrNull(ahead) ?: 0.0).roundToInt().coerceAtLeast(0),
        feels_c = (feelsLike.getOrNull(i) ?: degrees).roundToInt(),
        cloud_pct = cloudStep(cloudCover.getOrNull(i)),
        cloud_low_pct = cloudStep(cloudLow.getOrNull(i)),
    )
}

private fun visibilityHm(meters: Double): Int =
    if (meters >= CLEAR_VISIBILITY_M) 0 else (meters / METERS_PER_HM).toInt().coerceIn(1, CLEAR_VISIBILITY_M / METERS_PER_HM - 1)

private fun cloudStep(pct: Double?): Int = ((pct ?: 0.0) / CLOUD_STEP_PCT).roundToInt().coerceIn(0, 100 / CLOUD_STEP_PCT) * CLOUD_STEP_PCT

private fun ForecastDaily.coveredBy(hours: List<WeatherHour>): List<WeatherDay> {
    val covered = hours.map { checkNotNull(it.at).epochSecond }
    return time.indices.mapNotNull { i ->
        val start = time[i]
        val end = time.getOrNull(i + 1) ?: (start + SECONDS_PER_DAY)
        if (covered.none { it in start until end }) return@mapNotNull null
        WeatherDay(
            sunrise = sunrise.getOrNull(i)?.let { wireOf(Instant.fromEpochSeconds(it)) },
            sunset = sunset.getOrNull(i)?.let { wireOf(Instant.fromEpochSeconds(it)) },
        )
    }
}

internal fun conditionOf(code: Int, precipMm: Double?, cloudCoverPct: Double?, snowCm: Double? = null): WeatherCondition? {
    val condition = wmoCondition(code) ?: return null
    if (cloudCoverPct != null && falsePrecipitation(condition, precipMm, cloudCoverPct)) return skyOf(cloudCoverPct)
    return if (condition in Mixable && isMixed(precipMm, snowCm)) WeatherCondition.WEATHER_CONDITION_SLEET else condition
}

private val Mixable = setOf(
    WeatherCondition.WEATHER_CONDITION_DRIZZLE,
    WeatherCondition.WEATHER_CONDITION_RAIN,
    WeatherCondition.WEATHER_CONDITION_SHOWERS,
    WeatherCondition.WEATHER_CONDITION_SNOW,
    WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS,
    WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS,
)

private fun isMixed(precipMm: Double?, snowCm: Double?): Boolean {
    if (precipMm == null || snowCm == null || precipMm <= 0.0) return false
    val snowShare = snowCm * WATER_MM_PER_SNOW_CM / precipMm
    return snowShare in (SLEET_MIN_SNOW_SHARE - SHARE_TOLERANCE)..(SLEET_MAX_SNOW_SHARE + SHARE_TOLERANCE)
}

// Drizzle falls only from a solid stratus deck, so the model's drizzle under a broken sky is noise.
private fun falsePrecipitation(condition: WeatherCondition, precipMm: Double?, cloudCoverPct: Double): Boolean = when (condition) {
    WeatherCondition.WEATHER_CONDITION_DRIZZLE -> precipMm == 0.0 || cloudCoverPct < DRIZZLE_MIN_CLOUD_COVER
    WeatherCondition.WEATHER_CONDITION_RAIN, WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN, WeatherCondition.WEATHER_CONDITION_SHOWERS,
    WeatherCondition.WEATHER_CONDITION_SNOW, WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS, WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS,
    WeatherCondition.WEATHER_CONDITION_THUNDER, WeatherCondition.WEATHER_CONDITION_HAIL,
    -> precipMm == 0.0
    else -> false
}

private fun skyOf(cloudCoverPct: Double): WeatherCondition = when {
    cloudCoverPct <= CLEAR_MAX_CLOUD_COVER -> WeatherCondition.WEATHER_CONDITION_CLEAR
    cloudCoverPct <= MOSTLY_CLEAR_MAX_CLOUD_COVER -> WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR
    cloudCoverPct <= PARTLY_MAX_CLOUD_COVER -> WeatherCondition.WEATHER_CONDITION_PARTLY
    else -> WeatherCondition.WEATHER_CONDITION_CLOUDS
}

// WMO weather interpretation codes, https://open-meteo.com/en/docs#weather_variable_documentation.
private fun wmoCondition(code: Int): WeatherCondition? = when (code) {
    0 -> WeatherCondition.WEATHER_CONDITION_CLEAR
    1 -> WeatherCondition.WEATHER_CONDITION_MOSTLY_CLEAR
    2 -> WeatherCondition.WEATHER_CONDITION_PARTLY
    3 -> WeatherCondition.WEATHER_CONDITION_CLOUDS
    45, 48 -> WeatherCondition.WEATHER_CONDITION_FOG
    51, 53, 55 -> WeatherCondition.WEATHER_CONDITION_DRIZZLE
    56, 57, 66, 67 -> WeatherCondition.WEATHER_CONDITION_FREEZING_RAIN
    61, 63, 65 -> WeatherCondition.WEATHER_CONDITION_RAIN
    80, 81, 82 -> WeatherCondition.WEATHER_CONDITION_SHOWERS
    71, 73, 75 -> WeatherCondition.WEATHER_CONDITION_SNOW
    77 -> WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS
    85, 86 -> WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS
    95, 97 -> WeatherCondition.WEATHER_CONDITION_THUNDER
    96, 99 -> WeatherCondition.WEATHER_CONDITION_HAIL
    else -> null
}

private val json = ProtocolJson

@Serializable
private class GeocodeResponse(val results: List<GeocodeResult> = emptyList())

@Serializable
private class GeocodeResult(val name: String, val latitude: Double, val longitude: Double, val admin1: String? = null, val country: String? = null)

@Serializable
private class IpResponse(val latitude: Double = 0.0, val longitude: Double = 0.0, val error: Boolean = false, val success: Boolean = true)

@Serializable
private class ForecastResponse(val daily: ForecastDaily = ForecastDaily(), val hourly: ForecastHourly = ForecastHourly())

@Serializable
private class ForecastDaily(val time: List<Long> = emptyList(), val sunrise: List<Long?> = emptyList(), val sunset: List<Long?> = emptyList())

@Serializable
private class ForecastHourly(
    val time: List<Long> = emptyList(),
    @SerialName("temperature_2m") val temp: List<Double?> = emptyList(),
    @SerialName("weather_code") val code: List<Int?> = emptyList(),
    @SerialName("precipitation") val precip: List<Double?> = emptyList(),
    @SerialName("snowfall") val snowfall: List<Double?> = emptyList(),
    @SerialName("cloud_cover") val cloudCover: List<Double?> = emptyList(),
    @SerialName("cloud_cover_low") val cloudLow: List<Double?> = emptyList(),
    @SerialName("visibility") val visibility: List<Double?> = emptyList(),
    @SerialName("wind_speed_10m") val windSpeed: List<Double?> = emptyList(),
    @SerialName("wind_direction_10m") val windDir: List<Double?> = emptyList(),
    @SerialName("wind_gusts_10m") val gusts: List<Double?> = emptyList(),
    @SerialName("apparent_temperature") val feelsLike: List<Double?> = emptyList(),
)
