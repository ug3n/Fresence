package app.fresence.desktop.steam

import app.fresence.client.runtime.Logger
import app.fresence.client.runtime.backoffDelay
import app.fresence.client.store.AtomicFile
import app.fresence.protocol.Rfc3339
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import java.io.IOException
import java.nio.file.Path
import kotlin.coroutines.cancellation.CancellationException
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val ART_VERSION = 1
private val STORE_TIMEOUT = 10.seconds
private val STORE_FLOOR = 2.seconds
private val MISSING_RECHECK = 30.days
private val RetryFirst = 2.minutes
private val RetryCap = 1.hours
private const val STORE_ENDPOINT = "https://store.steampowered.com/api/appdetails"

@Serializable
internal enum class StoreAnswer {
    @SerialName("")
    NONE,

    @SerialName("ok")
    OK,

    @SerialName("missing")
    MISSING,

    @SerialName("error")
    ERROR,
}

// The cache file format is shared with the Go collector, which wrote the same directory.
@Serializable
internal data class SteamArtRecord(
    @SerialName("v") val version: Int,
    @SerialName("appid") val appId: Int,
    @SerialName("name") val name: String = "",
    @SerialName("type") val type: String = "",
    @SerialName("header_url") val headerUrl: String = "",
    @SerialName("cover_url") val coverUrl: String = "",
    @SerialName("hero_url") val heroUrl: String = "",
    @SerialName("logo_url") val logoUrl: String = "",
    @SerialName("store") val store: StoreAnswer,
    @SerialName("attempts") val attempts: Int = 0,
    @SerialName("resolved_at") @Serializable(with = Rfc3339::class) val resolvedAt: Instant,
)

@Serializable
internal data class SteamStoreApp(
    @SerialName("type") val type: String = "",
    @SerialName("name") val name: String = "",
    @SerialName("header_image") val headerImage: String = "",
)

@Serializable
private class SteamStoreEntry(val success: Boolean = false, val data: SteamStoreApp = SteamStoreApp())

private val steamJson = Json { ignoreUnknownKeys = true }

/** Returns null for an app the store does not have and throws when the answer cannot be read. */
internal fun decodeSteamStore(body: String, appId: Int): SteamStoreApp? {
    val entries = steamJson.decodeFromString<Map<String, SteamStoreEntry>?>(body) ?: return null
    return entries[appId.toString()]?.takeIf { it.success }?.data
}

internal suspend fun fetchSteamStore(http: HttpClient, appId: Int): SteamStoreApp? {
    val resp = http.get(STORE_ENDPOINT) {
        parameter("appids", appId)
        // advisory: the endpoint still returns the full description
        parameter("filters", "basic")
        parameter("l", "english")
    }
    if (resp.status != HttpStatusCode.OK) throw IOException("appdetails: status ${resp.status.value}")
    return decodeSteamStore(resp.bodyAsText(), appId)
}

internal fun stale(art: SteamArtRecord, now: Instant): Boolean {
    val age = now - art.resolvedAt
    return when (art.store) {
        StoreAnswer.OK -> false
        StoreAnswer.MISSING -> age > MISSING_RECHECK
        StoreAnswer.NONE, StoreAnswer.ERROR -> age > backoffDelay(art.attempts - 1, RetryFirst, RetryCap)
    }
}

internal class SteamArt(
    private val steamRoot: Path,
    private val dir: Path,
    private val scope: CoroutineScope,
    private val log: Logger,
    private val fetch: suspend (appId: Int) -> SteamStoreApp?,
    private val clock: Clock = Clock.System,
    floor: Duration = STORE_FLOOR,
) {
    private val known = mutableMapOf<Int, SteamArtRecord>()
    private val pending = mutableSetOf<Int>()
    private val pacer = RequestPacer(floor, clock)

    /** Never waits on the store or reads appinfo.vdf: a stale record starts a lookup that lands on a later call. */
    fun lookup(appId: Int): SteamArtRecord {
        val (art, start) = synchronized(this) {
            var art = known[appId] ?: read(appId) ?: SteamArtRecord(ART_VERSION, appId, store = StoreAnswer.NONE, resolvedAt = Instant.DISTANT_PAST)
            val start = appId !in pending && stale(art, clock.now())
            if (start) {
                pending += appId
                art = art.copy(attempts = art.attempts + 1, resolvedAt = clock.now())
            }
            known[appId] = art
            art to start
        }
        if (start) {
            write(art)
            scope.launch { askStore(appId) }
        }
        return art
    }

    internal val busy: Boolean get() = synchronized(this) { pending.isNotEmpty() }

    private suspend fun askStore(appId: Int) {
        try {
            var art = synchronized(this) { known[appId] } ?: return
            readOrNull(steamRoot.resolve("appcache").resolve("appinfo.vdf"))?.let { appInfoArt(it, appId) }?.let { local ->
                art = art.copy(headerUrl = local.header, coverUrl = local.capsule, heroUrl = local.hero, logoUrl = local.logo)
                synchronized(this) { known[appId] = art }
            }
            pacer.waitTurn()
            art = try {
                val found = withTimeout(STORE_TIMEOUT) { fetch(appId) }
                if (found == null) {
                    art.copy(store = StoreAnswer.MISSING)
                } else {
                    // header_image carries a ?t= cache buster, so it wins over the one built from appinfo
                    art.copy(store = StoreAnswer.OK, name = found.name, type = found.type, headerUrl = found.headerImage.ifEmpty { art.headerUrl })
                }
            } catch (e: TimeoutCancellationException) {
                failed(appId, e, art)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                failed(appId, e, art)
            }
            art = art.copy(resolvedAt = clock.now())
            synchronized(this) { known[appId] = art }
            write(art)
        } finally {
            synchronized(this) { pending -= appId }
        }
    }

    private fun failed(appId: Int, error: Exception, art: SteamArtRecord): SteamArtRecord {
        log.warn("collect_steam_lookup_failed", "app_id" to appId, cause = error)
        return art.copy(store = StoreAnswer.ERROR)
    }

    private fun path(appId: Int) = dir.resolve("$appId.json")

    private fun read(appId: Int): SteamArtRecord? = try {
        steamJson.decodeFromString<SteamArtRecord>(path(appId).readText()).takeIf { it.version == ART_VERSION && it.appId == appId }
    } catch (_: IOException) {
        null
    } catch (_: SerializationException) {
        null
    } catch (_: IllegalArgumentException) {
        null
    }

    private fun write(art: SteamArtRecord) {
        try {
            AtomicFile(path(art.appId).toFile()).write(steamJson.encodeToString(art).toByteArray())
        } catch (_: IOException) {
        }
    }
}

internal class RequestPacer(private val gap: Duration, private val clock: Clock = Clock.System) {
    private var last = Instant.DISTANT_PAST

    suspend fun waitTurn() {
        val wait = synchronized(this) {
            val now = clock.now()
            val wait = gap - (now - last)
            last = now + maxOf(Duration.ZERO, wait)
            wait
        }
        if (wait > Duration.ZERO) delay(wait)
    }
}
