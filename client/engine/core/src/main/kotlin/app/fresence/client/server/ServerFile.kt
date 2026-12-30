package app.fresence.client.server

import app.fresence.client.store.Stores
import app.fresence.model.ClientError
import app.fresence.model.REASON_SERVER_ADDRESS
import app.fresence.model.REASON_SERVER_INSECURE
import app.fresence.protocol.decodeUntrusted
import fresence.local.v1.ServerChoice
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

// scheme://host[:port] in the canonical form, since the server compares the origin a sign-in proof names with its own.
internal fun serverOrigin(address: String, cleartext: Boolean): String {
    val typed = address.trim()
    val url = (if ("://" in typed) typed else "https://$typed").toHttpUrlOrNull() ?: throw ClientError.Failed(REASON_SERVER_ADDRESS)
    if (!url.isHttps && !cleartext) throw ClientError.Failed(REASON_SERVER_INSECURE)
    return HttpUrl.Builder().scheme(url.scheme).host(url.host).port(url.port).build().toString().trimEnd('/')
}

internal fun Stores.serverChoice(): ServerChoice {
    val bytes = server.load() ?: return ServerChoice()
    return try {
        ServerChoice.ADAPTER.decodeUntrusted(bytes)
    } catch (e: IOException) {
        server.setAside()
        ServerChoice()
    }
}

internal fun Stores.holdsLeftAccount(): Boolean {
    val held = keys.state.value.account_id
    return held.size > 0 && held == serverChoice().left_account
}

internal fun Stores.origin(default: String): String {
    val held = keys.state.value
    return if (held.account_id.size > 0) held.server.ifEmpty { default } else serverChoice().origin.ifEmpty { default }
}
