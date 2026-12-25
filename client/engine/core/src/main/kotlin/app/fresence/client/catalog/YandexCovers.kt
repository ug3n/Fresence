package app.fresence.client.catalog

import app.fresence.protocol.ProtocolJson
import kotlinx.serialization.Serializable

private const val YANDEX_ENDPOINT = "https://api.music.yandex.net/search"
private const val YANDEX_SIZE = "400x400"

internal suspend fun searchYandex(fetch: CatalogFetch, query: CoverQuery): String? = decodeYandex(
    fetch(YANDEX_ENDPOINT, mapOf("type" to "track", "page" to "0", "text" to "${query.artist} ${query.title}")),
    query,
)

internal fun decodeYandex(body: String, query: CoverQuery): String? = ProtocolJson.decodeFromString<YandexResponse>(body).result.tracks.results
    .firstOrNull { it.coverUri.isNotEmpty() && query.matches(it.artists.map { a -> a.name }, it.title) }
    ?.let { "https://" + it.coverUri.replaceFirst("%%", YANDEX_SIZE) }

@Serializable
private class YandexResponse(val result: YandexResult = YandexResult())

@Serializable
private class YandexResult(val tracks: YandexTracks = YandexTracks())

@Serializable
private class YandexTracks(val results: List<YandexTrack> = emptyList())

@Serializable
private class YandexTrack(val title: String = "", val coverUri: String = "", val artists: List<YandexArtist> = emptyList())

@Serializable
private class YandexArtist(val name: String = "")
