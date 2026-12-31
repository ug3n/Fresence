package app.fresence.client.rpc

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.net.URLEncoder

/** An https address, read once: the host that is checked is the host the request goes to. */
internal class HttpsAddress private constructor(val url: HttpUrl) {
    val hostPort: String get() = if (url.port == HttpUrl.defaultPort(url.scheme)) url.host else "${url.host}:${url.port}"

    val namesUser: Boolean get() = url.username.isNotEmpty() || url.password.isNotEmpty()

    override fun toString() = url.toString()

    companion object {
        fun of(text: String): HttpsAddress? = text.toHttpUrlOrNull()?.takeIf { it.isHttps }?.let(::HttpsAddress)
    }
}

internal fun formEncoded(text: String): String = URLEncoder.encode(text, "UTF-8")
