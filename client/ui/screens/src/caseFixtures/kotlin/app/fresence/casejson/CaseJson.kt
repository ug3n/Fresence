package app.fresence.casejson

import app.fresence.model.toWire
import fresence.content.v1.AirQuality
import fresence.content.v1.Battery
import fresence.content.v1.Bytes
import fresence.content.v1.Chess
import fresence.content.v1.ChessColor
import fresence.content.v1.ChessEnding
import fresence.content.v1.ChessGame
import fresence.content.v1.ChessMode
import fresence.content.v1.ChessResult
import fresence.content.v1.Element
import fresence.content.v1.Fraction
import fresence.content.v1.Game
import fresence.content.v1.GameArt
import fresence.content.v1.GameSession
import fresence.content.v1.GameSource
import fresence.content.v1.Media
import fresence.content.v1.MediaKind
import fresence.content.v1.RecentTrack
import fresence.content.v1.Refreshed
import fresence.content.v1.SectionContent
import fresence.content.v1.TextValue
import fresence.content.v1.TimePoint
import fresence.content.v1.TimeZone
import fresence.content.v1.Value
import fresence.content.v1.Weather
import fresence.content.v1.WeatherCondition
import fresence.content.v1.WeatherDay
import fresence.content.v1.WeatherHour
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okio.ByteString
import okio.ByteString.Companion.decodeBase64
import kotlin.time.Duration
import kotlin.time.Instant

// Reads the proto JSON of protocol/tests/cases (edges.json, rules/*.json) into content.v1 messages. Only the messages those
// files hold are covered; an unknown field name or enum value fails the read instead of being dropped.

internal fun sectionContent(json: JsonObject): SectionContent = SectionContent(elements = json.list("elements").map(::element))

internal fun element(o: JsonObject): Element {
    o.only("id", "observedAt", "validFor", "battery", "value", "media", "game", "weather", "chess", "timeZone", "air", "refreshed")
    return Element(
        id = o.text("id"),
        observed_at = o.instant("observedAt")?.toWire(),
        valid_for = o.duration("validFor")?.toWire(),
        battery = o.obj("battery")?.let { Battery(level = it.float("level"), charging = it.bool("charging")) },
        value_ = o.obj("value")?.let(::value),
        media = o.obj("media")?.let(::media),
        game = o.obj("game")?.let(::game),
        weather = o.obj("weather")?.let(::weather),
        chess = o.obj("chess")?.let(::chess),
        time_zone = o.obj("timeZone")?.let { TimeZone(utc_offset_s = it.int("utcOffsetS")) },
        air = o.obj("air")?.let {
            AirQuality(us_aqi = it.int("usAqi"), main_pollutant = it.text("mainPollutant"), city = it.text("city"))
        },
        refreshed = o.obj("refreshed")?.let {
            Refreshed(owner_account = it.bytes("ownerAccount"), element = it.text("element"), fetched_at = it.instant("fetchedAt")?.toWire())
        },
    )
}

internal fun value(o: JsonObject): Value = Value(
    text = o.obj("text")?.let(::textValue),
    fraction = o.obj("fraction")?.let(::fraction),
    bytes = o.obj("bytes")?.let {
        Bytes(fraction = it.obj("fraction")?.let(::fraction), used_bytes = it.long("usedBytes"), total_bytes = it.long("totalBytes"))
    },
    time = o.obj("time")?.let { TimePoint(time = it.instant("time")?.toWire(), since = it.instant("since")?.toWire()) },
)

private fun textValue(o: JsonObject) = TextValue(text = o.text("text"), subtext = o.text("subtext"), estimate = o.bool("estimate"))

private fun fraction(o: JsonObject) = Fraction(
    label = o.obj("label")?.let(::textValue),
    fill = o.float("fill"),
    parts = o["parts"]?.jsonArray?.map { it.jsonPrimitive.content.toFloat() }.orEmpty(),
)

private fun media(o: JsonObject) = Media(
    kind = o.enum("kind", MediaKind.MEDIA_KIND_UNSPECIFIED),
    playing = o.bool("playing"),
    title = o.text("title"),
    artist = o.text("artist"),
    album = o.text("album"),
    art_url = o.text("artUrl"),
    url = o.text("url"),
    player = o.text("player"),
    length = o.duration("length")?.toWire(),
    position = o.duration("position")?.toWire(),
    position_at = o.instant("positionAt")?.toWire(),
    recent = o.list("recent").map {
        RecentTrack(title = it.text("title"), artist = it.text("artist"), art_url = it.text("artUrl"), ended_at = it.instant("endedAt")?.toWire())
    },
)

private fun game(o: JsonObject) = Game(
    name = o.text("name"),
    source = o.enum("source", GameSource.GAME_SOURCE_UNSPECIFIED),
    id = o.text("id"),
    started_at = o.instant("startedAt")?.toWire(),
    art = o.obj("art")?.let { GameArt(header_ = it.text("header"), cover = it.text("cover"), hero = it.text("hero"), logo = it.text("logo")) },
    today = o.list("today").map {
        GameSession(name = it.text("name"), started_at = it.instant("startedAt")?.toWire(), ended_at = it.instant("endedAt")?.toWire())
    },
)

private fun weather(o: JsonObject) = Weather(
    place = o.text("place"),
    hours = o.list("hours").map {
        WeatherHour(
            at = it.instant("at")?.toWire(),
            temp_c = it.float("tempC"),
            condition = it.enum("condition", WeatherCondition.WEATHER_CONDITION_UNSPECIFIED),
            precip_mm = it.float("precipMm"),
            wind_kmh = it.int("windKmh"),
            wind_dir_deg = it.int("windDirDeg"),
        )
    },
    days = o.list("days").map { WeatherDay(sunrise = it.instant("sunrise")?.toWire(), sunset = it.instant("sunset")?.toWire()) },
)

private fun chess(o: JsonObject) = Chess(
    user = o.text("user"),
    mode = o.enum("mode", ChessMode.CHESS_MODE_UNSPECIFIED),
    rating = o.int("rating"),
    best = o.int("best"),
    history = o["history"]?.jsonArray?.map { it.jsonPrimitive.content.toInt() }.orEmpty(),
    last = o.obj("last")?.let(::chessGame),
)

private fun chessGame(o: JsonObject) = ChessGame(
    fen = o.text("fen"),
    color = o.enum("color", ChessColor.CHESS_COLOR_UNSPECIFIED),
    result = o.enum("result", ChessResult.CHESS_RESULT_UNSPECIFIED),
    ending = o.enum("ending", ChessEnding.CHESS_ENDING_UNSPECIFIED),
    opponent = o.text("opponent"),
    opponent_rating = o.int("opponentRating"),
    moves = o.int("moves"),
    delta = o.int("delta"),
    ended_at = o.instant("endedAt")?.toWire(),
    url = o.text("url"),
)

internal fun JsonObject.obj(key: String): JsonObject? = this[key]?.jsonObject

internal fun JsonObject.list(key: String): List<JsonObject> = (this[key] as? JsonArray)?.map { it.jsonObject }.orEmpty()

internal fun JsonObject.text(key: String): String = this[key]?.jsonPrimitive?.contentOrNull.orEmpty()

internal fun JsonObject.bool(key: String): Boolean = this[key]?.jsonPrimitive?.booleanOrNull ?: false

internal fun JsonObject.int(key: String): Int = this[key]?.jsonPrimitive?.intOrNull ?: 0

internal fun JsonObject.long(key: String): Long = this[key]?.jsonPrimitive?.let { it.longOrNull ?: it.content.toLongOrNull() } ?: 0L

internal fun JsonObject.float(key: String): Float = this[key]?.jsonPrimitive?.floatOrNull ?: 0f

internal fun JsonObject.instant(key: String): Instant? = this[key]?.jsonPrimitive?.contentOrNull?.let(Instant::parse)

internal fun JsonObject.duration(key: String): Duration? = this[key]?.jsonPrimitive?.contentOrNull?.let { Duration.parse(it.removeSuffix("s") + "s") }

internal fun JsonObject.bytes(key: String): ByteString =
    this[key]?.jsonPrimitive?.contentOrNull?.let { it.decodeBase64() ?: error("$key is not base64") } ?: ByteString.EMPTY

private inline fun <reified E : Enum<E>> JsonObject.enum(key: String, default: E): E =
    this[key]?.jsonPrimitive?.contentOrNull?.let { name -> enumValues<E>().firstOrNull { it.name == name } ?: error("$key: no $name") } ?: default

private fun JsonObject.only(vararg known: String) {
    val unknown = keys - known.toSet()
    check(unknown.isEmpty()) { "unknown fields $unknown in ${this["id"]}" }
}
