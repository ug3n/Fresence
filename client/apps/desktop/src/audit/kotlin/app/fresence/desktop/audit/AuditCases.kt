package app.fresence.desktop.audit

import app.fresence.card.tile.AIR_ELEMENT
import app.fresence.card.tile.FLIGHT_ELEMENT
import app.fresence.card.tile.LiveValues
import app.fresence.card.tile.RefreshedBy
import app.fresence.casejson.sectionContent
import app.fresence.model.FlightPhase
import app.fresence.model.FlightView
import app.fresence.model.ResolvedElement
import app.fresence.model.toDuration
import app.fresence.model.toInstant
import app.fresence.model.toWire
import fresence.content.v1.Element
import fresence.content.v1.RecentTrack
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherDay
import fresence.content.v1.WeatherHour
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val SNOW_FALLBACK_MM = 1.0
private const val RAIN_FALLBACK_MM = 2.0
private val Epoch = Instant.fromEpochSeconds(0)

internal data class AuditSnapshot(
    val name: String,
    val now: Instant,
    val labels: Map<String, String>,
    val elements: Map<String, ResolvedElement>,
    val live: LiveValues = LiveValues(),
    val photoFile: String? = null,
    val clipFile: String? = null,
)

internal fun AuditSnapshot.with(added: Map<String, Element>) = copy(elements = elements + added.mapValues { resolved(it.value) })

internal fun AuditSnapshot.without(vararg ids: String) = copy(elements = elements - ids.toSet())

internal fun weatherAt(
    now: Instant,
    place: String,
    tempC: Double,
    condition: WeatherCondition,
    precipMm: Double? = null,
    windKmh: Double? = null,
    windDirDeg: Double? = null,
    hours: List<WeatherHour> = emptyList(),
    sunrise: Instant? = null,
    sunset: Instant? = null,
): Weather {
    val precip = precipMm ?: when (condition) {
        WeatherCondition.WEATHER_CONDITION_SNOW, WeatherCondition.WEATHER_CONDITION_SNOW_SHOWERS,
        WeatherCondition.WEATHER_CONDITION_SNOW_GRAINS,
        -> SNOW_FALLBACK_MM
        WeatherCondition.WEATHER_CONDITION_RAIN, WeatherCondition.WEATHER_CONDITION_SHOWERS,
        WeatherCondition.WEATHER_CONDITION_THUNDER, WeatherCondition.WEATHER_CONDITION_HAIL,
        -> RAIN_FALLBACK_MM
        else -> 0.0
    }
    val current = WeatherHour(
        at = now.toWire(),
        temp_c = tempC.toFloat(),
        condition = condition,
        precip_mm = precip.toFloat(),
        wind_kmh = (windKmh ?: 0.0).roundToInt(),
        wind_dir_deg = (windDirDeg ?: 0.0).roundToInt(),
    )
    val day = if (sunrise != null && sunset != null) listOf(WeatherDay(sunrise = sunrise.toWire(), sunset = sunset.toWire())) else emptyList()
    return Weather(place = place, hours = listOf(current) + hours, days = day)
}

internal fun recentOf(title: String, artist: String, endedAt: Instant, artUrl: String = "") =
    RecentTrack(title = title, artist = artist, art_url = artUrl, ended_at = endedAt.toWire())

internal fun auditSnapshot(json: JsonObject, name: String): AuditSnapshot {
    val now = Instant.parse(json.getValue("now").jsonPrimitive.content)
    val content = sectionContent(json.getValue("state").jsonObject)
    val refreshed = content.elements.firstNotNullOfOrNull { it.refreshed }
    val elements = content.elements.filter { it.refreshed == null }.associate { element ->
        val observedAt = element.observed_at?.toInstant()
        val validFor = element.valid_for?.toDuration()
        val stale = observedAt != null && validFor != null && observedAt + validFor < now
        element.id to if (observedAt != null) resolved(element, observedAt, stale = stale) else resolved(element)
    }
    val flights = json["flight"]?.jsonObject?.let { mapOf(FLIGHT_ELEMENT to it.toFlightView()) }.orEmpty()
    return AuditSnapshot(
        name = name,
        now = now,
        labels = json["labels"]?.jsonObject?.mapValues { it.value.jsonPrimitive.content }.orEmpty(),
        elements = elements,
        live = LiveValues(
            refreshed = refreshed?.let { mapOf(AIR_ELEMENT to RefreshedBy(it.owner_account.utf8(), it.fetched_at?.toInstant() ?: Epoch)) }.orEmpty(),
            flights = flights,
        ),
    )
}

private fun JsonObject.str(key: String) = this[key]?.jsonPrimitive?.contentOrNull

private fun JsonObject.double(key: String) = this[key]?.jsonPrimitive?.doubleOrNull

private fun JsonObject.instant(key: String) = str(key)?.let(Instant::parse)

private fun JsonObject.toFlightView() = FlightView(
    phase = when (str("phase")) {
        "in_air" -> FlightPhase.InAir
        "landing" -> FlightPhase.Landing
        "landed" -> FlightPhase.Landed
        "lost_signal" -> FlightPhase.LostSignal
        else -> FlightPhase.Scheduled
    },
    eta = double("eta_s")?.seconds,
    lastSeen = instant("last_seen"),
    progress = (double("progress") ?: 0.0).toFloat(),
)
