package app.fresence.client.catalog

import app.fresence.client.rpc.await
import app.fresence.client.rpc.fromHttp
import app.fresence.client.runtime.CoreClock
import app.fresence.client.runtime.Logger
import app.fresence.model.ClientError
import fresence.content.v1.Element
import fresence.content.v1.Flight
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

const val ADSB_FI_CALLSIGN = "https://opendata.adsb.fi/api/v2/callsign"

private const val HTTP_OK = 200
private const val FEET_TO_M = 0.3048
private const val KNOTS_TO_KMH = 1.852
private const val GROUND = "ground"
private val MIN_GAP = 1.seconds
private val MAX_POSITION_AGE = 5.minutes
private val CALLSIGN = Regex("[A-Z0-9]{3,8}")

private val json = Json { ignoreUnknownKeys = true }

// adsb.fi open data by callsign, keyless. A device sends at most one request a second; the next one waits its turn.
class AdsbFetcher(
    private val http: OkHttpClient,
    private val version: String,
    private val log: Logger,
    private val clock: CoreClock,
    private val url: String = ADSB_FI_CALLSIGN,
) {
    private val nextFree = MutableStateFlow(Instant.DISTANT_PAST)

    // Null when no aircraft with this callsign has a recent position.
    suspend fun fetch(callsign: String): Element? {
        val wanted = callsign.trim().uppercase()
        if (!CALLSIGN.matches(wanted)) throw ClientError.Failed("flight_callsign")
        paced()
        val target = url.toHttpUrl().newBuilder().addPathSegment(wanted).build()
        val request = Request.Builder().url(target).header("User-Agent", "fresence/$version").build()
        val text = try {
            http.newCall(request).await().use { response -> if (response.code == HTTP_OK) response.body.string() else throw fromHttp(response) }
        } catch (e: IOException) {
            throw ClientError.Offline
        }
        val answer = try {
            json.decodeFromString(AdsbAnswer.serializer(), text)
        } catch (e: SerializationException) {
            throw unreadable(e)
        } catch (e: IllegalArgumentException) {
            throw unreadable(e)
        }
        val seen = answer.ac.filter { it.matches(wanted) }.minByOrNull { it.seenPos ?: 0.0 } ?: return null
        return Element(id = "flight", flight = seen.toFlight(wanted))
    }

    private suspend fun paced() {
        val now = clock.now()
        val turn = nextFree.getAndUpdate { maxOf(now, it) + MIN_GAP }
        if (turn > now) delay(turn - now)
    }

    private fun unreadable(e: Exception): ClientError {
        log.error("catalog_flight_answer_unreadable", cause = e)
        return ClientError.Failed("flight_answer")
    }
}

private fun Aircraft.matches(callsign: String): Boolean = flight?.trim().equals(callsign, ignoreCase = true) && lat != null && lon != null && altBaro != null &&
    (seenPos ?: 0.0).seconds <= MAX_POSITION_AGE

private fun Aircraft.toFlight(callsign: String): Flight {
    val ground = altBaro?.content == GROUND
    return Flight(
        callsign = callsign,
        lat_deg = (lat ?: 0.0).toFloat(),
        lon_deg = (lon ?: 0.0).toFloat(),
        altitude_m = if (ground) 0f else ((altBaro?.content?.toDoubleOrNull() ?: 0.0) * FEET_TO_M).toFloat(),
        ground_speed_kmh = ((gs ?: 0.0) * KNOTS_TO_KMH).toFloat(),
        track_deg = (track ?: 0.0).toFloat(),
        on_ground = ground,
    )
}

@Serializable
private class AdsbAnswer(val ac: List<Aircraft> = emptyList())

@Serializable
private class Aircraft(
    val flight: String? = null,
    val lat: Double? = null,
    val lon: Double? = null,
    @SerialName("alt_baro") val altBaro: JsonPrimitive? = null,
    val gs: Double? = null,
    val track: Double? = null,
    @SerialName("seen_pos") val seenPos: Double? = null,
)
