package app.fresence.client.catalog

import app.fresence.protocol.ProtocolJson
import kotlinx.serialization.Serializable

private const val ITUNES_ENDPOINT = "https://itunes.apple.com/search"
private const val ITUNES_THUMB = "100x100bb"
private const val ITUNES_SIZE = "600x600bb"
private const val SEARCH_LIMIT = 10

internal suspend fun searchItunes(fetch: CatalogFetch, query: CoverQuery): String? = decodeItunes(
    fetch(ITUNES_ENDPOINT, mapOf("media" to "music", "entity" to "song", "limit" to "$SEARCH_LIMIT", "term" to "${query.artist} ${query.title}")),
    query,
)

internal fun decodeItunes(body: String, query: CoverQuery): String? = ProtocolJson.decodeFromString<ItunesResponse>(body).results
    .firstOrNull { it.artworkUrl100.startsWith("https://") && query.matches(listOf(it.artistName), it.trackName) }
    ?.let { it.artworkUrl100.replaceFirst(ITUNES_THUMB, ITUNES_SIZE) }

@Serializable
private class ItunesResponse(val results: List<ItunesTrack> = emptyList())

@Serializable
private class ItunesTrack(val trackName: String = "", val artistName: String = "", val artworkUrl100: String = "")
