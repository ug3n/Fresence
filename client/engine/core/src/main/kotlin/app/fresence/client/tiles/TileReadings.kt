package app.fresence.client.tiles

import app.fresence.model.toInstant
import fresence.content.v1.Chess
import fresence.content.v1.Element
import fresence.content.v1.Game
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.Weather
import fresence.content.v1.WeatherHour
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import kotlin.math.roundToInt

private const val PERCENT = 100
private const val HOUR_MS = 3_600_000L
private const val FORECAST_HOURS = 24
private const val SECONDS_A_MINUTE = 60

/** The readings a program can name in `source: { app: ... }`. */
val TILE_READINGS = setOf(
    "battery", "cpu", "memory", "disk", "uptime", "steps", "sleep", "app", "media", "game", "weather", "chess", "air", "dnd", "time_zone",
)

/** The command line tools that read what a source already gives. */
private val TOOLS = listOf(
    TileLook.ReadHere("upower", "battery"),
    TileLook.ReadHere("playerctl", "media"),
    TileLook.ReadHere("kdeconnect", "battery", ofOtherDevices = true),
)

internal fun readByTools(line: String): List<TileLook.ReadHere> = TOOLS.filter { Regex("""\b${it.node}\b""").containsMatchIn(line) }

private val nothingNow = mapOf(
    "app" to buildJsonObject { put("name", "") },
    "media" to buildJsonObject { put("playing", false) },
    "game" to buildJsonObject { put("playing", false) },
    "dnd" to buildJsonObject { put("on", false) },
)

/** Null while a reading this device should have is not there yet; no track or game is a reading too. */
internal fun tileData(declared: TileDeclaration, readings: Map<String, Element>, now: Long, inputs: TileInputs): JsonObject? {
    if (declared.needs.isNotEmpty()) {
        val parts = declared.needs.filterValues { it.app != null }.map { (name, need) -> needData(name, need, readings, now, inputs) ?: return null }
        return JsonObject(parts.flatMap { it.entries }.associate { it.key to it.value })
    }
    val named = declared.app.associateWith { id -> readings[id]?.tileData(now) ?: nothingNow[id] ?: return null }
    return if (declared.flat) named.values.single() else JsonObject(named)
}

/** The reading under the name of its input, nothing for an optional one that is not there, null for a missing one. */
internal fun needData(name: String, need: TileNeed, readings: Map<String, Element>, now: Long, inputs: TileInputs): JsonObject? {
    val data = if (need.many) inputs.rows(name, need, readings, need.readingsAt(now)) else inputs.single(name, need, readings, need.readingsAt(now))?.data
    return if (data != null) JsonObject(mapOf(name to data)) else JsonObject(emptyMap()).takeIf { need.optional }
}

/** The sources of every app input, each with the time of the element [needData] takes from it. */
internal fun Map<String, TileNeed>.appReads(readings: Map<String, Element>, now: Long, inputs: TileInputs): Map<String, List<AppRead>> =
    filterValues { it.app != null }.mapValues { (name, need) -> inputs.reads(name, need, readings, need.readingsAt(now)) }

private fun TileNeed.readingsAt(now: Long): (Element?) -> TileReading? = { element ->
    val readAt = element?.accessory?.seen_at ?: element?.observed_at
    (element?.tileData(now) ?: nothingNow[app])?.let { TileReading(it, readAt?.toInstant(), now, element?.accessory) }
}

private fun Element.tileData(now: Long): JsonObject? = buildJsonObject {
    computer(this@tileData)
    steps?.let {
        put("steps", it.count)
        put("goal", it.goal)
        putJsonArray("hours") { it.per_hour.forEach(::add) }
    }
    sleep?.let {
        put("minutes", it.duration?.toMinutes() ?: 0)
        putJsonArray("past") { it.past_minutes.forEach(::add) }
    }
    app?.let { put("name", it.name) }
    media?.let { media(it) }
    game?.let { game(it) }
    weather?.let { weather(it, now) }
    chess?.let { chess(it) }
    air?.let {
        put("aqi", it.us_aqi)
        put("pollutant", it.main_pollutant)
        put("city", it.city)
    }
    dnd?.let {
        put("on", true)
        at("until", it.until)
    }
    time_zone?.let { put("offset", it.utc_offset_s / SECONDS_A_MINUTE) }
}.takeIf { it.isNotEmpty() }

private fun JsonObjectBuilder.computer(element: Element) {
    (element.battery ?: element.accessory?.battery)?.let {
        put("level", percent(it.level))
        put("charging", it.charging)
    }
    element.load?.let {
        put("load", percent(it.fraction))
        putJsonArray("cores") { it.per_core.forEach { core -> add(percent(core)) } }
    }
    element.storage?.let {
        put("used", it.used_bytes)
        put("total", it.total_bytes)
        put("load", if (it.total_bytes == 0L) 0 else percent(it.used_bytes.toFloat() / it.total_bytes))
    }
    element.uptime?.let { at("since", it.since) }
}

private fun JsonObjectBuilder.chess(chess: Chess) {
    put("user", chess.user)
    put("mode", word(chess.mode.name, "CHESS_MODE_"))
    put("rating", chess.rating)
    put("best", chess.best)
    putJsonArray("history") { chess.history.forEach(::add) }
    chess.last?.let { game ->
        putJsonObject("last") {
            put("result", word(game.result.name, "CHESS_RESULT_"))
            put("color", word(game.color.name, "CHESS_COLOR_"))
            put("opponent", game.opponent)
            put("delta", game.delta)
            put("fen", game.fen)
            at("ended", game.ended_at)
        }
    }
}

private fun JsonObjectBuilder.media(media: Media) {
    put("playing", media.playing)
    put("video", media.kind == MediaKind.MEDIA_KIND_VIDEO)
    put("title", media.title)
    put("artist", media.artist)
    put("album", media.album)
    put("player", media.player)
    put("length", media.length?.toMillis() ?: 0)
    put("position", media.position?.toMillis() ?: 0)
    at("positionAt", media.position_at)
}

private fun JsonObjectBuilder.game(game: Game) {
    put("playing", true)
    put("name", game.name)
    at("since", game.started_at)
}

private fun JsonObjectBuilder.weather(weather: Weather, now: Long) {
    val ahead = weather.hours.filter { (it.at?.toEpochMilli() ?: 0) > now - HOUR_MS }.take(FORECAST_HOURS)
    put("place", weather.place)
    ahead.firstOrNull()?.let { hour(it) }
    putJsonArray("hours") { ahead.forEach { addJsonObject { hour(it) } } }
    weather.days.firstOrNull { day -> (day.sunset?.toEpochMilli() ?: 0) > now }?.let {
        at("sunrise", it.sunrise)
        at("sunset", it.sunset)
    }
}

private fun JsonObjectBuilder.hour(hour: WeatherHour) {
    at("at", hour.at)
    put("temp", hour.temp_c.roundToInt())
    put("feels", hour.feels_c)
    put("condition", word(hour.condition.name, "WEATHER_CONDITION_"))
    put("rain", JsonPrimitive((hour.precip_mm * 10).roundToInt() / 10.0))
    put("wind", hour.wind_kmh)
    put("clouds", hour.cloud_pct)
}

private fun JsonObjectBuilder.at(key: String, instant: com.squareup.wire.Instant?) {
    instant?.let { put(key, it.toEpochMilli()) }
}

private fun percent(fraction: Float): Int = (fraction * PERCENT).roundToInt()

internal fun word(name: String, prefix: String): String = name.removePrefix(prefix).lowercase()
