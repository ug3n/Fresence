package app.fresence.client.rpc

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.time.Duration.Companion.seconds

private val FETCH_TIMEOUT = 15.seconds
private const val MAX_REDIRECTS = 5

internal class BoundedTextFailure(override val message: String, val status: Int = 0) : Exception(message)

/** Reads the text behind an address, or fails when it is longer than `maxBytes`; only https at public addresses, never falling back to http. */
internal class BoundedText(http: OkHttpClient, private val version: String, private val maxBytes: Int) {
    private val http = publicPlacesOnly(http, ::leadsInside).newBuilder().callTimeout(FETCH_TIMEOUT).followSslRedirects(false).build()
    private val unredirected = this.http.newBuilder().followRedirects(false).build()

    suspend fun fetch(url: String): String {
        val request = Request.Builder().url(url).header("User-Agent", "fresence/$version").build()
        if (!request.url.isHttps) throw BoundedTextFailure("only https:// is allowed")
        return http.newCall(request).await().use { it.text() }
    }

    /** As [fetch] with headers, and no redirect leaves the host of `address`. No failure quotes the address or a header. */
    suspend fun fetchOfHost(address: HttpsAddress, headers: Map<String, String>): String {
        val url = address.url
        var next = url
        repeat(MAX_REDIRECTS + 1) {
            unredirected.newCall(request(next, headers)).await().use { response ->
                if (!response.isRedirect) return response.text()
                next = response.header("Location")?.let(next::resolve)
                    ?.takeIf { it.isHttps && it.host == url.host && it.port == url.port }
                    ?: throw BoundedTextFailure("the address redirects to another host")
            }
        }
        throw BoundedTextFailure("the address redirects too often")
    }

    private fun request(url: HttpUrl, headers: Map<String, String>): Request = try {
        val request = Request.Builder().url(url).header("User-Agent", "fresence/$version")
        headers.forEach { (name, value) ->
            if (name.equals("Host", ignoreCase = true)) throw BoundedTextFailure("a Host header is not allowed")
            request.header(name, value)
        }
        request.build()
    } catch (_: IllegalArgumentException) {
        throw BoundedTextFailure("a header has a character it may not have")
    }

    private fun Response.text(): String {
        if (!isSuccessful) throw BoundedTextFailure("the address answered $code", code)
        val source = body.source()
        if (source.request(maxBytes + 1L)) throw BoundedTextFailure("the answer is over ${maxBytes / 1024} KiB")
        return source.readUtf8()
    }
}
