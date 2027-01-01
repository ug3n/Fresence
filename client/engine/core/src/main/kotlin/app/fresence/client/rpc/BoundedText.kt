package app.fresence.client.rpc

import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import kotlin.time.Duration.Companion.seconds

private val FETCH_TIMEOUT = 15.seconds
private const val MAX_REDIRECTS = 5

internal class BoundedTextFailure(override val message: String, val status: Int = 0) : Exception(message)

private class Clients(http: OkHttpClient) {
    val redirected = http.newBuilder().callTimeout(FETCH_TIMEOUT).followSslRedirects(false).build()
    val unredirected = redirected.newBuilder().followRedirects(false).build()
}

/**
 * Reads the text behind an address, or fails when it is longer than `maxBytes`; only https, never falling back to http.
 * For a `taken` tile, one another account made, only public addresses are asked and no redirect leaves the host.
 */
internal class BoundedText(http: OkHttpClient, private val version: String, private val maxBytes: Int) {
    private val own = Clients(http)
    private val foreign = Clients(publicPlacesOnly(http, ::leadsInside))

    suspend fun fetch(url: String, taken: Boolean): String {
        val request = Request.Builder().url(url).header("User-Agent", "fresence/$version").build()
        if (!request.url.isHttps) throw BoundedTextFailure("only https:// is allowed")
        if (taken) return onOneHost(foreign, request.url, emptyMap())
        return own.redirected.newCall(request).await().use { it.text() }
    }

    /** As [fetch] with headers, and no redirect leaves the host of `address`. No failure quotes the address or a header. */
    suspend fun fetchOfHost(address: HttpsAddress, headers: Map<String, String>, taken: Boolean): String =
        onOneHost(if (taken) foreign else own, address.url, headers)

    private suspend fun onOneHost(clients: Clients, url: HttpUrl, headers: Map<String, String>): String {
        var next = url
        repeat(MAX_REDIRECTS + 1) {
            clients.unredirected.newCall(request(next, headers)).await().use { response ->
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
