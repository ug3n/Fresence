package app.fresence.client.catalog

import app.fresence.client.integrations.IntegrationKeys
import app.fresence.client.integrations.KeyAnswer
import app.fresence.client.rpc.await
import app.fresence.client.rpc.fromHttp
import app.fresence.client.runtime.Logger
import app.fresence.model.ClientError
import app.fresence.model.IQAIR
import fresence.content.v1.AirQuality
import fresence.content.v1.Element
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import kotlin.math.roundToInt

const val IQAIR_NEAREST_CITY = "https://api.airvisual.com/v2/nearest_city"

private const val HTTP_OK = 200
private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_TOO_MANY = 429
private const val TENTHS = 10
private const val MAX_LAT_E1 = 900
private const val MAX_LON_E1 = 1800
private const val SUCCESS = "success"

private val json = Json { ignoreUnknownKeys = true }

// A cell of 0.1 degree in latitude and longitude, about 10 km: the only location this source ever sends or publishes.
data class AirCell(val latE1: Int, val lonE1: Int) {
    val latitude: String get() = "%.1f".format(Locale.ROOT, latE1 / TENTHS.toDouble())
    val longitude: String get() = "%.1f".format(Locale.ROOT, lonE1 / TENTHS.toDouble())

    companion object {
        fun of(latitude: Double, longitude: Double) = AirCell(
            (latitude * TENTHS).roundToInt().coerceIn(-MAX_LAT_E1, MAX_LAT_E1),
            (longitude * TENTHS).roundToInt().coerceIn(-MAX_LON_E1, MAX_LON_E1),
        )
    }
}

// IQAir nearest_city for a cell, called with the account's key through IntegrationKeys; the key is never logged.
class AirFetcher(
    private val http: OkHttpClient,
    private val version: String,
    private val log: Logger,
    private val keys: IntegrationKeys,
    private val url: String = IQAIR_NEAREST_CITY,
) {
    suspend fun fetch(cell: AirCell): Element {
        val air = keys.call(IQAIR) { key -> ask(cell, key) } ?: throw ClientError.Failed("air_unavailable")
        return Element(id = "air", air = air)
    }

    private suspend fun ask(cell: AirCell, key: String): KeyAnswer<AirQuality> {
        val target = url.toHttpUrl().newBuilder()
            .addQueryParameter("lat", cell.latitude)
            .addQueryParameter("lon", cell.longitude)
            .addQueryParameter("key", key)
            .build()
        val request = Request.Builder().url(target).header("User-Agent", "fresence/$version").build()
        val text = try {
            http.newCall(request).await().use { response ->
                when (response.code) {
                    HTTP_OK -> response.body.string()
                    HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> return KeyAnswer.Rejected
                    HTTP_TOO_MANY -> return KeyAnswer.RateLimited
                    else -> return KeyAnswer.Failed(fromHttp(response))
                }
            }
        } catch (e: IOException) {
            return KeyAnswer.Failed(ClientError.Offline)
        }
        return parse(text, cell)
    }

    private fun parse(text: String, cell: AirCell): KeyAnswer<AirQuality> {
        val answer = try {
            json.decodeFromString(NearestCity.serializer(), text)
        } catch (e: SerializationException) {
            return unreadable(e)
        } catch (e: IllegalArgumentException) {
            return unreadable(e)
        }
        val data = answer.data
        val pollution = data?.current?.pollution
        if (answer.status != SUCCESS || data == null || pollution == null) return unreadable(null)
        return KeyAnswer.Ok(AirQuality(us_aqi = pollution.aqius, main_pollutant = pollution.mainus, lat_e1 = cell.latE1, lon_e1 = cell.lonE1, city = data.city))
    }

    private fun unreadable(e: Exception?): KeyAnswer<AirQuality> {
        log.error("catalog_air_answer_unreadable", cause = e)
        return KeyAnswer.Failed(ClientError.Failed("air_answer"))
    }
}

@Serializable
private class NearestCity(val status: String = "", val data: NearestData? = null)

@Serializable
private class NearestData(val city: String = "", val current: NearestCurrent? = null)

@Serializable
private class NearestCurrent(val pollution: Pollution? = null)

@Serializable
private class Pollution(val aqius: Int = 0, val mainus: String = "")
