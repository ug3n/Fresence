package app.fresence.client.integrations

import app.fresence.client.rpc.await
import app.fresence.client.rpc.fromHttp
import app.fresence.model.IQAIR
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

const val IQAIR_API = "https://api.airvisual.com"

private const val IQAIR_CALLS_PER_MINUTE = 5
private const val HTTP_OK = 200
private const val HTTP_UNAUTHORIZED = 401
private const val HTTP_FORBIDDEN = 403
private const val HTTP_RATE_LIMITED = 429
private const val BODY_PEEK_BYTES = 4096L
private const val CHECK_LAT = "52.52"
private const val CHECK_LON = "13.405"

private val successStatus = Regex(""""status"\s*:\s*"success"""")
private val failMessage = Regex(""""message"\s*:\s*"([a-z_]+)"""")
private val rejectedMessages = setOf("incorrect_api_key", "api_key_expired", "forbidden", "permission_denied")
private val rateLimitedMessages = setOf("call_limit_reached", "too_many_requests")

fun interface KeyChecker {
    suspend fun check(key: String): KeyAnswer<Unit>
}

class KeyProvider(val checker: KeyChecker, val callsPerMinute: Int)

fun standardKeyProviders(http: OkHttpClient, iqairApi: String = IQAIR_API): Map<String, KeyProvider> =
    mapOf(IQAIR to KeyProvider(iqairChecker(http, iqairApi), IQAIR_CALLS_PER_MINUTE))

fun iqairChecker(http: OkHttpClient, api: String): KeyChecker = KeyChecker { key ->
    val url = api.toHttpUrl().newBuilder()
        .addPathSegments("v2/nearest_city")
        .addQueryParameter("lat", CHECK_LAT)
        .addQueryParameter("lon", CHECK_LON)
        .addQueryParameter("key", key)
        .build()
    try {
        http.newCall(Request.Builder().url(url).build()).await().use { response ->
            val body = response.peekBody(BODY_PEEK_BYTES).string()
            val message = failMessage.find(body)?.groupValues?.get(1)
            when {
                response.code == HTTP_OK && successStatus.containsMatchIn(body) -> KeyAnswer.Ok(Unit)
                message in rejectedMessages || response.code == HTTP_UNAUTHORIZED || response.code == HTTP_FORBIDDEN -> KeyAnswer.Rejected
                message in rateLimitedMessages || response.code == HTTP_RATE_LIMITED -> KeyAnswer.RateLimited
                else -> KeyAnswer.Failed(fromHttp(response))
            }
        }
    } catch (e: IOException) {
        KeyAnswer.Failed(e)
    }
}
