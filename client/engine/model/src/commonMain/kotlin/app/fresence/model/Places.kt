package app.fresence.model

import fresence.content.v1.WeatherPlace

const val PLACE_QUERY_MIN = 2

interface PlaceSearch {
    // Best first. Throws Offline.
    suspend fun searchPlaces(query: String): List<WeatherPlace>
}
