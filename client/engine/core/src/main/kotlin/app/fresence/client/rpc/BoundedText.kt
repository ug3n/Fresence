package app.fresence.client.rpc

import okhttp3.OkHttpClient
import okhttp3.Request
import kotlin.time.Duration.Companion.seconds

private val FETCH_TIMEOUT = 15.seconds

internal class BoundedTextFailure(override val message: String) : Exception(message)

/** Reads the text behind an address, or fails when it is longer than `maxBytes`; only https, never falling back to http. */
internal class BoundedText(http: OkHttpClient, private val version: String, private val maxBytes: Int) {
    private val http = http.newBuilder().callTimeout(FETCH_TIMEOUT).followSslRedirects(false).build()

    suspend fun fetch(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", "fresence/$version").build()
        if (!request.url.isHttps) throw BoundedTextFailure("only https:// is allowed")
        return http.newCall(request).await().use { response ->
            if (!response.isSuccessful) throw BoundedTextFailure("the address answered ${response.code}")
            val source = response.body.source()
            if (source.request(maxBytes + 1L)) throw BoundedTextFailure("the answer is over ${maxBytes / 1024} KiB")
            source.readUtf8()
        }
    }
}
