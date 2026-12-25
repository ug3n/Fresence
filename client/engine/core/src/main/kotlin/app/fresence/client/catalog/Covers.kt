package app.fresence.client.catalog

import app.fresence.client.rpc.await
import app.fresence.client.runtime.CoreEnv
import app.fresence.client.runtime.backoffDelay
import app.fresence.client.runtime.catchNonCancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val KNOWN_LIMIT = 1024
private const val UNAVAILABLE_FOR_LEGAL_REASONS = 451
private const val HTTP_OK = 200
private val RetryFirst = 2.minutes
private val RetryCap = 1.hours
private val LookupTimeout = 10.seconds
private val LookupFloor = 1.seconds
private val MissingTtl = 24.hours
private val BlockedCatalogPause = 24.hours

// mqdefault is the only size that is 16:9 for every video: hqdefault and sddefault are 4:3 with black bars,
// maxresdefault is missing on older uploads.
private const val YOUTUBE_FRAME = "/mqdefault.jpg"
private val YoutubeId = Regex("^[A-Za-z0-9_-]{11}$")

data class CoverQuery(val artist: String, val title: String)

typealias CatalogFetch = suspend (endpoint: String, params: Map<String, String>) -> String

// Returns null when the catalog has no matching track and throws when it cannot be asked.
typealias CoverSearch = suspend (CatalogFetch, CoverQuery) -> String?

private class CoverEntry(
    val url: String? = null,
    val pending: Boolean = false,
    val errored: Boolean = false,
    val attempts: Int = 0,
    val at: Instant = Instant.DISTANT_PAST,
)

class CoverResolver(
    private val env: CoreEnv,
    http: OkHttpClient,
    private val searches: List<CoverSearch> = listOf(::searchYandex, ::searchItunes),
    private val floor: Duration = LookupFloor,
    private val enabled: () -> Boolean = { true },
) {
    private val fetch: CatalogFetch = { endpoint, params -> search(http, endpoint, params) }
    private val known = MutableStateFlow<Map<CoverQuery, CoverEntry>>(emptyMap())
    private val blockedUntil = MutableStateFlow<Map<Int, Instant>>(emptyMap())
    private val lastLookup = MutableStateFlow(Instant.DISTANT_PAST)

    // Never waits on the network: an unknown track starts a lookup and gets its cover on a later call.
    fun url(artist: String, title: String): String? {
        if (!enabled()) return null
        val query = CoverQuery(artist, title)
        val now = env.clock.now()
        val before = known.getAndUpdate { map ->
            val entry = map[query]
            if (!due(entry, now)) {
                map
            } else {
                val base = if (entry == null && map.size >= KNOWN_LIMIT) emptyMap() else map
                base + (query to CoverEntry(entry?.url, pending = true, entry?.errored ?: false, entry?.attempts ?: 0, entry?.at ?: Instant.DISTANT_PAST))
            }
        }[query]
        if (due(before, now)) env.scope.launch(env.dispatchers.default) { resolve(query) }
        return before?.url
    }

    val pending: Boolean get() = known.value.values.any { it.pending }

    private fun due(entry: CoverEntry?, now: Instant): Boolean = entry == null || (!entry.pending && stale(entry, now))

    private fun stale(entry: CoverEntry, now: Instant): Boolean {
        val age = now - entry.at
        return when {
            entry.url != null -> false
            entry.errored -> age > backoffAfter(entry.attempts)
            else -> age > MissingTtl
        }
    }

    private fun backoffAfter(attempts: Int): Duration = backoffDelay(attempts - 1, RetryFirst, RetryCap)

    private suspend fun resolve(query: CoverQuery) {
        var url: String? = null
        var errored = false
        for ((catalog, search) in searches.withIndex()) {
            if (blocked(catalog)) continue
            waitTurn()
            // Forgotten, not recorded as missing: turned on again, the track is looked up anew.
            if (!enabled()) return known.update { it - query }
            val outcome = catchNonCancel({ Result.failure(it) }) { withTimeoutOrNull(LookupTimeout) { Result.success(search(fetch, query)) } }
            val failure = if (outcome == null) CoverException("timeout") else outcome.exceptionOrNull()
            if (outcome != null && failure == null) url = outcome.getOrNull()
            when (failure) {
                null -> Unit
                is CoverCatalogBlocked -> if (block(catalog)) env.log.warn("catalog_cover_catalog_blocked", cause = failure)
                else -> {
                    errored = true
                    lookupFailed(failure)
                }
            }
            if (url != null) {
                errored = false
                break
            }
        }
        val at = env.clock.now()
        known.update { map ->
            val attempts = (map[query]?.attempts ?: 0) + 1
            map + (query to CoverEntry(url, pending = false, errored, attempts, at))
        }
    }

    private fun lookupFailed(failure: Throwable) {
        if (failure is IOException || failure is CoverException) {
            env.log.warn("catalog_cover_lookup_failed", cause = failure)
        } else {
            env.log.error("catalog_cover_lookup_failed", cause = failure)
        }
    }

    private suspend fun waitTurn() {
        val now = env.clock.now()
        val slot = lastLookup.updateAndGet { maxOf(it + floor, now) }
        if (slot > now) delay(slot - now)
    }

    private fun blocked(catalog: Int): Boolean = blockedUntil.value[catalog]?.let { env.clock.now() < it } == true

    private fun block(catalog: Int): Boolean {
        val now = env.clock.now()
        val before = blockedUntil.getAndUpdate { map -> if (map[catalog]?.let { now < it } == true) map else map + (catalog to now + BlockedCatalogPause) }
        return before[catalog]?.let { now < it } != true
    }
}

fun youtubeFrame(link: String): String? {
    val url = link.toHttpUrlOrNull() ?: return null
    val id = when (url.host.lowercase().removePrefix("www.")) {
        "youtube.com", "m.youtube.com" -> if (url.encodedPath == "/watch") url.queryParameter("v") else url.encodedPath.removePrefix("/shorts/")
        "youtu.be" -> url.encodedPath.removePrefix("/")
        else -> null
    }
    return id?.takeIf { YoutubeId.matches(it) }?.let { "https://i.ytimg.com/vi/$it$YOUTUBE_FRAME" }
}

private suspend fun search(http: OkHttpClient, endpoint: String, params: Map<String, String>): String {
    val url = endpoint.toHttpUrl().newBuilder().apply { params.forEach { (name, value) -> addQueryParameter(name, value) } }.build()
    return http.newCall(Request.Builder().url(url).build()).await().use { response ->
        when (response.code) {
            HTTP_OK -> response.body.string()
            UNAVAILABLE_FOR_LEGAL_REASONS -> throw CoverCatalogBlocked("${url.host}: status ${response.code}")
            else -> throw CoverException("${url.host}: status ${response.code}")
        }
    }
}

internal open class CoverException(message: String) : Exception(message)

internal class CoverCatalogBlocked(message: String) : CoverException(message)

// A player joins several artists into one string in its own way, so any one of the catalog's artists appearing in
// it as whole words counts.
internal fun CoverQuery.matches(artists: List<String>, title: String): Boolean {
    if (normalize(title) != normalize(this.title)) return false
    val have = " ${normalize(artist)} "
    return artists.any { normalize(it).let { a -> a.isNotEmpty() && " $a " in have } }
}

private fun normalize(text: String): String {
    var s = text
    s.indexOfAny(charArrayOf('(', '[')).takeIf { it > 0 }?.let { s = s.substring(0, it) }
    s.indexOf(" - ").takeIf { it > 0 }?.let { s = s.substring(0, it) }
    val words = mutableListOf<String>()
    val word = StringBuilder()
    s.lowercase().codePoints().forEach { cp ->
        if (Character.isLetter(cp) || Character.isDigit(cp)) {
            word.appendCodePoint(cp)
        } else if (word.isNotEmpty()) {
            words += word.toString()
            word.clear()
        }
    }
    if (word.isNotEmpty()) words += word.toString()
    return words.joinToString(" ")
}
