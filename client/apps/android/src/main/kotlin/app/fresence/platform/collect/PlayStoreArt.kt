package app.fresence.platform.collect

import app.fresence.client.runtime.Logger
import fresence.content.v1.GameArt
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.parameter
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

private const val DETAILS_URL = "https://play.google.com/store/apps/details"
private val FetchTimeout = 5.seconds
private val RetryEvery = 10.minutes

private const val IMAGE = """https://play-lh\.googleusercontent\.com/[A-Za-z0-9_-]+"""
private val IconPattern = Regex("""<meta property="og:image" content="($IMAGE)""")

// Play requires a 1024x500 feature graphic; the listing's own comes first, recommended apps follow.
private val FeatureGraphicPattern = Regex("""\[null,2,\[500,1024],\[null,null,"($IMAGE)""")

class PlayStoreArt(private val http: HttpClient, private val log: Logger, private val clock: Clock = Clock.System) {
    private val listed = mutableMapOf<String, GameArt?>()
    private val retryAt = mutableMapOf<String, Instant>()

    suspend fun art(packageName: String): GameArt? {
        if (packageName in listed) return listed[packageName]
        val now = clock.now()
        if (retryAt[packageName]?.let { now < it } == true) return null
        return try {
            withTimeout(FetchTimeout) { fetch(packageName) }.also { listed[packageName] = it }
        } catch (e: TimeoutCancellationException) {
            failed(packageName, now, e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failed(packageName, now, e)
        }
    }

    private fun failed(packageName: String, now: Instant, cause: Exception): GameArt? {
        retryAt[packageName] = now + RetryEvery
        log.warn("collect_game_art_failed", "package" to packageName, cause = cause)
        return null
    }

    private suspend fun fetch(packageName: String): GameArt? {
        val resp = http.get(DETAILS_URL) {
            parameter("id", packageName)
            parameter("hl", "en")
        }
        if (resp.status == HttpStatusCode.NotFound) return null
        if (resp.status != HttpStatusCode.OK) throw IllegalStateException("play store: status ${resp.status.value}")
        return parsePlayListing(resp.bodyAsText())
    }
}

internal fun parsePlayListing(html: String): GameArt? {
    val icon = IconPattern.find(html)?.groupValues?.get(1)
    val featureGraphic = FeatureGraphicPattern.find(html)?.groupValues?.get(1)
    if (icon == null && featureGraphic == null) return null
    return GameArt(cover = icon?.let { "$it=s512" }.orEmpty(), header_ = featureGraphic?.let { "$it=w1024-h500" }.orEmpty())
}
